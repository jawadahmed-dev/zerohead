//! Answers the app's requests one after the other.

use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, PoisonError};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use p256::ecdsa::SigningKey;
use zeroize::Zeroizing;

use crate::file::{self, Bytes, Key, KeyFile, Protection, Tries};
use crate::password::{self, Cost};
use crate::protocol::{
    self, Answer, Detail, Extra, Failure, KeyStatus, Kind, Lines, MAX_LINE, Request, Signature, Way,
};
use crate::sealed;

/// What the system's own prompt needs to know.
pub(crate) struct Ask<'a> {
    /// Windows Hello has no place for it.
    #[cfg_attr(windows, allow(dead_code))]
    pub(crate) reason: &'a str,
    /// The app's window on Windows, so that the prompt comes in front of it.
    pub(crate) window: Option<u64>,
}

/// A key that the system itself guards: Touch ID and the Mac's password, or Windows Hello.
pub(crate) trait SystemKeys {
    /// How it would ask now, if it can. Asks nobody.
    fn way(&self) -> Option<Way>;

    /// Whether the system still has its part of this key, as far as it says so without a prompt.
    fn check(&self, protection: &Protection) -> Result<(), Failure>;

    /// Gives the key itself too, unless the system keeps it.
    fn create(&self, window: Option<u64>) -> Result<(KeyFile, Option<SigningKey>), Failure>;

    /// Asks the person once and signs all messages.
    fn sign(
        &self,
        protection: &Protection,
        public_key: &Key,
        messages: &[Bytes],
        ask: &Ask<'_>,
    ) -> Result<Vec<Signature>, Failure>;

    /// Takes the system's part away, where it keeps one.
    fn forget(&self, protection: &Protection);
}

pub(crate) struct Helper<'a> {
    system: Option<&'a dyn SystemKeys>,
    cost: Cost,
    now: fn() -> u64,
    fresh: Fresh,
    fresh_for: Duration,
}

/// The one exception to "every signature asks": a key that the person has just made may sign once
/// more without a second question, because the first entry of a new list follows at once. It is in
/// this process only, for the very next request, and wiped (as [`SigningKey`] does when it is
/// dropped) by that request, whatever it is, or after [`FRESH_FOR`].
type Fresh = Arc<Mutex<Option<FreshKey>>>;

const FRESH_FOR: Duration = Duration::from_secs(120);

struct FreshKey {
    file: PathBuf,
    key: SigningKey,
    made: u64,
}

fn take(fresh: &Fresh) -> Option<FreshKey> {
    fresh.lock().unwrap_or_else(PoisonError::into_inner).take()
}

/// Where a password comes from when one is needed.
type AskPassword<'a> = &'a mut dyn FnMut() -> Result<Zeroizing<Vec<u8>>, Failure>;

impl<'a> Helper<'a> {
    pub(crate) fn new(system: Option<&'a dyn SystemKeys>, cost: Cost) -> Self {
        Self {
            system,
            cost,
            now: || {
                SystemTime::now()
                    .duration_since(UNIX_EPOCH)
                    .map_or(0, |time| time.as_secs())
            },
            fresh: Fresh::default(),
            fresh_for: FRESH_FOR,
        }
    }

    pub(crate) fn serve(&self, input: impl Read, mut output: impl Write) -> io::Result<()> {
        let mut lines = Lines::new(input);
        loop {
            let line = match lines.next(MAX_LINE) {
                Ok(Some(line)) => line,
                Ok(None) => return Ok(()),
                Err(error) => {
                    // What follows cannot be told apart from this line, so it is the last answer.
                    let failure = Failure::Failed(Detail::BadRequest);
                    protocol::write(&mut output, &Answer::failure(None, &failure))?;
                    return Err(error);
                }
            };
            let fresh = take(&self.fresh);
            let answer = match serde_json::from_slice::<Request>(&line) {
                Ok(request) => {
                    let id = request.id();
                    let mut ask = || {
                        protocol::write(&mut output, &Answer::password(id))
                            .map_err(|_| Failure::Failed(Detail::System))?;
                        match lines.next(password::MAX_BYTES) {
                            Ok(Some(password)) if !password.is_empty() => Ok(password),
                            Ok(_) => Err(Failure::Cancelled),
                            Err(_) => Err(Failure::Failed(Detail::BadPassword)),
                        }
                    };
                    match self.answer(&request, fresh, &mut ask) {
                        Ok(result) => Answer::ok(id, result),
                        Err(failure) => Answer::failure(Some(id), &failure),
                    }
                }
                Err(_) => Answer::failure(None, &Failure::Failed(Detail::BadRequest)),
            };
            protocol::write(&mut output, &answer)?;
        }
    }

    fn answer(
        &self,
        request: &Request,
        fresh: Option<FreshKey>,
        ask: AskPassword<'_>,
    ) -> Result<Extra, Failure> {
        if !request.valid() {
            return Err(Failure::Failed(Detail::BadRequest));
        }
        match request {
            Request::Status { file, .. } => Ok(self.status(file.as_deref())),
            Request::Create {
                file,
                way,
                window,
                sign_once,
                ..
            } => {
                let (created, key) = self.create(file, *way, *window, ask)?;
                let key = key.filter(|_| *sign_once);
                Ok(Extra::Created {
                    public_key: created.public_key,
                    way: created.way,
                    sign_once: key.map(|key| self.keep(file, key)).is_some(),
                })
            }
            Request::Sign {
                file,
                public_key,
                reason,
                messages,
                window,
                ..
            } => {
                let system = Ask {
                    reason,
                    window: *window,
                };
                let signatures = match self.sign_fresh(fresh, file, public_key, messages) {
                    Some(signatures) => signatures,
                    None => self.sign(file, public_key, messages, &system, ask)?,
                };
                let signatures = signatures.iter().map(|one| Bytes(one.to_vec())).collect();
                Ok(Extra::Signed { signatures })
            }
            Request::Forget { file, .. } => self.forget(file),
        }
    }

    fn status(&self, file: Option<&Path>) -> Extra {
        let system = self.system.and_then(SystemKeys::way);
        let ways = system.into_iter().chain([Way::Password]).collect();
        let key = file.and_then(|path| match file::read(path) {
            Ok(file) => Some(self.key_status(file, system)),
            Err(Failure::Failed(Detail::Missing)) => None,
            Err(failure) => Some(KeyStatus {
                public_key: None,
                way: None,
                ready: false,
                wait_seconds: 0,
                problem: detail(&failure),
            }),
        });
        Extra::Status { ways, key }
    }

    fn key_status(&self, file: KeyFile, system: Option<Way>) -> KeyStatus {
        let mut status = KeyStatus {
            public_key: Some(file.public_key),
            way: Some(Way::Password),
            ready: true,
            wait_seconds: 0,
            problem: None,
        };
        let way = match &file.protection {
            Protection::Password { tries, .. } => {
                status.wait_seconds = tries.seconds_left((self.now)());
                return status;
            }
            Protection::Hello { .. } => Way::WindowsHello,
            Protection::Enclave { .. } => match system {
                Some(way @ Way::MacPassword) => way,
                _ => Way::TouchId,
            },
        };
        let checked = self.system.map(|system| system.check(&file.protection));
        status.way = Some(way);
        status.ready = system == Some(way) && checked == Some(Ok(()));
        // Any other failure can pass.
        let gone = Some(Err(Failure::Failed(Detail::Gone)));
        status.problem = (checked == gone).then_some(Detail::Gone);
        status
    }

    fn create(
        &self,
        path: &Path,
        kind: Kind,
        window: Option<u64>,
        ask: AskPassword<'_>,
    ) -> Result<(Created, Option<SigningKey>), Failure> {
        // Asked for before the file is locked, because a person can take as long as they like.
        let password = match kind {
            Kind::System => None,
            Kind::Password => {
                free(path)?;
                let password = ask()?;
                if !password::acceptable(&password) {
                    return Err(Failure::Failed(Detail::BadPassword));
                }
                Some(password)
            }
        };
        let _lock = file::lock(path)?;
        free(path)?;
        let ((file, key), way) = match password {
            Some(password) => {
                let (file, key) = password::create(&password, self.cost)?;
                ((file, Some(key)), Way::Password)
            }
            None => {
                let system = self.system.ok_or(Failure::Unavailable)?;
                let way = system.way().ok_or(Failure::Unavailable)?;
                (system.create(window)?, way)
            }
        };
        file::write(path, &file).inspect_err(|_| {
            if let Some(system) = self.system {
                system.forget(&file.protection);
            }
        })?;
        let public_key = file.public_key;
        Ok((Created { public_key, way }, key))
    }

    fn keep(&self, path: &Path, key: SigningKey) {
        *self.fresh.lock().unwrap_or_else(PoisonError::into_inner) = Some(FreshKey {
            file: path.to_owned(),
            key,
            made: (self.now)(),
        });
        let (fresh, time) = (Arc::clone(&self.fresh), self.fresh_for);
        std::thread::spawn(move || {
            std::thread::sleep(time);
            // Another key can only be there when the app made two within the time. That one then
            // asks a little early.
            take(&fresh);
        });
    }

    /// None when the person has to be asked.
    fn sign_fresh(
        &self,
        fresh: Option<FreshKey>,
        path: &Path,
        expected: &Bytes,
        messages: &[Bytes],
    ) -> Option<Vec<Signature>> {
        let fresh = fresh?;
        // The clock on the wall too, because the timer stands still while a laptop sleeps.
        let age = (self.now)().checked_sub(fresh.made)?;
        let public_key = expected_key(&file::read(path).ok()?, expected).ok()?;
        (fresh.file == path
            && age < self.fresh_for.as_secs()
            && sealed::public_key(&fresh.key) == public_key)
            .then(|| sealed::sign(&fresh.key, messages))
    }

    fn sign(
        &self,
        path: &Path,
        expected: &Bytes,
        messages: &[Bytes],
        ask_system: &Ask<'_>,
        ask: AskPassword<'_>,
    ) -> Result<Vec<Signature>, Failure> {
        let file = file::read(path)?;
        let public_key = expected_key(&file, expected)?;
        let Protection::Password { tries, .. } = &file.protection else {
            let system = self.system.ok_or(Failure::Unavailable)?;
            return system.sign(&file.protection, &public_key, messages, ask_system);
        };
        self.not_locked(tries)?;
        let password = ask()?;

        // The person typed for a while, so everything is read again, now with nobody beside us.
        let _lock = file::lock(path)?;
        let mut file = file::read(path)?;
        expected_key(&file, expected)?;
        let before = *tries_of(&mut file)?;
        self.not_locked(&before)?;
        // Counted before the password is tried: stopping this program in between gains nothing.
        let counted = before.one_more((self.now)());
        *tries_of(&mut file)? = counted;
        file::write(path, &file)?;

        let signed = password::sign(&file.protection, &public_key, &password, messages);
        *tries_of(&mut file)? = match &signed {
            Ok(None) => {
                return Err(Failure::WrongPassword {
                    wait_seconds: counted.seconds_left((self.now)()),
                });
            }
            Ok(Some(_)) => Tries::default(),
            // Not the person's mistake, so it does not count.
            Err(_) => before,
        };
        file::write(path, &file)?;
        signed.map(|signatures| signatures.unwrap_or_default())
    }

    fn not_locked(&self, tries: &Tries) -> Result<(), Failure> {
        match tries.seconds_left((self.now)()) {
            0 => Ok(()),
            seconds => Err(Failure::Locked {
                wait_seconds: Some(seconds),
            }),
        }
    }

    /// Also takes away a file that cannot be read, because nothing can be done with it.
    fn forget(&self, path: &Path) -> Result<Extra, Failure> {
        let _lock = file::lock(path)?;
        match file::read(path) {
            Err(Failure::Failed(Detail::Missing)) => return Ok(Extra::Nothing),
            Ok(file) => {
                if let Some(system) = self.system {
                    system.forget(&file.protection);
                }
            }
            Err(_) => {}
        }
        std::fs::remove_file(path).map_err(|_| Failure::Failed(Detail::File))?;
        Ok(Extra::Nothing)
    }
}

struct Created {
    public_key: Bytes,
    way: Way,
}

/// A key is never written over: the trust list may still name it.
fn free(path: &Path) -> Result<(), Failure> {
    match file::read(path) {
        Err(Failure::Failed(Detail::Missing)) => Ok(()),
        Err(failure @ Failure::Failed(Detail::File)) => Err(failure),
        _ => Err(Failure::Failed(Detail::Exists)),
    }
}

fn expected_key(file: &KeyFile, expected: &Bytes) -> Result<Key, Failure> {
    match file.key() {
        Some(key) if file.public_key == *expected => Ok(key),
        _ => Err(Failure::Failed(Detail::OtherKey)),
    }
}

/// Fails when the file was changed to another kind of key while the person typed.
fn tries_of(file: &mut KeyFile) -> Result<&mut Tries, Failure> {
    match &mut file.protection {
        Protection::Password { tries, .. } => Ok(tries),
        _ => Err(Failure::Failed(Detail::OtherKey)),
    }
}

fn detail(failure: &Failure) -> Option<Detail> {
    match failure {
        Failure::Failed(detail) => Some(*detail),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use std::cell::{Cell, RefCell};
    use std::collections::VecDeque;
    use std::path::PathBuf;
    use std::rc::Rc;

    use serde_json::{Value, json};

    use super::*;
    use crate::enclave::{self, EnclaveKeys};
    use crate::hello::{self, HelloKeys};
    use crate::protocol::LABEL;

    const CHEAP: Cost = Cost {
        memory_kib: 64,
        passes: 1,
    };
    const RIGHT: &str = "a right password";

    thread_local! {
        static NOW: Cell<u64> = const { Cell::new(1_000_000) };
    }

    struct Desk {
        dir: tempfile::TempDir,
    }

    /// Says one request, gives the answers, and types `passwords` when they are asked for.
    fn talk(system: Option<&dyn SystemKeys>, request: &Value, passwords: &[&str]) -> Vec<Value> {
        let mut input = request.to_string();
        for password in passwords {
            input.push('\n');
            input.push_str(password);
        }
        input.push('\n');
        let mut output = Vec::new();
        let mut helper = Helper::new(system, CHEAP);
        helper.now = || NOW.get();
        helper.serve(input.as_bytes(), &mut output).unwrap();
        let text = String::from_utf8(output).unwrap();
        for password in passwords {
            assert!(password.is_empty() || !text.contains(password), "{text}");
        }
        text.lines()
            .map(|line| serde_json::from_str(line).unwrap())
            .collect()
    }

    fn message(text: &str) -> Bytes {
        Bytes([LABEL, text.as_bytes()].concat())
    }

    impl Desk {
        fn new() -> Self {
            Self {
                dir: tempfile::tempdir().unwrap(),
            }
        }

        fn file(&self) -> PathBuf {
            self.dir.path().join("approval-key")
        }

        fn create(&self, system: Option<&dyn SystemKeys>, passwords: &[&str]) -> Value {
            let way = if passwords.is_empty() {
                "system"
            } else {
                "password"
            };
            let request = json!({"id": 1, "command": "create", "file": self.file(), "way": way});
            let mut answers = talk(system, &request, passwords).into_iter();
            // A password that nobody asked for would be a request of its own.
            answers.find(|answer| answer["need"].is_null()).unwrap()
        }

        fn sign_request(&self, key: &Value) -> Value {
            json!({
                "id": 2, "command": "sign", "file": self.file(), "public_key": key,
                "reason": "approve Laptop", "messages": [message("one"), message("two")],
                "window": 7,
            })
        }

        fn sign(&self, system: Option<&dyn SystemKeys>, key: &Value, passwords: &[&str]) -> Value {
            let mut answers = talk(system, &self.sign_request(key), passwords);
            let last = answers.pop().unwrap();
            if !passwords.is_empty() && last["outcome"] != "locked" {
                assert_eq!(answers, [json!({"id": 2, "need": "password"})]);
            }
            last
        }

        fn status(&self, system: Option<&dyn SystemKeys>) -> Value {
            let request = json!({"id": 3, "command": "status", "file": self.file()});
            talk(system, &request, &[]).pop().unwrap()
        }
    }

    fn signed(answer: &Value, key: &Value) -> bool {
        let key: Bytes = serde_json::from_value(key.clone()).unwrap();
        let signatures: Vec<Bytes> = serde_json::from_value(answer["signatures"].clone()).unwrap();
        let signatures: Vec<Signature> = signatures
            .iter()
            .map(|one| one.0.as_slice().try_into().unwrap())
            .collect();
        answer["outcome"] == "ok"
            && sealed::verify(
                &key.0.try_into().unwrap(),
                &[message("one"), message("two")],
                &signatures,
            )
    }

    #[test]
    fn a_password_key_is_made_used_and_forgotten() {
        let desk = Desk::new();
        let none = json!({"id": 3, "outcome": "ok", "ways": ["password"], "key": null});
        assert_eq!(desk.status(None), none);
        let made = desk.create(None, &[RIGHT]);
        assert_eq!(made["outcome"], "ok", "{made}");
        assert_eq!(made["way"], "password");
        let key = &made["public_key"];
        assert_eq!(
            desk.status(None)["key"],
            json!({
                "public_key": key, "way": "password", "ready": true, "wait_seconds": 0,
                "problem": null,
            })
        );
        assert!(signed(&desk.sign(None, key, &[RIGHT]), key));

        let again = desk.create(None, &[RIGHT]);
        assert_eq!(again["detail"], "exists");

        let forget = json!({"id": 4, "command": "forget", "file": desk.file()});
        let done = [json!({"id": 4, "outcome": "ok"})];
        assert_eq!(talk(None, &forget, &[]), done);
        assert_eq!(talk(None, &forget, &[]), done, "nothing left to forget");
        assert!(!desk.file().exists());
        assert_eq!(desk.sign(None, key, &[])["detail"], "missing");
    }

    #[test]
    fn what_it_signs_is_an_entry_that_the_trust_list_takes() {
        use zerohead_trust::{Body, DeviceRecord, Entry, TrustList, key_id};
        let desk = Desk::new();
        let made = desk.create(None, &[RIGHT]);
        let key: Bytes = serde_json::from_value(made["public_key"].clone()).unwrap();
        let sign_key: Key = key.0.clone().try_into().unwrap();
        let other = || sealed::public_key(&sealed::new_key());
        let entry = Entry {
            number: 0,
            previous: [0; 32],
            at: 1,
            signer: key_id(&sign_key),
            body: Body::Start {
                account_id: "acc_1".to_owned(),
                service: "https://connect.example".to_owned(),
                device: DeviceRecord {
                    sign_key,
                    agree_key: other(),
                    name: "Desk".to_owned(),
                    platform: "linux".to_owned(),
                },
                recovery_key: other(),
            },
        };
        let payload = entry.payload();
        let mut request = desk.sign_request(&made["public_key"]);
        request["messages"] = json!([Bytes(Entry::message(&payload))]);
        let answer = talk(None, &request, &[RIGHT]).pop().unwrap();
        let signature: Bytes = serde_json::from_value(answer["signatures"][0].clone()).unwrap();
        let signature: Signature = signature.0.try_into().unwrap();
        TrustList::start(&zerohead_trust::signed(&payload, &signature)).unwrap();
    }

    #[test]
    fn wrong_passwords_are_counted_and_then_have_to_wait() {
        let desk = Desk::new();
        let made = desk.create(None, &[RIGHT]);
        let key = &made["public_key"];
        for _ in 0..4 {
            let wrong = desk.sign(None, key, &["a wrong password"]);
            assert_eq!(
                wrong,
                json!({"id": 2, "outcome": "wrong_password", "wait_seconds": 0})
            );
        }
        // The right one starts the count again.
        assert!(signed(&desk.sign(None, key, &[RIGHT]), key));
        for wait in [0, 0, 0, 0, 30] {
            let wrong = desk.sign(None, key, &["a wrong password"]);
            assert_eq!(wrong["wait_seconds"], wait);
        }
        // Nobody is asked for a password that would not be tried.
        let locked = [json!({"id": 2, "outcome": "locked", "wait_seconds": 30})];
        assert_eq!(talk(None, &desk.sign_request(key), &[]), locked);
        assert_eq!(desk.status(None)["key"]["wait_seconds"], 30);
        NOW.set(NOW.get() + 30);
        assert_eq!(
            desk.sign(None, key, &["a wrong password"])["wait_seconds"],
            60
        );
        NOW.set(NOW.get() + 60);
        assert!(signed(&desk.sign(None, key, &[RIGHT]), key));
        assert_eq!(desk.status(None)["key"]["wait_seconds"], 0);
    }

    #[test]
    fn a_password_that_is_not_given_or_not_good_makes_nothing() {
        let desk = Desk::new();
        assert_eq!(desk.create(None, &["too short"])["detail"], "bad_password");
        let long = "x".repeat(password::MAX_BYTES + 1);
        let request = json!({"id": 1, "command": "create", "file": desk.file(), "way": "password"});
        let mut output = Vec::new();
        let _ =
            Helper::new(None, CHEAP).serve(format!("{request}\n{long}\n").as_bytes(), &mut output);
        assert!(String::from_utf8(output).unwrap().contains("bad_password"));
        assert_eq!(desk.create(None, &[""])["outcome"], "cancelled");
        assert!(!desk.file().exists());

        let made = desk.create(None, &[RIGHT]);
        let key = &made["public_key"];
        assert_eq!(desk.sign(None, key, &[""])["outcome"], "cancelled");
        // The app closed its end instead of typing. It does not count as a try.
        let mut input = desk.sign_request(key).to_string();
        input.push('\n');
        let mut output = Vec::new();
        Helper::new(None, CHEAP)
            .serve(input.as_bytes(), &mut output)
            .unwrap();
        assert!(String::from_utf8(output).unwrap().contains("cancelled"));
        assert!(
            std::fs::read_to_string(desk.file())
                .unwrap()
                .contains(r#""wrong":0"#)
        );
    }

    #[test]
    fn a_damaged_or_swapped_file_asks_nobody() {
        let (desk, other) = (Desk::new(), Desk::new());
        let key = desk.create(None, &[RIGHT])["public_key"].clone();
        other.create(None, &[RIGHT]);
        std::fs::copy(other.file(), desk.file()).unwrap();
        let answers = talk(None, &desk.sign_request(&key), &[]);
        assert_eq!(
            answers,
            [json!({"id": 2, "outcome": "failed", "detail": "other_key"})]
        );

        std::fs::write(desk.file(), "{").unwrap();
        let answers = talk(None, &desk.sign_request(&key), &[]);
        assert_eq!(
            answers,
            [json!({"id": 2, "outcome": "failed", "detail": "damaged"})]
        );
        assert_eq!(desk.status(None)["key"]["problem"], "damaged");
        assert_eq!(desk.create(None, &[RIGHT])["detail"], "exists");
        let forget = json!({"id": 4, "command": "forget", "file": desk.file()});
        assert_eq!(talk(None, &forget, &[])[0]["outcome"], "ok");
    }

    #[test]
    fn requests_that_are_wrong_are_refused_before_anyone_is_asked() {
        let desk = Desk::new();
        let key = desk.create(None, &[RIGHT])["public_key"].clone();
        let good = desk.sign_request(&key);
        let with = |name: &str, value: Value| {
            let mut request = good.clone();
            request[name] = value;
            request
        };
        let long = [LABEL, &[1; 8193]].concat();
        for bad in [
            with("file", json!("approval-key")),
            with("public_key", json!("AAAA")),
            with("public_key", json!("not base64!")),
            with("reason", json!("  ")),
            with("reason", json!("two\nlines")),
            with("reason", json!("turned \u{202e}around")),
            with("reason", json!("x".repeat(201))),
            with("messages", json!([])),
            with("messages", json!(vec![message("one"); 9])),
            with("messages", json!([Bytes(b"not an entry".to_vec())])),
            with("messages", json!([Bytes(LABEL.to_vec())])),
            with("messages", json!([message("one"), Bytes(long)])),
            with("password", json!(RIGHT)),
            with("command", json!("export")),
        ] {
            let answers = talk(None, &bad, &[]);
            assert_eq!(answers.len(), 1, "{bad}");
            assert_eq!(answers[0]["outcome"], "failed", "{bad}");
            assert_eq!(answers[0]["detail"], "bad_request", "{bad}");
        }
        let biggest = with(
            "messages",
            json!(vec![Bytes([LABEL, &[1; 8192]].concat()); 8]),
        );
        assert!(biggest.to_string().len() < MAX_LINE);
        assert_eq!(talk(None, &biggest, &[RIGHT])[1]["outcome"], "ok");

        let mut output = Vec::new();
        let endless = vec![b' '; MAX_LINE + 1];
        assert!(
            Helper::new(None, CHEAP)
                .serve(endless.as_slice(), &mut output)
                .is_err()
        );
        let answer: Value = serde_json::from_slice(&output).unwrap();
        assert_eq!(answer["detail"], "bad_request");
    }

    #[test]
    fn windows_hello_over_the_same_words() {
        let desk = Desk::new();
        let hello = hello::tests::StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let made = desk.create(Some(&keys), &[]);
        assert_eq!(made["way"], "windows_hello", "{made}");
        let key = &made["public_key"];
        assert!(signed(&desk.sign(Some(&keys), key, &[]), key));
        assert_eq!(hello.window.get(), Some(7));
        assert_eq!(
            desk.status(Some(&keys))["ways"],
            json!(["windows_hello", "password"])
        );

        for (says, outcome) in [
            (Failure::Cancelled, "cancelled"),
            (Failure::Locked { wait_seconds: None }, "locked"),
        ] {
            *hello.says.borrow_mut() = Some(says);
            assert_eq!(
                desk.sign(Some(&keys), key, &[]),
                json!({"id": 2, "outcome": outcome})
            );
        }
        *hello.says.borrow_mut() = None;

        // Hello is off for now: the key may come back, so it is not called gone.
        hello.off.set(true);
        let status = desk.status(Some(&keys));
        assert_eq!(status["ways"], json!(["password"]));
        assert_eq!(status["key"]["way"], "windows_hello");
        assert_eq!(status["key"]["ready"], false);
        assert_eq!(status["key"]["problem"], Value::Null);
        assert_eq!(desk.sign(Some(&keys), key, &[])["outcome"], "unavailable");
        hello.off.set(false);

        hello.reset();
        assert_eq!(desk.status(Some(&keys))["key"]["problem"], "gone");
        assert_eq!(desk.sign(Some(&keys), key, &[])["detail"], "gone");
    }

    #[test]
    fn a_mac_over_the_same_words() {
        let desk = Desk::new();
        let chip = enclave::tests::StandIn::default();
        let keys = EnclaveKeys::new(chip.clone());
        let made = desk.create(Some(&keys), &[]);
        assert_eq!(made["way"], "touch_id");
        let key = &made["public_key"];
        assert_eq!(chip.prompts.get(), 0, "making it asks nobody");
        assert!(signed(&desk.sign(Some(&keys), key, &[]), key));
        assert_eq!(chip.prompts.get(), 1);
        chip.refuses.set(true);
        assert_eq!(desk.sign(Some(&keys), key, &[])["outcome"], "cancelled");
        // The same file on a computer with another system.
        assert_eq!(desk.sign(None, key, &[])["outcome"], "unavailable");
    }

    /// Runs a whole conversation in one process of the helper.
    fn session(helper: &Helper<'_>, lines: &[String]) -> Vec<Value> {
        let mut output = Vec::new();
        helper
            .serve((lines.join("\n") + "\n").as_bytes(), &mut output)
            .unwrap();
        String::from_utf8(output)
            .unwrap()
            .lines()
            .map(|line| serde_json::from_str(line).unwrap())
            .collect()
    }

    /// Makes a key and gives the first answers of the requests that `then` makes for it.
    fn after_making(
        desk: &Desk,
        helper: &Helper<'_>,
        sign_once: bool,
        then: impl Fn(&Value) -> Vec<Value>,
    ) -> Vec<Value> {
        let create = json!({
            "id": 1, "command": "create", "file": desk.file(), "way": "password",
            "sign_once": sign_once,
        });
        // The public key is not known before, so the lines after it are made while it reads.
        struct Input<'a, F>(VecDeque<u8>, &'a RefCell<Vec<u8>>, Option<F>);
        impl<F: FnOnce(&Value) -> Vec<Value>> Read for Input<'_, F> {
            fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
                if self.0.is_empty()
                    && let Some(then) = self.2.take()
                {
                    let said = self.1.borrow();
                    let last = said.split(|&b| b == b'\n').rev().nth(1).unwrap();
                    let made: Value = serde_json::from_slice(last).unwrap();
                    for line in then(&made["public_key"]) {
                        self.0.extend(line.to_string().bytes().chain(*b"\n"));
                    }
                }
                self.0.read(out)
            }
        }
        struct Output<'a>(&'a RefCell<Vec<u8>>);
        impl Write for Output<'_> {
            fn write(&mut self, bytes: &[u8]) -> io::Result<usize> {
                self.0.borrow_mut().write(bytes)
            }
            fn flush(&mut self) -> io::Result<()> {
                Ok(())
            }
        }
        let said = RefCell::new(Vec::new());
        let first = format!("{create}\n{RIGHT}\n");
        helper
            .serve(
                Input(first.bytes().collect(), &said, Some(then)),
                Output(&said),
            )
            .unwrap();
        let said = said.into_inner();
        let answers = said.split(|&b| b == b'\n').filter(|line| !line.is_empty());
        answers
            .skip(1)
            .map(|line| serde_json::from_slice(line).unwrap())
            .collect()
    }

    #[test]
    fn a_new_key_signs_once_without_a_second_question() {
        let helper = || {
            let mut helper = Helper::new(None, CHEAP);
            helper.now = || NOW.get();
            helper
        };
        let asks = |answer: &Value| answer["need"] == "password";

        let desk = Desk::new();
        let answers = after_making(&desk, &helper(), true, |key| {
            vec![desk.sign_request(key), desk.sign_request(key)]
        });
        assert_eq!(answers[0]["sign_once"], true);
        assert!(signed(&answers[1], &answers[0]["public_key"]));
        assert!(asks(&answers[2]), "the second signature");
        // Another start of the program for the same key.
        let request = desk.sign_request(&answers[0]["public_key"]).to_string();
        assert!(asks(&session(&helper(), &[request])[0]));

        let desk = Desk::new();
        let answers = after_making(&desk, &helper(), false, |key| vec![desk.sign_request(key)]);
        assert_eq!(answers[0]["sign_once"], false);
        assert!(asks(&answers[1]), "only when the app wants it");

        // Any other request ends it.
        let desk = Desk::new();
        let answers = after_making(&desk, &helper(), true, |key| {
            vec![
                json!({"id": 5, "command": "status"}),
                desk.sign_request(key),
            ]
        });
        assert!(asks(&answers[2]));

        // By the clock on the wall.
        let desk = Desk::new();
        let answers = after_making(&desk, &helper(), true, |key| {
            NOW.set(NOW.get() + 120);
            vec![desk.sign_request(key)]
        });
        assert!(asks(&answers[1]));
        let desk = Desk::new();
        let answers = after_making(&desk, &helper(), true, |key| {
            NOW.set(NOW.get() - 1);
            vec![desk.sign_request(key)]
        });
        assert!(asks(&answers[1]), "the clock was put back");
    }

    #[test]
    fn a_new_key_is_wiped_when_its_time_is_over() {
        let desk = Desk::new();
        let mut helper = Helper::new(None, CHEAP);
        helper.fresh_for = Duration::from_millis(20);
        let there = |helper: &Helper<'_>| helper.fresh.lock().unwrap().is_some();
        helper.keep(&desk.file(), sealed::new_key());
        assert!(there(&helper));
        while there(&helper) {
            std::thread::yield_now();
        }
    }

    #[test]
    fn windows_hello_makes_and_signs_with_the_two_prompts_of_making() {
        let desk = Desk::new();
        let hello = hello::tests::StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let helper = Helper::new(Some(&keys), CHEAP);
        let (_, key) = helper
            .create(&desk.file(), Kind::System, None, &mut || unreachable!())
            .unwrap();
        assert!(key.is_some());
        // The chip of a Mac keeps its key, so it asks as always.
        let desk = Desk::new();
        let keys = EnclaveKeys::new(enclave::tests::StandIn::default());
        let helper = Helper::new(Some(&keys), CHEAP);
        let (_, key) = helper
            .create(&desk.file(), Kind::System, None, &mut || unreachable!())
            .unwrap();
        assert!(key.is_none());
    }

    #[test]
    fn a_computer_without_a_way_of_its_own_says_so() {
        let desk = Desk::new();
        assert_eq!(desk.create(None, &[])["outcome"], "unavailable");
    }

    /// What was typed is in one buffer that is wiped, and not in the reader any more.
    #[test]
    fn the_reader_keeps_no_password() {
        let input = format!("{{}}\n{RIGHT}\nnext\n");
        let mut lines = Lines::new(input.as_bytes());
        lines.next(MAX_LINE).unwrap();
        assert!(lines.holds(RIGHT.as_bytes()), "it came with the first line");
        let password = lines.next(password::MAX_BYTES).unwrap().unwrap();
        assert_eq!(password.as_slice(), RIGHT.as_bytes());
        assert!(!lines.holds(b"right"));
        assert_eq!(lines.next(10).unwrap().unwrap().as_slice(), b"next");
        assert!(lines.next(10).unwrap().is_none());

        // Also when it comes in pieces, and when it is too long.
        struct Pieces(Rc<RefCell<VecDeque<Vec<u8>>>>);
        impl Read for Pieces {
            fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
                let piece = self.0.borrow_mut().pop_front().unwrap_or_default();
                out[..piece.len()].copy_from_slice(&piece);
                Ok(piece.len())
            }
        }
        let pieces = [
            b"a right pass".to_vec(),
            b"word\r\n".to_vec(),
            b"more than ten\n".to_vec(),
        ];
        let mut lines = Lines::new(Pieces(Rc::new(RefCell::new(pieces.into()))));
        let password = lines.next(20).unwrap().unwrap();
        assert_eq!(password.as_slice(), RIGHT.as_bytes());
        assert!(!lines.holds(b"right"));
        assert!(lines.next(10).is_err());
        assert!(!lines.holds(b"more"));
    }
}
