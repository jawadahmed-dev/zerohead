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

pub(crate) const MAX_FILES: usize = 250_000;
pub(crate) const MAX_BYTES: u64 = 1 << 40;
const MANIFEST_LIMIT: u64 = 64 << 20;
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
    let store = &hold.0;
    let parent = target.parent().ok_or(Error::Target)?.canonicalize()?;
    if parent.starts_with(store.root().canonicalize()?) || target.try_exists()? {
        return Err(Error::Target);
    }
    let identity = store.server_identity()?;
    let job = catalog::collect(store, progress)?;
    let mut manifest = Manifest {
        format: FORMAT,
        info: RestoreCheck {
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
    // NamedTempFile uses create_new and mode 0600. Windows also needs a private ACL. On
    // DrvFS chmod may be unavailable; only the encrypted output can use that exception.
    let mut part = tempfile::Builder::new()
        .prefix(".zerohead-")
        .suffix(".partial")
        .tempfile_in(&parent)?;
    if let Err(e) = private::make_private(part.path())
        && !parent.starts_with("/mnt/c")
    {
        return Err(e.into());
    }
    progress.send(BackupPhase::Copying, 0, job.plan.bytes)?;
    let mut recipient = scrypt::Recipient::new(password.clone());
    recipient.set_work_factor(17);
    let enc = Encryptor::with_recipients(std::iter::once(&recipient as &dyn Recipient))
        .map_err(|_| Error::Damaged)?;
    let mut tar = Builder::new(enc.wrap_output(BufWriter::new(part.as_file_mut()))?);
    let mut done = 0;
    for file in job.files {
        progress.poll()?;
        let source = if file.copied { &job.copies } else { &job.home };
        let mut input = source.open(&file.path)?.into_std();
        if !input.metadata()?.is_file() || input.metadata()?.len() != file.bytes {
            return Err(Error::Damaged);
        }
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
            return Err(e.into());
        }
        if reader.reader.limit() != 0 {
            return Err(Error::Damaged);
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
    if read(part.as_file(), password, None, progress)? != manifest.info {
        return Err(Error::Damaged);
    }
    progress.poll()?;
    part.persist_noclobber(target)
        .map_err(|e| Error::Io(e.error))?;
    Ok(manifest.info)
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
    read(&File::open(path)?, password, None, progress)
}

pub(crate) fn read(
    input: &File,
    password: &SecretString,
    staging: Option<&Path>,
    progress: &Progress<'_>,
) -> Result<RestoreCheck> {
    let phase = if staging.is_some() {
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
        staging,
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
        if !h.entry_type().is_gnu_longname() && !h.entry_type().is_file() {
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
        if !h.entry_type().is_file() {
            return Err(Error::Unsafe);
        }
        let name = match long_name.take() {
            Some(name) => name,
            None => String::from_utf8(h.path_bytes().into_owned()).map_err(|_| Error::Unsafe)?,
        };
        if name == MANIFEST {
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
        if files.len() >= MAX_FILES || size > MAX_BYTES - bytes || name_bytes > 24 << 20 {
            return Err(Error::Limit);
        }
        if !catalog::allowed(&name) || !seen.insert(name.to_lowercase()) {
            return Err(Error::Unsafe);
        }
        if name == "connector.key" && size > 128 {
            return Err(Error::Limit);
        }
        let mut output = if let Some(root) = staging {
            let path = root.join(&name);
            fs::create_dir_all(path.parent().ok_or(Error::Unsafe)?)?;
            let file = private::create_private(&path)?;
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
        if let Some(file) = output {
            file.sync_all()?;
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
        || info
            .uncommitted
            .iter()
            .any(|p| !p.patch.starts_with("patches/") || !files.contains_key(&p.patch))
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
