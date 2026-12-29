//! The link to a Connect service, kept in `<data dir>/connect-link.json`: the service address,
//! the computer's credential, its private key and the account it is linked to.
//!
//! The file holds secrets (PROTOCOL.md §7.1 asks for the computer's private key to be kept in
//! 0600 or OS-protected storage), so it is written apart from `instance.sqlite`: created with mode
//! 0600 on Unix, and on Windows created with an access list for this user alone
//! (`zerohead_runner::platform::private`), and replaced atomically through a temporary file in the
//! same folder. On Windows each read checks that list again and narrows a wider one; on Unix the
//! mode is set when the file is written and not read back. The CLI writes it (`zerohead connect`,
//! `zerohead disconnect`); a running server re-reads it every half second, so linking and
//! unlinking reach it without a message from the CLI.
//!
//! There are two shapes. A link from before trust lists is the object it always was. One that was
//! made with a list has the same object under `link`, beside `list_id`: a program that knows
//! nothing of lists refuses that file, and this one refuses it when its database does not know the
//! list (`account::Account::fits`). Otherwise an older program, or a database that was lost or put
//! back, would let every device in that has a valid pass.

use std::collections::BTreeMap;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, MutexGuard};

use serde::{Deserialize, Serialize};
use url::Url;
use zerohead_link::{AccountInfo, ComputerKeys, ComputerLink};

const FILE: &str = "connect-link.json";

/// What this server offered to services (`account.host_offer`), in the same file, beside the link or
/// alone.
#[derive(Default)]
struct Offers {
    /// The key for each service it has no link with yet, by the service's address.
    host_keys: BTreeMap<String, ComputerKeys>,
    /// Public keys that were shown and then not approved here. None is used or taken again,
    /// whatever list has it. Only the key of a link that goes on without the account is still in
    /// use beside this.
    withdrawn: Vec<String>,
    /// The computer ID of the link from before lists, while the link with a list takes its place and
    /// the database does not have that list yet. Without it the devices from before would lose
    /// theirs when the computer stops right then.
    before: Option<String>,
}

impl Offers {
    fn is_empty(&self) -> bool {
        self.host_keys.is_empty() && self.withdrawn.is_empty()
    }
}

/// One change of the file at a time: each reads it first and keeps what is not its own.
static CHANGES: Mutex<()> = Mutex::new(());

fn change() -> MutexGuard<'static, ()> {
    CHANGES
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// Everything the server needs to run the link.
#[derive(Clone, Serialize, Deserialize)]
pub struct StoredLink {
    /// The service's origin, as validated by [`service_url`].
    pub service_url: String,
    pub computer: ComputerLink,
    pub keys: ComputerKeys,
    pub account: AccountInfo,
    pub linked_at: i64,
    /// The trust list this computer was let into, hex. `None` for a link from before lists.
    #[serde(skip)]
    pub list_id: Option<String>,
}

impl std::fmt::Debug for StoredLink {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("StoredLink")
            .field("service_url", &self.service_url)
            .field("computer", &self.computer)
            .field("account", &self.account)
            .field("list_id", &self.list_id)
            .finish_non_exhaustive()
    }
}

/// The path of the link file in a data directory.
pub fn path(home: &Path) -> PathBuf {
    home.join(FILE)
}

/// The stored link, `None` when the install is not linked. A file that cannot be read or
/// parsed is an error: the server reports it and makes no connection.
pub fn load(home: &Path) -> Result<Option<StoredLink>, String> {
    Ok(read(home)?.0)
}

fn read(home: &Path) -> Result<(Option<StoredLink>, Offers), String> {
    // Windows: the access list is checked on every read (the server reads every half second; the
    // check is two system calls, no process) and narrowed when it is wider; a failure refuses it.
    #[cfg(windows)]
    match zerohead_runner::platform::private::make_private(&path(home)) {
        Ok(_) => {}
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(Default::default()),
        Err(error) => return Err(format!("could not read {FILE}: {error}")),
    }
    let bytes = match std::fs::read(path(home)) {
        Ok(bytes) => bytes,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => {
            return Ok(Default::default());
        }
        Err(error) => return Err(format!("could not read {FILE}: {error}")),
    };
    // The place of a fault and never the words of `serde_json`, which can quote a value.
    let broken = |error: serde_json::Error| format!("{FILE} is not valid (line {})", error.line());
    let mut fields: serde_json::Map<String, serde_json::Value> =
        serde_json::from_slice(&bytes).map_err(broken)?;
    let mut offers = Offers::default();
    if let Some(keys) = fields.remove("host_keys") {
        offers.host_keys = serde_json::from_value(keys).map_err(broken)?;
    }
    if let Some(keys) = fields.remove("withdrawn") {
        offers.withdrawn = serde_json::from_value(keys).map_err(broken)?;
    }
    if let Some(id) = fields.remove("before") {
        offers.before = Some(serde_json::from_value(id).map_err(broken)?);
    }
    if fields.is_empty() && !offers.is_empty() {
        return Ok((None, offers));
    }
    let list_id: Option<String> = match fields.remove("list_id") {
        Some(id) => Some(serde_json::from_value(id).map_err(broken)?),
        None => None,
    };
    let link = match (&list_id, fields.remove("link")) {
        (Some(_), Some(link)) => link,
        (None, None) => fields.into(),
        _ => return Err(format!("{FILE} is not valid")),
    };
    let link = StoredLink {
        list_id,
        ..serde_json::from_value(link).map_err(broken)?
    };
    service_url(&link.service_url).map_err(|error| format!("{FILE}: {error}"))?;
    Ok((Some(link), offers))
}

/// Writes the link, replacing any other one. A key that was offered to its service is not needed
/// any more.
pub fn save(home: &Path, link: &StoredLink) -> std::io::Result<()> {
    save_in_place_of(home, link, None)
}

/// The same, while the database does not have the list of the link yet. `before` is the computer ID
/// of the link from before lists, and [`save`] forgets it.
pub(crate) fn save_in_place_of(
    home: &Path,
    link: &StoredLink,
    before: Option<&str>,
) -> std::io::Result<()> {
    let _one = change();
    let mut offers = read(home).map(|(_, offers)| offers).unwrap_or_default();
    offers.host_keys.remove(&link.service_url);
    offers.before = before.map(str::to_owned);
    write(home, Some(link), &offers)
}

/// The link as it was before `tried`, whose list could not be stored. Its key is an offer again: it
/// is in that list already, so trying once more needs the same one.
pub(crate) fn put_back(
    home: &Path,
    link: Option<&StoredLink>,
    tried: &StoredLink,
) -> std::io::Result<()> {
    let _one = change();
    let mut offers = read(home).map(|(_, offers)| offers).unwrap_or_default();
    offers.before = None;
    if link.is_none_or(|link| link.keys.public_key != tried.keys.public_key) {
        let service = tried.service_url.clone();
        offers.host_keys.insert(service, tried.keys.clone());
    }
    write(home, link, &offers)
}

/// The computer ID from before lists, when this computer stopped while it took this list.
pub(crate) fn in_place_of(home: &Path, list_id: &str) -> Result<Option<String>, String> {
    let (link, offers) = read(home)?;
    let same = link.is_some_and(|link| link.list_id.as_deref() == Some(list_id));
    Ok(offers.before.filter(|_| same))
}

/// The key this server offers to a service before it has a link with it. It stays the same until
/// it is used or [`withdraw`] drops it, so that what was signed for it can still be taken.
pub(crate) fn host_key(home: &Path, service: &str) -> Result<ComputerKeys, String> {
    let _one = change();
    let (link, mut offers) = read(home)?;
    if let Some(keys) = offers.host_keys.get(service) {
        return Ok(keys.clone());
    }
    let keys = zerohead_link::generate_computer_keys();
    offers.host_keys.insert(service.to_owned(), keys.clone());
    write(home, link.as_ref(), &offers)
        .map_err(|error| format!("could not write {FILE}: {error}"))?;
    Ok(keys)
}

/// The key is over as an offer, for good, and the next offer to this service has a new one.
pub(crate) fn withdraw(home: &Path, service: &str, public_key: &[u8]) -> Result<(), String> {
    let _one = change();
    let (link, mut offers) = read(home)?;
    if (offers.host_keys.get(service)).is_some_and(|keys| keys.public_key == public_key) {
        offers.host_keys.remove(service);
    }
    let key = zerohead_link::account::base64url(public_key);
    if !offers.withdrawn.contains(&key) {
        offers.withdrawn.push(key);
    }
    write(home, link.as_ref(), &offers).map_err(|error| format!("could not write {FILE}: {error}"))
}

pub(crate) fn is_withdrawn(home: &Path, public_key: &[u8]) -> Result<bool, String> {
    let key = zerohead_link::account::base64url(public_key);
    Ok(read(home)?.1.withdrawn.contains(&key))
}

fn write(home: &Path, link: Option<&StoredLink>, offers: &Offers) -> std::io::Result<()> {
    if link.is_none() && offers.is_empty() {
        return remove(home).map(|_| ());
    }
    let mut fields = serde_json::json!({});
    if let Some(link) = link {
        let plain = serde_json::to_value(link).map_err(std::io::Error::other)?;
        fields = match &link.list_id {
            Some(id) => serde_json::json!({ "list_id": id, "link": plain }),
            None => plain,
        };
    }
    if !offers.host_keys.is_empty() {
        fields["host_keys"] =
            serde_json::to_value(&offers.host_keys).map_err(std::io::Error::other)?;
    }
    if !offers.withdrawn.is_empty() {
        fields["withdrawn"] = offers.withdrawn.clone().into();
    }
    if let (Some(_), Some(before)) = (link, &offers.before) {
        fields["before"] = before.clone().into();
    }
    write_private(home, FILE, &fields)
}

/// Replaces a file in the data directory through a temporary one that is this user's only from
/// the moment it exists.
pub fn write_private(home: &Path, name: &str, json: &serde_json::Value) -> std::io::Result<()> {
    std::fs::create_dir_all(home)?;
    // Of its own for each call: two at once must not write into one file.
    static COUNT: AtomicU64 = AtomicU64::new(0);
    let count = COUNT.fetch_add(1, Ordering::Relaxed);
    let temporary = home.join(format!("{name}.{}-{count}.tmp", std::process::id()));
    let _ = std::fs::remove_file(&temporary);
    let write = || {
        let mut file = zerohead_runner::platform::private::create_private(&temporary)?;
        file.write_all(&serde_json::to_vec_pretty(json).map_err(std::io::Error::other)?)?;
        file.sync_all()?;
        drop(file);
        std::fs::rename(&temporary, home.join(name))?;
        // The new name is on the disk too, before anything that counts on it.
        #[cfg(unix)]
        std::fs::File::open(home)?.sync_all()?;
        Ok(())
    };
    let written = write();
    if written.is_err() {
        let _ = std::fs::remove_file(&temporary);
    }
    written
}

/// Lets go of the link, also when the file cannot be read, and keeps which keys were withdrawn.
pub(crate) fn clear(home: &Path) -> std::io::Result<()> {
    let _one = change();
    let offers = Offers {
        host_keys: BTreeMap::new(),
        before: None,
        ..read(home).map(|(_, offers)| offers).unwrap_or_default()
    };
    write(home, None, &offers)
}

/// Deletes the file. `false` if there was none.
pub fn remove(home: &Path) -> std::io::Result<bool> {
    match std::fs::remove_file(path(home)) {
        Ok(()) => Ok(true),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(false),
        Err(error) => Err(error),
    }
}

/// Checks a Connect service address: `https`, or `http` to a loopback address for development
/// and tests; an origin only (no path, query, fragment or credentials), because the access
/// passes' issuer is compared with it exactly.
pub fn service_url(raw: &str) -> Result<Url, String> {
    let url = Url::parse(raw.trim()).map_err(|error| format!("not a URL: {error}"))?;
    if !url.username().is_empty() || url.password().is_some() {
        return Err("the service address must not contain a user name or password".into());
    }
    if url.path() != "/" || url.query().is_some() || url.fragment().is_some() {
        return Err(
            "the service address must be an origin such as https://connect.example, with no path"
                .into(),
        );
    }
    let loopback = match url.host() {
        Some(url::Host::Domain(name)) => name.eq_ignore_ascii_case("localhost"),
        Some(url::Host::Ipv4(ip)) => ip.is_loopback(),
        Some(url::Host::Ipv6(ip)) => ip.is_loopback(),
        None => return Err("the service address has no host".into()),
    };
    match url.scheme() {
        "https" => Ok(url),
        "http" if loopback => Ok(url),
        "http" => Err("the service address must use https (plain http is allowed only for a loopback address)".into()),
        other => Err(format!("the service address must use https, not {other}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_https_origins_and_loopback_http_are_service_addresses() {
        for good in [
            "https://connect.example",
            "https://connect.example/",
            "https://connect.example:8443",
            "http://127.0.0.1:8787",
            "http://localhost:8787",
            "http://[::1]:8787",
        ] {
            assert!(service_url(good).is_ok(), "{good}");
        }
        for bad in [
            "http://connect.example",
            "http://192.168.1.5:8787",
            "ws://127.0.0.1:8787",
            "ftp://connect.example",
            "https://connect.example/base",
            "https://connect.example/?x=1",
            "https://connect.example/#x",
            "https://user:pass@connect.example",
            "connect.example",
            "",
        ] {
            assert!(service_url(bad).is_err(), "{bad}");
        }
    }

    #[test]
    fn whoever_asks_at_once_gets_the_same_key() {
        let dir = tempfile::tempdir().unwrap();
        let service = "https://connect.example";
        for _ in 0..20 {
            let ask = || host_key(dir.path(), service).unwrap().public_key.clone();
            let keys = std::thread::scope(|all| {
                let asked: Vec<_> = (0..8).map(|_| all.spawn(ask)).collect();
                asked
                    .into_iter()
                    .map(|one| one.join().unwrap())
                    .collect::<Vec<_>>()
            });
            assert!(keys.iter().all(|key| *key == keys[0]));
            withdraw(dir.path(), service, &keys[0]).unwrap();
        }
        let left = std::fs::read_dir(dir.path()).unwrap().count();
        assert_eq!(left, 1, "no temporary file stays");
        assert_eq!(read(dir.path()).unwrap().1.withdrawn.len(), 20);
    }

    #[test]
    fn the_link_file_round_trips_and_is_private() {
        let dir = tempfile::tempdir().unwrap();
        assert!(load(dir.path()).unwrap().is_none());
        let link = StoredLink {
            service_url: "https://connect.example".into(),
            computer: ComputerLink {
                computer_id: "c".into(),
                user_id: "u".into(),
                credential: "zhc_secret".into(),
            },
            keys: zerohead_link::generate_computer_keys(),
            account: AccountInfo {
                id: "u".into(),
                email: "owner@example.test".into(),
                name: "Owner".into(),
            },
            linked_at: 1,
            list_id: None,
        };
        save(dir.path(), &link).unwrap();
        save(dir.path(), &link).unwrap();
        let loaded = load(dir.path()).unwrap().unwrap();
        assert_eq!(loaded.computer.credential, "zhc_secret");
        assert_eq!(loaded.keys.public_key, link.keys.public_key);
        assert!(!format!("{loaded:?}").contains("zhc_secret"));
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let mode = std::fs::metadata(path(dir.path()))
                .unwrap()
                .permissions()
                .mode();
            assert_eq!(mode & 0o777, 0o600);
        }
        // A key that was offered lives beside the link, or alone.
        let offered = host_key(dir.path(), "https://other.example").unwrap();
        let again = host_key(dir.path(), "https://other.example").unwrap();
        assert_eq!(offered.public_key, again.public_key);
        assert!(load(dir.path()).unwrap().is_some());
        remove(dir.path()).unwrap();
        host_key(dir.path(), "https://connect.example").unwrap();
        assert!(load(dir.path()).unwrap().is_none());
        save(dir.path(), &link).unwrap();
        assert!(read(dir.path()).unwrap().1.is_empty(), "it is in use now");

        // One that was not approved is never offered again, also after the link is gone.
        let shown = host_key(dir.path(), "https://other.example").unwrap();
        withdraw(dir.path(), "https://other.example", &shown.public_key).unwrap();
        let next = host_key(dir.path(), "https://other.example").unwrap();
        assert_ne!(next.public_key, shown.public_key);
        assert!(load(dir.path()).unwrap().is_some());
        clear(dir.path()).unwrap();
        assert!(load(dir.path()).unwrap().is_none());
        assert!(is_withdrawn(dir.path(), &shown.public_key).unwrap());
        assert!(!is_withdrawn(dir.path(), &next.public_key).unwrap());

        // With a list the file has a shape that a program from before does not take.
        let with_list = StoredLink {
            list_id: Some("aa".into()),
            ..link.clone()
        };
        save(dir.path(), &with_list).unwrap();
        let loaded = load(dir.path()).unwrap().unwrap();
        assert_eq!(loaded.list_id.as_deref(), Some("aa"));
        assert_eq!(loaded.computer.credential, "zhc_secret");
        let bytes = std::fs::read(path(dir.path())).unwrap();
        assert!(serde_json::from_slice::<StoredLink>(&bytes).is_err());
        save(dir.path(), &link).unwrap();
        let bytes = std::fs::read(path(dir.path())).unwrap();
        assert!(serde_json::from_slice::<StoredLink>(&bytes).is_ok());

        std::fs::write(path(dir.path()), b"{").unwrap();
        assert!(load(dir.path()).is_err());
        std::fs::write(path(dir.path()), br#"{"credential":"zhc_secret"}"#).unwrap();
        assert!(!load(dir.path()).unwrap_err().contains("zhc_secret"));
        assert!(remove(dir.path()).unwrap());
        assert!(!remove(dir.path()).unwrap());
    }
}
