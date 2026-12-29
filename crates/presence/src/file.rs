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
        /// The name Windows keeps the credential under.
        name: String,
        /// The SHA-256 of the credential's public key. It shows without a prompt that Windows
        /// Hello was reset and the credential is another one now.
        credential: Bytes,
        challenge: Bytes,
        nonce: Bytes,
        sealed: Bytes,
    },
    Enclave {
        /// What CryptoKit calls the key's data representation: encrypted, for this Mac's chip.
        key: Bytes,
    },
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
                challenge,
                ..
            } => {
                add(b"hello");
                add(public_key);
                add(name.as_bytes());
                add(&credential.0);
                add(&challenge.0);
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
    let meta = match fs::symlink_metadata(path) {
        Ok(meta) => meta,
        Err(error) if error.kind() == io::ErrorKind::NotFound => {
            return Err(Failure::Failed(Detail::Missing));
        }
        Err(_) => return Err(Failure::Failed(Detail::File)),
    };
    if !meta.is_file() || meta.len() > MAX_FILE {
        return Err(Failure::Failed(Detail::Damaged));
    }
    let read = || -> io::Result<Vec<u8>> {
        private::make_private(path)?;
        let mut bytes = Vec::new();
        fs::File::open(path)?
            .take(MAX_FILE + 1)
            .read_to_end(&mut bytes)?;
        Ok(bytes)
    };
    let bytes = read().map_err(|_| Failure::Failed(Detail::File))?;
    let damaged = Failure::Failed(Detail::Damaged);
    let file: KeyFile = serde_json::from_slice(&bytes).map_err(|_| damaged.clone())?;
    if file.version != VERSION || file.key().is_none() || file.check.0 != file.checksum() {
        return Err(damaged);
    }
    Ok(file)
}

/// Puts `file` at `path` in one step, so a crash leaves the old one or the new one.
pub(crate) fn write(path: &Path, file: &KeyFile) -> Result<(), Failure> {
    let mut name = path.as_os_str().to_owned();
    name.push(format!(".{:08x}.new", OsRng.next_u32()));
    let new = PathBuf::from(name);
    let put = || -> io::Result<()> {
        let mut out = private::create_private(&new)?;
        out.write_all(&serde_json::to_vec(file)?)?;
        out.sync_all()?;
        drop(out);
        fs::rename(&new, path)
    };
    put().map_err(|_| {
        let _ = fs::remove_file(&new);
        Failure::Failed(Detail::File)
    })
}

/// Held while a file is read and changed. Two approvals at once would otherwise count one wrong
/// try instead of two. Let go when it is dropped, also by a program that is stopped.
pub(crate) struct Lock(#[allow(dead_code)] fs::File);

pub(crate) fn lock(path: &Path) -> Result<Lock, Failure> {
    let mut name = path.as_os_str().to_owned();
    name.push(".lock");
    let name = PathBuf::from(name);
    let take = || -> io::Result<fs::File> {
        let file = match private::create_private(&name) {
            Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {
                fs::OpenOptions::new().write(true).open(&name)?
            }
            other => other?,
        };
        file.lock()?;
        Ok(file)
    };
    take().map(Lock).map_err(|_| Failure::Failed(Detail::File))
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
    fn a_link_is_not_followed_and_a_wide_mode_is_narrowed() {
        use std::os::unix::fs::PermissionsExt as _;
        let dir = tempfile::tempdir().unwrap();
        let (path, link) = (dir.path().join("key"), dir.path().join("link"));
        write(&path, &password_file(3)).unwrap();
        fs::set_permissions(&path, fs::Permissions::from_mode(0o644)).unwrap();
        read(&path).unwrap();
        let mode = fs::metadata(&path).unwrap().permissions().mode();
        assert_eq!(mode & 0o777, 0o600);
        std::os::unix::fs::symlink(&path, &link).unwrap();
        assert_eq!(read(&link), Err(Failure::Failed(Detail::Damaged)));
    }

    #[test]
    fn what_a_key_is_bound_to_differs_in_every_part() {
        let hello = |name: &str, challenge: &[u8]| Protection::Hello {
            name: name.to_owned(),
            credential: Bytes(vec![1; 32]),
            challenge: Bytes(challenge.to_vec()),
            nonce: Bytes::default(),
            sealed: Bytes::default(),
        };
        let all = [
            password_file(3).protection.bound_to(&[4; 65]),
            password_file(3).protection.bound_to(&[5; 65]),
            hello("a", b"bc").bound_to(&[4; 65]),
            hello("ab", b"c").bound_to(&[4; 65]),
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
