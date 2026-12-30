//! The file of one approval key. The app chooses where it is and never looks inside.
//!
//! Every program of this user can read it, so nothing in it is a secret by itself: the P-256 key
//! is encrypted in it, or it is in the Secure Enclave and the file has only its representation.

use std::fs;
use std::io::{self, Read as _, Write as _};
use std::path::{Path, PathBuf};

use base64::Engine as _;
use base64::prelude::BASE64_URL_SAFE_NO_PAD;
use rand_core::{OsRng, RngCore as _};
use serde::{Deserialize, Deserializer, Serialize, Serializer};
use sha2::{Digest as _, Sha256};

use crate::platform::private;
use crate::protocol::{Detail, Failure};

const VERSION: u32 = 1;
const MAX_FILE: u64 = 16 * 1024;
/// Names this program and this use in everything a key is bound to or derived from.
pub(crate) const PURPOSE: &[u8] = b"zerohead-presence-v1";

/// An uncompressed P-256 point.
pub(crate) type Key = [u8; 65];

/// Bytes that are base64url in JSON.
#[derive(Clone, PartialEq, Eq, Default)]
pub(crate) struct Bytes(pub(crate) Vec<u8>);

/// Without the bytes, so that no message can carry them by accident.
impl std::fmt::Debug for Bytes {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "Bytes({})", self.0.len())
    }
}

impl Bytes {
    /// From a word in a line that is no JSON.
    pub(crate) fn from_text(text: &[u8]) -> Option<Self> {
        BASE64_URL_SAFE_NO_PAD.decode(text).ok().map(Self)
    }
}

impl Serialize for Bytes {
    fn serialize<S: Serializer>(&self, serializer: S) -> Result<S::Ok, S::Error> {
        serializer.serialize_str(&BASE64_URL_SAFE_NO_PAD.encode(&self.0))
    }
}

impl<'de> Deserialize<'de> for Bytes {
    fn deserialize<D: Deserializer<'de>>(deserializer: D) -> Result<Self, D::Error> {
        let text = std::borrow::Cow::<str>::deserialize(deserializer)?;
        BASE64_URL_SAFE_NO_PAD
            .decode(text.as_bytes())
            .map(Self)
            .map_err(|_| serde::de::Error::custom("not base64url"))
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub(crate) struct KeyFile {
    version: u32,
    pub(crate) public_key: Bytes,
    pub(crate) protection: Protection,
    /// Tells a damaged file from a wrong password, before anyone is asked. It is no protection:
    /// whoever changes the file on purpose can change this too, and then the key does not open.
    check: Bytes,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "by", rename_all = "snake_case", deny_unknown_fields)]
pub(crate) enum Protection {
    Password {
        salt: Bytes,
        memory_kib: u32,
        passes: u32,
        nonce: Bytes,
        sealed: Bytes,
        tries: Tries,
    },
    Hello {
        /// The last part of the name that Windows keeps the credential under.
        name: String,
        /// The SHA-256 of the credential's public key. It shows without a prompt that Windows
        /// Hello was reset and the credential is another one now.
        credential: Bytes,
        /// The key that `sealed` is encrypted with, for the credential alone.
        wrapped: Bytes,
        padding: Padding,
        nonce: Bytes,
        sealed: Bytes,
    },
    Enclave {
        /// What CryptoKit calls the key's data representation: encrypted, for this Mac's chip.
        key: Bytes,
    },
}

/// How a key is encrypted for a key of Windows Hello (`hello.rs`). There is no third way.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub(crate) enum Padding {
    /// RSA-OAEP with SHA-256.
    Oaep,
    /// RSAES-PKCS1-v1_5.
    Pkcs1,
}

/// Wrong passwords since the last right one.
///
/// This slows down someone who types at this app. It does not stop a program that copied the
/// file: that one guesses without us, and only the strength of the password is in its way. It
/// can also put an older copy of the file back.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub(crate) struct Tries {
    pub(crate) wrong: u32,
    /// Unix seconds.
    pub(crate) wait_until: u64,
}

impl KeyFile {
    pub(crate) fn new(public_key: Key, protection: Protection) -> Self {
        let mut file = Self {
            version: VERSION,
            public_key: public_key.into(),
            protection,
            check: Bytes::default(),
        };
        file.check = Bytes(file.checksum());
        file
    }

    pub(crate) fn key(&self) -> Option<Key> {
        self.public_key.0.as_slice().try_into().ok()
    }

    fn checksum(&self) -> Vec<u8> {
        let mut hash = Sha256::new();
        hash.update(self.protection.bound_to(&self.public_key.0));
        match &self.protection {
            Protection::Password { nonce, sealed, .. }
            | Protection::Hello { nonce, sealed, .. } => {
                hash.update(&nonce.0);
                hash.update(&sealed.0);
            }
            Protection::Enclave { key } => hash.update(&key.0),
        }
        hash.finalize().to_vec()
    }
}

impl Protection {
    /// What an encrypted key belongs to, as associated data: the purpose, the way, the public key
    /// and every value that made the encryption key. A part taken from another file does not open.
    pub(crate) fn bound_to(&self, public_key: &[u8]) -> Vec<u8> {
        let mut bound = Vec::new();
        let mut add = |part: &[u8]| {
            // Lengths first, so that no two lists of parts give the same bytes.
            bound.extend_from_slice(&(part.len() as u32).to_be_bytes());
            bound.extend_from_slice(part);
        };
        add(PURPOSE);
        match self {
            Self::Password {
                salt,
                memory_kib,
                passes,
                ..
            } => {
                add(b"password");
                add(public_key);
                add(&salt.0);
                add(&memory_kib.to_be_bytes());
                add(&passes.to_be_bytes());
            }
            Self::Hello {
                name,
                credential,
                wrapped,
                padding,
                ..
            } => {
                add(b"hello");
                add(public_key);
                add(name.as_bytes());
                add(&credential.0);
                add(&wrapped.0);
                add(match padding {
                    Padding::Oaep => b"oaep",
                    Padding::Pkcs1 => b"pkcs1",
                });
            }
            Self::Enclave { .. } => {
                add(b"enclave");
                add(public_key);
            }
        }
        bound
    }
}

/// Reads the key at `path`, and makes the file this user's only when it is not.
pub(crate) fn read(path: &Path) -> Result<KeyFile, Failure> {
    let damaged = || Failure::Failed(Detail::Damaged);
    let file = open(path, false)?;
    let mut bytes = Vec::new();
    file.take(MAX_FILE + 1)
        .read_to_end(&mut bytes)
        .map_err(|_| Failure::Failed(Detail::File))?;
    if bytes.len() as u64 > MAX_FILE {
        return Err(damaged());
    }
    let file: KeyFile = serde_json::from_slice(&bytes).map_err(|_| damaged())?;
    if file.version != VERSION || file.key().is_none() || file.check.0 != file.checksum() {
        return Err(damaged());
    }
    Ok(file)
}

/// Opens a file of ours that is there. Anything else in its place is `damaged`, and nothing is
/// done to it.
///
/// What is checked and made private is the open file, not the path. Another program could put a
/// link there between two looks at a path, and then a file of its choice would be changed.
#[cfg(unix)]
fn open(path: &Path, write: bool) -> Result<fs::File, Failure> {
    use std::os::unix::fs::{OpenOptionsExt as _, PermissionsExt as _};
    // Without waiting, because a pipe in the place of the file would never let go.
    let flags = rustix::fs::OFlags::NOFOLLOW | rustix::fs::OFlags::NONBLOCK;
    let opened = fs::OpenOptions::new()
        .read(!write)
        .write(write)
        .custom_flags(flags.bits() as i32)
        .open(path);
    let file = opened.map_err(|error| match rustix::io::Errno::from_io_error(&error) {
        Some(rustix::io::Errno::NOENT) => Failure::Failed(Detail::Missing),
        // A link, a folder, or a pipe without a reader.
        Some(rustix::io::Errno::LOOP | rustix::io::Errno::ISDIR | rustix::io::Errno::NXIO) => {
            Failure::Failed(Detail::Damaged)
        }
        _ => Failure::Failed(Detail::File),
    })?;
    let failed = |_| Failure::Failed(Detail::File);
    let meta = file.metadata().map_err(failed)?;
    if !meta.is_file() {
        return Err(Failure::Failed(Detail::Damaged));
    }
    if meta.permissions().mode() & 0o177 != 0 {
        file.set_permissions(fs::Permissions::from_mode(0o600))
            .map_err(failed)?;
    }
    Ok(file)
}

/// On Windows the access list belongs to a path, and making a link needs a right that programs of
/// a user do not have by default.
#[cfg(not(unix))]
fn open(path: &Path, write: bool) -> Result<fs::File, Failure> {
    let failed = |_| Failure::Failed(Detail::File);
    match fs::symlink_metadata(path) {
        Ok(meta) if meta.is_file() => {}
        Ok(_) => return Err(Failure::Failed(Detail::Damaged)),
        Err(error) if error.kind() == io::ErrorKind::NotFound => {
            return Err(Failure::Failed(Detail::Missing));
        }
        Err(error) => return Err(failed(error)),
    }
    private::make_private(path).map_err(failed)?;
    let mut options = fs::OpenOptions::new();
    options.read(!write).write(write).open(path).map_err(failed)
}

/// Puts `file` at `path` in one step, so a crash leaves the old one or the new one.
pub(crate) fn write(path: &Path, file: &KeyFile) -> Result<(), Failure> {
    let mut name = path.as_os_str().to_owned();
    name.push(format!(".{:08x}.new", OsRng.next_u32()));
    let new = PathBuf::from(name);
    let mut out = private::create_private(&new).map_err(|_| Failure::Failed(Detail::File))?;
    let put = || -> io::Result<()> {
        out.write_all(&serde_json::to_vec(file)?)?;
        out.sync_all()?;
        drop(out);
        fs::rename(&new, path)
    };
    put().map_err(|_| {
        let _ = fs::remove_file(&new);
        Failure::Failed(Detail::File)
    })?;
    // So that a power cut does not take the new name away. The file is in place already, and not every
    // disk can do this, so it is no failure: that would leave a key behind that nobody hears of.
    #[cfg(unix)]
    if let Some(folder) = path.parent() {
        let _ = fs::File::open(folder).and_then(|dir| dir.sync_all());
    }
    Ok(())
}

/// Under this key's lock. A stopped write may be all that is left of a key.
pub(crate) fn forget_unfinished(path: &Path) -> io::Result<()> {
    let (Some(folder), Some(name)) = (path.parent(), path.file_name()) else {
        return Err(io::ErrorKind::InvalidInput.into());
    };
    match fs::symlink_metadata(path) {
        Ok(meta) if meta.is_file() => {}
        Ok(_) => return Err(io::ErrorKind::InvalidInput.into()),
        Err(error) if error.kind() == io::ErrorKind::NotFound => {}
        Err(error) => return Err(error),
    }
    for entry in fs::read_dir(folder)? {
        let entry = entry?;
        let file = entry.file_name();
        let number = file
            .as_encoded_bytes()
            .strip_prefix(name.as_encoded_bytes())
            .and_then(|tail| tail.strip_prefix(b"."))
            .and_then(|tail| tail.strip_suffix(b".new"));
        if number.is_some_and(|hex| {
            hex.len() == 8 && hex.iter().all(|&b| matches!(b, b'0'..=b'9' | b'a'..=b'f'))
        }) && entry.file_type()?.is_file()
        {
            fs::remove_file(entry.path())?;
        }
    }
    Ok(())
}

/// Held while a file is read and changed. Two approvals at once would otherwise count one wrong
/// try instead of two. Let go when it is dropped, also by a program that is stopped.
pub(crate) struct Lock(#[allow(dead_code)] fs::File);

pub(crate) fn lock(path: &Path) -> Result<Lock, Failure> {
    let mut name = path.as_os_str().to_owned();
    name.push(".lock");
    let name = PathBuf::from(name);
    let failed = |_| Failure::Failed(Detail::File);
    let file = match private::create_private(&name) {
        Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {
            open(&name, true).map_err(|_| Failure::Failed(Detail::File))?
        }
        other => other.map_err(failed)?,
    };
    file.lock().map_err(failed)?;
    Ok(Lock(file))
}

#[cfg(test)]
mod tests {
    use super::*;

    pub(crate) fn password_file(sealed: u8) -> KeyFile {
        KeyFile::new(
            [4; 65],
            Protection::Password {
                salt: Bytes(vec![1; 16]),
                memory_kib: 64,
                passes: 1,
                nonce: Bytes(vec![2; 12]),
                sealed: Bytes(vec![sealed; 48]),
                tries: Tries::default(),
            },
        )
    }

    #[test]
    fn a_key_file_comes_back_private_and_whole() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("approval-key");
        assert_eq!(read(&path), Err(Failure::Failed(Detail::Missing)));
        let file = password_file(3);
        write(&path, &file).unwrap();
        write(&path, &file).unwrap();
        assert_eq!(read(&path).unwrap(), file);
        assert!(!private::make_private(&path).unwrap());
        // Nothing is left over from writing it.
        assert_eq!(fs::read_dir(dir.path()).unwrap().count(), 1);
    }

    #[test]
    fn a_damaged_file_is_said_to_be_damaged() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("approval-key");
        write(&path, &password_file(3)).unwrap();
        let good = fs::read_to_string(&path).unwrap();
        let damaged = Err(Failure::Failed(Detail::Damaged));
        for bad in [
            String::new(),
            "{}".to_owned(),
            good[..good.len() / 2].to_owned(),
            good.replace("\"version\":1", "\"version\":2"),
            good.replace("\"passes\":1", "\"passes\":2"),
            good.replace("AwMD", "AwME"),
            good.replace("\"passes\":1", "\"passes\":1,\"more\":1"),
            " ".repeat(MAX_FILE as usize + 1),
        ] {
            assert_ne!(bad, good);
            fs::write(&path, &bad).unwrap();
            assert_eq!(read(&path), damaged, "{bad:.60}");
        }
        fs::remove_file(&path).unwrap();
        fs::create_dir(&path).unwrap();
        assert_eq!(read(&path), damaged);
    }

    #[cfg(unix)]
    #[test]
    fn a_link_is_not_followed_and_what_it_names_stays_as_it_is() {
        use std::os::unix::fs::{PermissionsExt as _, symlink};
        let dir = tempfile::tempdir().unwrap();
        let (path, link) = (dir.path().join("key"), dir.path().join("link"));
        let mode = |path: &Path| fs::metadata(path).unwrap().permissions().mode() & 0o777;
        let widen = || fs::set_permissions(&path, fs::Permissions::from_mode(0o644)).unwrap();
        write(&path, &password_file(3)).unwrap();
        widen();
        read(&path).unwrap();
        assert_eq!(mode(&path), 0o600);

        widen();
        symlink(&path, &link).unwrap();
        assert_eq!(read(&link), Err(Failure::Failed(Detail::Damaged)));
        assert!(forget_unfinished(&link).is_err());
        let leftover = dir.path().join("key.12345678.new");
        symlink(&path, &leftover).unwrap();
        forget_unfinished(&path).unwrap();
        assert!(leftover.is_symlink());
        // The same for the file that is locked.
        symlink(&path, dir.path().join("other.lock")).unwrap();
        assert!(lock(&dir.path().join("other")).is_err());
        assert_eq!(mode(&path), 0o644);

        // Writing puts a file in the place of the link.
        write(&link, &password_file(4)).unwrap();
        assert_eq!(read(&link).unwrap(), password_file(4));
        assert_eq!(read(&path).unwrap(), password_file(3));
    }

    #[cfg(target_os = "linux")]
    #[test]
    fn a_pipe_in_the_place_of_the_file_does_not_hang() {
        let dir = tempfile::tempdir().unwrap();
        let pipe = dir.path().join("key");
        let mode = rustix::fs::Mode::RUSR | rustix::fs::Mode::WUSR;
        rustix::fs::mkfifoat(rustix::fs::CWD, &pipe, mode).unwrap();
        assert_eq!(read(&pipe), Err(Failure::Failed(Detail::Damaged)));
        rustix::fs::mkfifoat(rustix::fs::CWD, dir.path().join("other.lock"), mode).unwrap();
        assert!(lock(&dir.path().join("other")).is_err());
    }

    #[test]
    fn what_a_key_is_bound_to_differs_in_every_part() {
        let hello = |name: &str, wrapped: &[u8], padding| Protection::Hello {
            name: name.to_owned(),
            credential: Bytes(vec![1; 32]),
            wrapped: Bytes(wrapped.to_vec()),
            padding,
            nonce: Bytes::default(),
            sealed: Bytes::default(),
        };
        let all = [
            password_file(3).protection.bound_to(&[4; 65]),
            password_file(3).protection.bound_to(&[5; 65]),
            hello("a", b"bc", Padding::Oaep).bound_to(&[4; 65]),
            hello("ab", b"c", Padding::Oaep).bound_to(&[4; 65]),
            hello("ab", b"c", Padding::Pkcs1).bound_to(&[4; 65]),
            Protection::Enclave {
                key: Bytes::default(),
            }
            .bound_to(&[4; 65]),
        ];
        for (i, one) in all.iter().enumerate() {
            assert!(all[i + 1..].iter().all(|other| other != one));
        }
    }
}
