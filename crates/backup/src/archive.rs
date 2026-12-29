//! The tar reader accepts just the two kinds of records our writer needs. In particular it
//! never asks tar to follow a link, unpack a sparse file or allocate an extension's given size.

use std::collections::BTreeMap;
use std::fs::{self, File};
use std::io::{self, BufReader, BufWriter, Read, Seek, Write};
use std::path::Path;

use age::{DecryptError, Decryptor, Encryptor, Identity, Recipient, scrypt};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tar::{Builder, Header};
use zerohead_core::{BackupPhase, RestoreCheck, version};
use zerohead_runner::platform::private;

use crate::{Error, ExportHold, Progress, Result, SecretString, catalog};

pub(crate) const MAX_FILES: usize = 500_000;
pub(crate) const MAX_BYTES: u64 = 1 << 40;
const MANIFEST_LIMIT: u64 = 192 << 20;
const FORMAT: u32 = 1;
const MANIFEST: &str = "manifest.json";
const CHUNK: usize = 64 * 1024;

#[derive(Serialize, Deserialize)]
struct Manifest {
    format: u32,
    #[serde(flatten)]
    info: RestoreCheck,
    files: BTreeMap<String, String>,
}

pub fn export(
    hold: &ExportHold,
    target: &Path,
    password: &SecretString,
    progress: &Progress<'_>,
) -> Result<RestoreCheck> {
    hold.0.server_identity()?;
    export_from(hold.0.root(), target, password, progress)
}

/// The offline command holds server.lock instead of writing a hold to an old database.
pub fn export_offline(
    home: &Path,
    target: &Path,
    password: &SecretString,
    progress: &Progress<'_>,
) -> Result<RestoreCheck> {
    if crate::pending(home) {
        return Err(Error::Pending);
    }
    export_from(home, target, password, progress)
}

fn export_from(
    home: &Path,
    target: &Path,
    password: &SecretString,
    progress: &Progress<'_>,
) -> Result<RestoreCheck> {
    let parent = target.parent().ok_or(Error::Target)?.canonicalize()?;
    if parent.starts_with(home.canonicalize()?)
        || !matches!(target.symlink_metadata(), Err(err) if err.kind() == io::ErrorKind::NotFound)
    {
        return Err(Error::Target);
    }
    if age::secrecy::ExposeSecret::expose_secret(password)
        .trim()
        .chars()
        .count()
        < 12
    {
        return Err(Error::ShortPassword);
    }
    // Test that the destination volume accepts a new file before staging any data.
    let mut part = tempfile::Builder::new()
        .prefix(".zerohead-")
        .suffix(".partial")
        .tempfile_in(&parent)?;
    let job = catalog::collect(home, BackupPhase::Copying, progress)?;
    let identity = job.identity;
    let size = job.plan.bytes + job.files.len() as u64 * 1024 + job.plan.bytes / 4096;
    preflight(&parent, size)?;
    let mut manifest = Manifest {
        format: FORMAT,
        info: RestoreCheck {
            companies: job.plan.companies,
            computer: zerohead_runner::platform::computer_name(),
            date: jiff::Timestamp::now().to_string(),
            folders_outside: job.plan.folders_outside,
            linked_skills: job.plan.linked_skills,
            replaces: vec![],
            server_id: identity.server_id,
            epoch: identity.epoch,
            version: version().into(),
            system: std::env::consts::OS.into(),
            bytes: job.plan.bytes,
            excluded: job.plan.excluded,
            renamed: job.plan.renamed,
            uncommitted: job.plan.uncommitted,
        },
        files: BTreeMap::new(),
    };
    // Removable media and Windows drives mounted in WSL can lack Unix permissions.
    // Only this encrypted file gets this exception, never a plaintext staging directory.
    let _ = private::make_private(part.path());
    progress.send(BackupPhase::Copying, 0, job.plan.bytes)?;
    let mut recipient = scrypt::Recipient::new(password.clone());
    recipient.set_work_factor(17);
    let enc = Encryptor::with_recipients(std::iter::once(&recipient as &dyn Recipient))
        .map_err(|_| Error::Damaged)?;
    let mut tar = Builder::new(enc.wrap_output(BufWriter::new(part.as_file_mut()))?);
    let mut done = 0;
    for file in job.files {
        progress.poll()?;
        if file.directory {
            let mut h = header(0);
            h.set_entry_type(tar::EntryType::Directory);
            h.set_mode(0o700);
            tar.append_data(&mut h, &file.name, io::empty())?;
            continue;
        }
        let source = if file.copied { &job.copies } else { &job.home };
        let mut input = if catalog::optional(&file.name) {
            match stable_agent_file(source, &file, job.temp.path(), progress, |dir| {
                fs2::available_space(dir)
            }) {
                Ok(input) => input,
                Err(Error::Cancelled) => return Err(Error::Cancelled),
                Err(e @ (Error::Space(_) | Error::Source(_))) => return Err(e),
                Err(_) => {
                    manifest.info.excluded.push(file.name);
                    manifest.info.bytes -= file.bytes;
                    continue;
                }
            }
        } else {
            let input = source
                .open(&file.path)
                .map_err(|_| Error::Source(file.name.clone()))?
                .into_std();
            if !input.metadata()?.is_file() || input.metadata()?.len() != file.bytes {
                return Err(Error::Source(file.name));
            }
            Box::new(input) as Box<dyn Read>
        };
        let mut reader = HashReader {
            reader: (&mut input).take(file.bytes),
            hash: Sha256::new(),
            progress,
            done: &mut done,
            total: job.plan.bytes,
        };
        let mut header = header(file.bytes);
        if file.executable {
            header.set_mode(0o700);
        }
        if let Err(e) = tar.append_data(&mut header, &file.name, &mut reader) {
            progress.poll()?;
            return Err(if e.kind() == io::ErrorKind::StorageFull {
                Error::Space(target.display().to_string())
            } else {
                Error::Source(file.name)
            });
        }
        if reader.reader.limit() != 0 {
            return Err(Error::Source(file.name));
        }
        manifest.files.insert(file.name, digest(reader.hash));
    }
    let data = serde_json::to_vec(&manifest).map_err(|_| Error::Limit)?;
    if data.len() as u64 > MANIFEST_LIMIT {
        return Err(Error::Limit);
    }
    tar.append_data(&mut header(data.len() as u64), MANIFEST, data.as_slice())?;
    tar.into_inner()?.finish()?.flush()?;
    part.as_file().sync_all()?;
    part.as_file_mut().rewind()?;
    drop(manifest.files);
    drop(data);
    let review = crate::private_dir(home)?;
    let root = review.path().canonicalize()?;
    let checked = read(part.as_file(), password, &root, false, progress)?;
    if checked != manifest.info {
        return Err(Error::Damaged);
    }
    crate::restore::validate(&root, &checked, progress)?;
    progress.poll()?;
    publish(part, target)?;
    crate::sync_folder(&parent)?;
    Ok(manifest.info)
}

fn publish(part: tempfile::NamedTempFile, target: &Path) -> Result<()> {
    match part.persist_noclobber(target) {
        Ok(_) => Ok(()),
        // Darwin's ENOTSUP and EOPNOTSUPP are distinct. exFAT supports neither
        // exclusive rename nor the hard link tempfile tries in its place.
        #[cfg(target_os = "macos")]
        Err(e)
            if e.error.kind() == io::ErrorKind::Unsupported
                || matches!(e.error.raw_os_error(), Some(45 | 102)) =>
        {
            use std::os::unix::fs::MetadataExt;
            // Claim the final name only now. A file created during the save wins too.
            let claim = File::create_new(target)?;
            let ours = claim.metadata()?;
            let still_ours = || {
                target.symlink_metadata().is_ok_and(|m| {
                    m.is_file() && m.len() == 0 && m.dev() == ours.dev() && m.ino() == ours.ino()
                })
            };
            if !still_ours() {
                return Err(Error::Target);
            }
            if let Err(error) = e.file.persist(target) {
                if still_ours() {
                    let _ = fs::remove_file(target);
                }
                return Err(Error::Io(error.error));
            }
            Ok(())
        }
        Err(e) => Err(Error::Io(e.error)),
    }
}

fn preflight(dir: &Path, bytes: u64) -> Result<()> {
    if fs2::available_space(dir)? < bytes {
        return Err(Error::Space(dir.display().to_string()));
    }
    #[cfg(target_os = "linux")]
    if bytes > u32::MAX as u64 && rustix::fs::statfs(dir).map_err(io::Error::from)?.f_type == 0x4d44
    {
        return Err(Error::FileSize(dir.display().to_string()));
    }
    Ok(())
}

// A tar header commits us to its byte count. Finish reading ordinary agent files first so a
// disappearing, shrinking or unreadable file cannot leave a half-entry in the tar.
fn stable_agent_file(
    root: &cap_std::fs::Dir,
    file: &catalog::File,
    temp: &Path,
    progress: &Progress<'_>,
    available: impl FnOnce(&Path) -> io::Result<u64>,
) -> Result<Box<dyn Read>> {
    let input = root.open(&file.path)?.into_std();
    let before = input.metadata()?;
    if !before.is_file() || before.len() != file.bytes {
        return Err(Error::Damaged);
    }
    let mut reader = (&input).take(file.bytes);
    let output: Box<dyn Read> = if file.bytes <= CHUNK as u64 {
        let mut buf = vec![0; file.bytes as usize];
        reader.read_exact(&mut buf)?;
        Box::new(io::Cursor::new(buf))
    } else {
        let disk = || temp.parent().unwrap_or(temp).display().to_string();
        let writing = |err: io::Error| match err.kind() {
            io::ErrorKind::StorageFull | io::ErrorKind::QuotaExceeded => Error::Space(disk()),
            _ => Error::Source(format!("{} in {}", file.name, disk())),
        };
        if available(temp).map_err(writing)? < file.bytes {
            return Err(Error::Space(disk()));
        }
        let mut tmp = tempfile::tempfile_in(temp).map_err(writing)?;
        let mut buf = vec![0; CHUNK];
        while reader.limit() > 0 {
            progress.poll()?;
            let n = reader.read(&mut buf)?;
            if n == 0 {
                return Err(Error::Damaged);
            }
            tmp.write_all(&buf[..n]).map_err(writing)?;
        }
        tmp.rewind().map_err(writing)?;
        Box::new(tmp)
    };
    let after = input.metadata()?;
    if before.len() != after.len() || before.modified().ok() != after.modified().ok() {
        return Err(Error::Damaged);
    }
    Ok(output)
}

fn header(size: u64) -> Header {
    let mut header = Header::new_gnu();
    header.set_size(size);
    header.set_mode(0o600);
    header.set_entry_type(tar::EntryType::Regular);
    header
}

struct HashReader<'a, R> {
    reader: R,
    hash: Sha256,
    progress: &'a Progress<'a>,
    done: &'a mut u64,
    total: u64,
}

impl<R: Read> Read for HashReader<'_, R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let n = self.reader.read(buf)?;
        self.hash.update(&buf[..n]);
        *self.done += n as u64;
        self.progress
            .send(BackupPhase::Copying, *self.done, self.total)
            .map_err(io::Error::other)?;
        Ok(n)
    }
}

pub fn check(
    path: &Path,
    password: &SecretString,
    progress: &Progress<'_>,
) -> Result<RestoreCheck> {
    let temp = tempfile::tempdir()?;
    private::make_private(temp.path())?;
    let root = temp.path().canonicalize()?;
    let info = read(&File::open(path)?, password, &root, false, progress)?;
    crate::restore::validate(&root, &info, progress)?;
    Ok(info)
}

pub(crate) fn read(
    input: &File,
    password: &SecretString,
    root: &Path,
    restoring: bool,
    progress: &Progress<'_>,
) -> Result<RestoreCheck> {
    let phase = if restoring {
        BackupPhase::Restoring
    } else {
        BackupPhase::Checking
    };
    let total = input.metadata()?.len();
    progress.send(phase, 0, total)?;
    // Bound the header independently of the size of the file. Release the limit only after
    // age has parsed it, keeping the same unbuffered cursor.
    let header = std::cell::Cell::new(true);
    struct Limited<'a> {
        input: &'a File,
        header: &'a std::cell::Cell<bool>,
        left: usize,
    }
    impl Read for Limited<'_> {
        fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
            if !self.header.get() {
                return self.input.read(buf);
            }
            let n = self.left.min(buf.len());
            let n = self.input.read(&mut buf[..n])?;
            self.left -= n;
            Ok(n)
        }
    }
    let dec = Decryptor::new(Limited {
        input,
        header: &header,
        left: CHUNK,
    })
    .map_err(|_| Error::Damaged)?;
    header.set(false);
    if !dec.is_scrypt() {
        return Err(Error::Damaged);
    }
    let mut identity = scrypt::Identity::new(password.clone());
    identity.set_max_work_factor(18);
    let stream = dec
        .decrypt(std::iter::once(&identity as &dyn Identity))
        .map_err(|e| match e {
            DecryptError::DecryptionFailed => Error::Password,
            DecryptError::ExcessiveWork { .. } => Error::Limit,
            _ => Error::Damaged,
        })?;
    unpack(
        BufReader::with_capacity(CHUNK, stream),
        Some(root),
        progress,
        phase,
        total,
    )
}

fn unpack(
    mut input: impl Read,
    staging: Option<&Path>,
    progress: &Progress<'_>,
    phase: BackupPhase,
    total: u64,
) -> Result<RestoreCheck> {
    let mut files = BTreeMap::new();
    let mut seen = std::collections::HashSet::new();
    let mut long_name = None;
    let mut bytes = 0;
    let mut name_bytes = 0;
    let mut buf = vec![0u8; CHUNK];
    loop {
        progress.poll()?;
        let mut block = [0; 512];
        exact(&mut input, &mut block)?;
        let h = Header::from_byte_slice(&block);
        let checksum: u32 = block
            .iter()
            .enumerate()
            .map(|(i, b)| {
                if (148..156).contains(&i) {
                    32
                } else {
                    *b as u32
                }
            })
            .sum();
        if h.cksum().ok() != Some(checksum) || h.link_name_bytes().is_some() {
            return Err(Error::Damaged);
        }
        if !h.entry_type().is_gnu_longname()
            && !h.entry_type().is_file()
            && !h.entry_type().is_dir()
        {
            return Err(Error::Unsafe);
        }
        let size = h.size().map_err(|_| Error::Damaged)?;
        if h.entry_type().is_gnu_longname() && long_name.is_none() {
            if !(2..=4097).contains(&size) {
                return Err(Error::Limit);
            }
            let mut name = vec![0; size as usize];
            exact(&mut input, &mut name)?;
            if name.pop() != Some(0) {
                return Err(Error::Unsafe);
            }
            long_name = Some(String::from_utf8(name).map_err(|_| Error::Unsafe)?);
            padding(&mut input, size)?;
            continue;
        }
        let directory = h.entry_type().is_dir();
        if !h.entry_type().is_file() && !(directory && size == 0) {
            return Err(Error::Unsafe);
        }
        let name = match long_name.take() {
            Some(name) => name,
            None => String::from_utf8(h.path_bytes().into_owned()).map_err(|_| Error::Unsafe)?,
        };
        if name == MANIFEST && !directory {
            if size > MANIFEST_LIMIT {
                return Err(Error::Limit);
            }
            let mut data = vec![0; size as usize];
            exact(&mut input, &mut data)?;
            padding(&mut input, size)?;
            // Both tar end blocks AND age's authenticated EOF. Stopping at the first zero
            // block alone would let a truncated last age chunk pass unnoticed.
            exact(&mut input, &mut buf[..1024])?;
            if buf[..1024].iter().any(|&b| b != 0) || !matches!(input.read(&mut buf), Ok(0)) {
                return Err(Error::Damaged);
            }
            return verify(&data, files, bytes);
        }
        name_bytes += name.len();
        if seen.len() >= MAX_FILES || size > MAX_BYTES - bytes || name_bytes > 128 << 20 {
            return Err(Error::Limit);
        }
        if !catalog::allowed(&name, directory) || !seen.insert(name.to_lowercase()) {
            return Err(Error::Unsafe);
        }
        // Read and hash every file. Only the installation, company databases and managed
        // repositories need to be materialised for the same migration and Git checks.
        let staging =
            staging.filter(|_| phase == BackupPhase::Restoring || !catalog::optional(&name));
        if directory {
            if let Some(root) = staging {
                fs::create_dir_all(root.join(name))?;
            }
            continue;
        }
        if name == "connector.key" && size > 128 {
            return Err(Error::Limit);
        }
        let mut output = if let Some(root) = staging {
            let path = root.join(&name);
            fs::create_dir_all(path.parent().ok_or(Error::Unsafe)?)?;
            let file = if phase == BackupPhase::Restoring {
                private::create_restored(&path)?
            } else {
                private::create_private(&path)?
            };
            #[cfg(unix)]
            if h.mode().unwrap_or(0) & 0o100 != 0
                && name.contains("/agents/")
                && !name.contains("/.git/")
            {
                use std::os::unix::fs::PermissionsExt;
                file.set_permissions(fs::Permissions::from_mode(0o700))?;
            }
            Some(file)
        } else {
            None
        };
        let mut hash = Sha256::new();
        let mut left = size;
        while left > 0 {
            let chunk = &mut buf[..left.min(CHUNK as u64) as usize];
            exact(&mut input, chunk)?;
            if let Some(file) = &mut output {
                file.write_all(chunk)?;
            }
            hash.update(&*chunk);
            left -= chunk.len() as u64;
            bytes += chunk.len() as u64;
            progress.send(phase, bytes, total)?;
        }
        padding(&mut input, size)?;
        files.insert(name, digest(hash));
    }
}

fn digest(hash: Sha256) -> String {
    use std::fmt::Write;
    let mut hex = String::with_capacity(64);
    for byte in hash.finalize() {
        write!(&mut hex, "{byte:02x}").unwrap();
    }
    hex
}

fn verify(data: &[u8], files: BTreeMap<String, String>, bytes: u64) -> Result<RestoreCheck> {
    #[derive(Deserialize)]
    struct Format {
        format: u32,
    }
    let format: Format = serde_json::from_slice(data).map_err(|_| Error::Damaged)?;
    if format.format > FORMAT {
        return Err(Error::Newer);
    }
    let manifest: Manifest = serde_json::from_slice(data).map_err(|_| Error::Damaged)?;
    let info = manifest.info;
    let parse = |v: &str| semver::Version::parse(v).map_err(|_| Error::Damaged);
    if parse(&info.version)?
        .cmp_precedence(&parse(version())?)
        .is_gt()
    {
        return Err(Error::Newer);
    }
    if manifest.format != FORMAT
        || info.bytes != bytes
        || !files.contains_key("instance.sqlite")
        || manifest.files != files
        || info.uncommitted.iter().any(|p| {
            [p.patch.as_ref(), p.bundle.as_ref()]
                .into_iter()
                .flatten()
                .any(|path| !path.starts_with("patches/") || !files.contains_key(path))
        })
    {
        return Err(Error::Damaged);
    }
    Ok(info)
}

fn exact(input: &mut impl Read, buf: &mut [u8]) -> Result<()> {
    input.read_exact(buf).map_err(|_| Error::Damaged)
}

fn padding(input: &mut impl Read, size: u64) -> Result<()> {
    let mut bytes = [0; 512];
    exact(input, &mut bytes[..((512 - size % 512) % 512) as usize])?;
    if bytes != [0; 512] {
        return Err(Error::Damaged);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_full_staging_disk_is_not_a_missing_movie() {
        let temp = tempfile::tempdir().unwrap();
        fs::write(temp.path().join("film.mp4"), vec![0; CHUNK + 1]).unwrap();
        let root =
            cap_std::fs::Dir::open_ambient_dir(temp.path(), cap_std::ambient_authority()).unwrap();
        let file = catalog::File {
            name: "companies/one/agents/ada/film.mp4".into(),
            path: "film.mp4".into(),
            bytes: (CHUNK + 1) as u64,
            copied: false,
            directory: false,
            executable: false,
        };
        let progress = Progress {
            cancelled: &AtomicBool::new(false),
            report: &|_| {},
        };
        assert!(matches!(
            stable_agent_file(&root, &file, temp.path(), &progress, |_| Ok(0)),
            Err(Error::Space(_))
        ));
    }
    use std::sync::atomic::AtomicBool;

    #[test]
    fn reject_paths_links_extensions_and_large_sizes_before_writing() {
        let progress = Progress {
            cancelled: &AtomicBool::new(false),
            report: &|_| {},
        };
        for (name, kind, size) in [
            ("../file", b'0', 0),
            ("/file", b'0', 0),
            ("skills/../file", b'0', 0),
            ("skills/C:\\file", b'0', 0),
            ("skills/NUL.txt", b'0', 0),
            ("skills/one/.GiT/config", b'0', 0),
            ("companies/a/memory/files/git~1", b'5', 0),
            ("companies/a/agents/ada/memory/note/.git", b'0', 0),
            ("access.json", b'0', 0),
            ("skills/file", b'1', 0),
            ("skills/file", b'2', 0),
            ("skills/file", b'S', 0),
            ("skills/file", b'0', MAX_BYTES + 1),
            ("skills/file", b'L', 5000),
            ("skills/file", b'x', u64::MAX),
        ] {
            let mut h = header(size);
            h.as_mut_bytes()[..name.len()].copy_from_slice(name.as_bytes());
            h.set_entry_type(tar::EntryType::new(kind));
            h.set_cksum();
            assert!(
                matches!(
                    unpack(
                        h.as_bytes().as_slice(),
                        None,
                        &progress,
                        BackupPhase::Checking,
                        512
                    ),
                    Err(Error::Unsafe | Error::Limit)
                ),
                "{name}, {kind}"
            );
        }
        assert!(matches!(
            verify(br#"{"format":2}"#, BTreeMap::new(), 0),
            Err(Error::Newer)
        ));
    }
}
