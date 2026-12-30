//! Answers the app's requests one after the other.

use std::io::{self, Read, Write};
use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};

use p256::ecdsa::SigningKey;
use zerohead_trust::Entry;
use zeroize::Zeroizing;

use crate::entries::{self, Start};
use crate::file::{self, Bytes, Key, KeyFile, Protection, Tries};
use crate::password::{self, Cost};
use crate::protocol::{
    self, Answer, Detail, Extra, Failure, KeyStatus, Kind, Lines, MAX_LINE, Request, Signature, Way,
};
use crate::sealed;

/// What the system's own prompt needs to know.
pub(crate) struct Ask<'a> {
    /// Ends the sentence "zerohead is trying to …". Made in this program, never by its caller.
    pub(crate) reason: &'a str,
    /// The app's window on Windows, so that the prompt comes in front of it.
    #[cfg_attr(not(any(windows, test)), allow(dead_code))]
    pub(crate) window: Option<u64>,
}

/// A key that the system itself guards: Touch ID and the Mac's password, or Windows Hello.
pub(crate) trait SystemKeys {
    /// How it would ask now, if it can. Asks nobody.
    fn way(&self) -> Option<Way>;

    /// Whether the system still has its part of this key, as far as it says so without a prompt.
    fn check(&self, protection: &Protection) -> Result<(), Failure>;

    /// Makes the key for the file at `path`. Gives the key itself too, unless the system keeps it.
    fn create(&self, path: &Path, ask: &Ask<'_>) -> Result<(KeyFile, Option<SigningKey>), Failure>;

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
}

/// What the app has to send in a line of its own.
pub(crate) enum Need<'a> {
    Password,
    /// The one of now and the new one, in one line.
    Passwords,
    /// For the first entry of a list, with the key that was just made.
    RecoveryKey(&'a Bytes),
}

/// Where such a line comes from. An empty one, or none, is a no.
type AskApp<'a> = &'a mut dyn FnMut(Need<'_>) -> Result<Zeroizing<Vec<u8>>, Failure>;

/// The app writes spaces over a password that it sent, and they come in front of its next line.
const MAX_RECOVERY_LINE: usize = password::MAX_BYTES + 256;

/// Two passwords as base64url and what stands between them.
const MAX_PASSWORDS_LINE: usize = 2 * password::MAX_BYTES.div_ceil(3) * 4 + 16;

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
            let answer = match serde_json::from_slice::<Request>(&line) {
                Ok(request) => {
                    let id = request.id();
                    let mut ask = |need: Need<'_>| {
                        let (question, limit, wrong) = match need {
                            Need::Password => {
                                let limit = password::MAX_BYTES;
                                (Answer::password(id), limit, Detail::BadPassword)
                            }
                            Need::Passwords => {
                                let limit = MAX_PASSWORDS_LINE;
                                (Answer::passwords(id), limit, Detail::BadPassword)
                            }
                            Need::RecoveryKey(key) => {
                                let question = Answer::recovery_key(id, key);
                                (question, MAX_RECOVERY_LINE, Detail::BadRequest)
                            }
                        };
                        protocol::write(&mut output, &question)
                            .map_err(|_| Failure::Failed(Detail::System))?;
                        match lines.next(limit) {
                            Ok(Some(line)) if !line.is_empty() => Ok(line),
                            Ok(_) => Err(Failure::Cancelled),
                            Err(_) => Err(Failure::Failed(wrong)),
                        }
                    };
                    match self.answer(&request, &mut ask) {
                        Ok(result) => Answer::ok(id, result),
                        Err(failure) => Answer::failure(Some(id), &failure),
                    }
                }
                Err(_) => Answer::failure(None, &Failure::Failed(Detail::BadRequest)),
            };
            protocol::write(&mut output, &answer)?;
        }
    }

    fn answer(&self, request: &Request, ask: AskApp<'_>) -> Result<Extra, Failure> {
        let bad = Failure::Failed(Detail::BadRequest);
        if !request.valid() {
            return Err(bad);
        }
        match request {
            Request::Status { file, .. } => Ok(self.status(file.as_deref())),
            Request::Create {
                file,
                way,
                window,
                start,
                ..
            } => self.create(file, *way, *window, start.as_deref(), ask),
            Request::Sign {
                file,
                public_key,
                messages,
                window,
                ..
            } => {
                let key: Key = public_key
                    .0
                    .as_slice()
                    .try_into()
                    .map_err(|_| bad.clone())?;
                let entries = entries::read(messages, &key).ok_or(bad)?;
                let system = Ask {
                    reason: &entries::words(&entries),
                    window: *window,
                };
                let signatures = self.sign(file, public_key, messages, &system, ask)?;
                let signatures = signatures.iter().map(|one| Bytes(one.to_vec())).collect();
                Ok(Extra::Signed { signatures })
            }
            Request::ChangePassword {
                file, public_key, ..
            } => self.change_password(file, public_key, ask),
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

    /// Makes a key and, when `start` is there, signs the first entry of a new list with it before
    /// anything is written. Nothing of the key stays in memory after the answer. While the app
    /// makes the recovery key the new key is here and nowhere else, and all that a line can still
    /// change is the recovery key of this one entry.
    fn create(
        &self,
        path: &Path,
        kind: Kind,
        window: Option<u64>,
        start: Option<&Start>,
        ask: AskApp<'_>,
    ) -> Result<Extra, Failure> {
        let bad = || Failure::Failed(Detail::BadRequest);
        // Tried with some keys first, so that nobody is asked for what cannot be signed.
        let reason = match start {
            Some(start) => {
                let some = || sealed::public_key(&sealed::new_key());
                let entry = start.entry(&some(), &some().into());
                entries::words(&[entry.ok_or_else(bad)?])
            }
            None => "make the key with which this computer approves devices".to_owned(),
        };
        let ask_system = Ask {
            reason: &reason,
            window,
        };
        // Asked for before the file is locked, because a person can take as long as they like.
        let password = match kind {
            Kind::System => None,
            Kind::Password => {
                free(path)?;
                let password = ask(Need::Password)?;
                if !password::acceptable(&password) {
                    return Err(Failure::Failed(Detail::BadPassword));
                }
                Some(password)
            }
        };
        let _lock = file::lock(path)?;
        free(path)?;
        let (file, key, way) = match password {
            Some(password) => {
                let (file, key) = password::create(&password, self.cost)?;
                (file, Some(key), Way::Password)
            }
            None => {
                let system = self.system.ok_or(Failure::Unavailable)?;
                let way = system.way().ok_or(Failure::Unavailable)?;
                let (file, key) = system.create(path, &ask_system).map_err(at_setup)?;
                (file, key, way)
            }
        };
        let mut finish = || {
            let entry = match start {
                Some(start) => {
                    let line = ask(Need::RecoveryKey(&file.public_key))?;
                    let recovery_key = recovery_key(&line)?;
                    let key = key.as_ref();
                    Some(self.first_entry(start, &recovery_key, &file, key, &ask_system)?)
                }
                None => None,
            };
            file::write(path, &file)?;
            Ok(entry)
        };
        let entry = finish().inspect_err(|_: &Failure| {
            if let Some(system) = self.system {
                system.forget(&file.protection);
            }
        })?;
        Ok(Extra::Created {
            public_key: file.public_key,
            way,
            entry,
        })
    }

    /// The first entry of a list with its signature. Only a key that the system keeps asks here,
    /// because making that one asked nobody.
    fn first_entry(
        &self,
        start: &Start,
        recovery_key: &Bytes,
        file: &KeyFile,
        key: Option<&SigningKey>,
        ask: &Ask<'_>,
    ) -> Result<Bytes, Failure> {
        let bad = || Failure::Failed(Detail::BadRequest);
        let public_key = file.key().ok_or_else(bad)?;
        let entry = start.entry(&public_key, recovery_key).ok_or_else(bad)?;
        let payload = entry.payload();
        let messages = [Bytes(Entry::message(&payload))];
        let signatures = match (key, self.system) {
            (Some(key), _) => sealed::sign(key, &messages),
            (None, Some(system)) => system
                .sign(&file.protection, &public_key, &messages, ask)
                .map_err(at_setup)?,
            (None, None) => return Err(Failure::Unavailable),
        };
        let signature = signatures.first().ok_or_else(bad)?;
        Ok(Bytes(zerohead_trust::signed(&payload, signature)))
    }

    fn sign(
        &self,
        path: &Path,
        expected: &Bytes,
        messages: &[Bytes],
        ask_system: &Ask<'_>,
        ask: AskApp<'_>,
    ) -> Result<Vec<Signature>, Failure> {
        let file = file::read(path)?;
        let public_key = expected_key(&file, expected)?;
        let Protection::Password { tries, .. } = &file.protection else {
            let system = self.system.ok_or(Failure::Unavailable)?;
            return system.sign(&file.protection, &public_key, messages, ask_system);
        };
        self.not_locked(tries)?;
        let password = ask(Need::Password)?;
        self.unlocked(path, expected, &password, |key, _| {
            Ok(sealed::sign(key, messages))
        })
    }

    /// Locks the key with another password. Both come in one line: when the new one came after
    /// the old one had been taken, another program could send its own in that moment.
    fn change_password(
        &self,
        path: &Path,
        expected: &Bytes,
        ask: AskApp<'_>,
    ) -> Result<Extra, Failure> {
        let file = file::read(path)?;
        expected_key(&file, expected)?;
        let Protection::Password { tries, .. } = &file.protection else {
            return Err(Failure::Failed(Detail::BadRequest));
        };
        self.not_locked(tries)?;
        let line = ask(Need::Passwords)?;
        let (old, new) = two_passwords(&line).ok_or(Failure::Failed(Detail::BadPassword))?;
        self.unlocked(path, expected, &old, |key, file| {
            *file = password::lock(key, &new, self.cost)?;
            Ok(Extra::Nothing)
        })
    }

    /// Opens the key with the password that was typed and gives it to `done`, which may change
    /// the file. A wrong password is counted.
    fn unlocked<T>(
        &self,
        path: &Path,
        expected: &Bytes,
        password: &[u8],
        done: impl FnOnce(&SigningKey, &mut KeyFile) -> Result<T, Failure>,
    ) -> Result<T, Failure> {
        // The person typed for a while, so everything is read again, now with nobody beside us.
        let _lock = file::lock(path)?;
        let mut file = file::read(path)?;
        let public_key = expected_key(&file, expected)?;
        let before = *tries_of(&mut file)?;
        self.not_locked(&before)?;
        // Counted before the password is tried: stopping this program in between gains nothing.
        let counted = before.one_more((self.now)());
        *tries_of(&mut file)? = counted;
        file::write(path, &file)?;

        let result = match password::open(&file.protection, &public_key, password) {
            Ok(None) => {
                return Err(Failure::WrongPassword {
                    wait_seconds: counted.seconds_left((self.now)()),
                });
            }
            Ok(Some(key)) => {
                *tries_of(&mut file)? = Tries::default();
                done(&key, &mut file)
            }
            Err(failure) => {
                // Not the person's mistake, so it does not count.
                *tries_of(&mut file)? = before;
                Err(failure)
            }
        };
        file::write(path, &file)?;
        result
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
        file::forget_unfinished(path).map_err(|_| Failure::Failed(Detail::File))?;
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

/// Failure of the system's own key during setup leaves the approval password as an option.
/// Never turn a no or a lock into another question.
fn at_setup(failure: Failure) -> Failure {
    match failure {
        Failure::Failed(_) => Failure::Unavailable,
        other => other,
    }
}

type Password = Zeroizing<Vec<u8>>;

/// The old and the new password, when the new one may be one.
fn two_passwords(line: &[u8]) -> Option<(Password, Password)> {
    let mut words = line
        .split(|&byte| byte == b' ')
        .map(|word| Bytes::from_text(word).map(|word| Zeroizing::new(word.0)));
    let (old, new) = (words.next()??, words.next()??);
    (words.next().is_none() && new.len() <= password::MAX_BYTES && password::acceptable(&new))
        .then_some((old, new))
}

/// Whether it is a point is for the entry to say, which is read before it is signed.
fn recovery_key(line: &[u8]) -> Result<Bytes, Failure> {
    match line.trim_ascii() {
        [] => Err(Failure::Cancelled),
        text => Bytes::from_text(text).ok_or(Failure::Failed(Detail::BadRequest)),
    }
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
    use std::sync::OnceLock;

    use serde_json::{Value, json};
    use zerohead_trust::{Body, TrustList};

    use super::*;
    use crate::enclave::{self, EnclaveKeys};
    use crate::entries::tests::{device, entry, message};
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

    fn key_of(value: &Value) -> Key {
        let key: Bytes = serde_json::from_value(value.clone()).unwrap();
        key.0.try_into().unwrap()
    }

    /// Two entries that this key may sign, always the same for it.
    fn two(key: &Key) -> [Bytes; 2] {
        let right = |may_approve| Body::Right {
            device: [1; 32],
            may_approve,
        };
        [right(true), right(false)].map(|body| message(&entry(key, body)))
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
                "messages": two(&key_of(key)), "window": 7,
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
        let key = key_of(key);
        let signatures: Vec<Bytes> = serde_json::from_value(answer["signatures"].clone()).unwrap();
        let signatures: Vec<Signature> = signatures
            .iter()
            .map(|one| one.0.as_slice().try_into().unwrap())
            .collect();
        answer["outcome"] == "ok" && sealed::verify(&key, &two(&key), &signatures)
    }

    fn start() -> Value {
        let device = device("Desk");
        json!({
            "at": 1, "account_id": "acc_1", "service": "https://connect.example", "name": "Desk",
            "platform": "linux", "agree_key": Bytes(device.agree_key.to_vec()),
        })
    }

    /// The line with a recovery key, the same one each time.
    fn recovery() -> String {
        static KEY: OnceLock<String> = OnceLock::new();
        let line = KEY.get_or_init(|| {
            let text = serde_json::to_string(&Bytes(device("Desk").sign_key.to_vec())).unwrap();
            text.trim_matches('"').to_owned()
        });
        line.clone()
    }

    /// Everything that is said while a key and a first entry are made. `lines` is what the app
    /// sends after its request.
    fn first_talk(desk: &Desk, system: Option<&dyn SystemKeys>, lines: &[&str]) -> Vec<Value> {
        let way = ["password", "system"][usize::from(system.is_some())];
        let request = json!({
            "id": 1, "command": "create", "file": desk.file(), "way": way, "start": start(),
        });
        let mut input = request.to_string();
        for line in lines {
            input.push('\n');
            input.push_str(line);
        }
        input.push('\n');
        let mut output = Vec::new();
        // A line that cannot be read ends the program, after its answer.
        let _ = Helper::new(system, CHEAP).serve(input.as_bytes(), &mut output);
        String::from_utf8(output)
            .unwrap()
            .lines()
            .map(|line| serde_json::from_str(line).unwrap())
            .collect()
    }

    /// Makes a key together with the first entry of a list.
    fn create_first(desk: &Desk, system: Option<&dyn SystemKeys>, passwords: &[&str]) -> Value {
        let recovery = recovery();
        let lines = [passwords, &[recovery.as_str()]].concat();
        let mut answers = first_talk(desk, system, &lines);
        // After a no before the recovery key was asked for, its line is a request of its own here.
        // The app sends it only when it is asked.
        let end = answers.iter().position(|one| one.get("outcome").is_some());
        answers.truncate(end.unwrap() + 1);
        let last = answers.pop().unwrap();
        if last["outcome"] == "ok" {
            let asked = answers.pop().unwrap();
            assert_eq!(asked["need"], "recovery_key");
            assert_eq!(asked["public_key"], last["public_key"]);
            assert_eq!(
                answers.len(),
                passwords.len(),
                "one question for a password"
            );
        }
        last
    }

    fn list_of(made: &Value) -> TrustList {
        assert_eq!(made["outcome"], "ok", "{made}");
        let entry: Bytes = serde_json::from_value(made["entry"].clone()).unwrap();
        let list = TrustList::start(&entry.0).unwrap();
        assert_eq!(
            list.devices()[0].record.sign_key,
            key_of(&made["public_key"])
        );
        list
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
    fn a_new_key_and_the_first_entry_of_a_list_are_one_step() {
        let desk = Desk::new();
        let made = create_first(&desk, None, &[RIGHT]);
        let list = list_of(&made);
        assert_eq!(list.account_id(), "acc_1");
        assert_eq!(list.devices()[0].record.name, "Desk");
        assert_eq!(
            Bytes(list.recovery_key().to_vec()),
            Bytes::from_text(recovery().as_bytes()).unwrap()
        );

        // The next signature asks, also in the same program.
        let desk = Desk::new();
        let made = desk.create(None, &[RIGHT]);
        assert_eq!(made.get("entry"), None);
        let request = desk.sign_request(&made["public_key"]);
        assert_eq!(talk(None, &request, &[""])[0]["need"], "password");

        // What it signs goes on from there.
        let desk = Desk::new();
        let made = create_first(&desk, None, &[RIGHT]);
        let list = list_of(&made);
        let me = list.devices()[0].record.id();
        let next = list.next(
            me,
            2,
            Body::Device {
                device: device("Laptop"),
                may_approve: true,
                replaces: None,
            },
        );
        let mut request = desk.sign_request(&made["public_key"]);
        request["messages"] = json!([message(&next)]);
        let answer = talk(None, &request, &[RIGHT]).pop().unwrap();
        let signature: Bytes = serde_json::from_value(answer["signatures"][0].clone()).unwrap();
        let signature: Signature = signature.0.try_into().unwrap();
        let mut list = list;
        list.add(&zerohead_trust::signed(&next.payload(), &signature))
            .unwrap();
        assert_eq!(list.trusted(), 2);
    }

    /// Whatever is wrong with the line that follows the new key, there is no key afterwards.
    #[test]
    fn without_a_good_recovery_key_there_is_no_key_and_no_file() {
        let none = json!({"id": 1, "outcome": "cancelled"});
        let bad = json!({"id": 1, "outcome": "failed", "detail": "bad_request"});
        let off_the_curve = "BAQE".to_owned() + &"B".repeat(84);
        let long = "A".repeat(MAX_RECOVERY_LINE + 1);
        let cases: [(&[&str], &Value); 7] = [
            (&[], &none),
            (&[""], &none),
            (&["   "], &none),
            (&["AAAA"], &bad),
            (&["not base64!"], &bad),
            (&[&off_the_curve], &bad),
            (&[&long], &bad),
        ];
        let hello = hello::tests::StandIn::default();
        let hello_keys = HelloKeys::new(hello.clone());
        let chip = enclave::tests::StandIn::default();
        let chip_keys = EnclaveKeys::new(chip.clone());
        for (lines, outcome) in cases {
            for system in [
                None,
                Some(&hello_keys as &dyn SystemKeys),
                Some(&chip_keys as &dyn SystemKeys),
            ] {
                let desk = Desk::new();
                let password: &[&str] = if system.is_some() { &[] } else { &[RIGHT] };
                let answers = first_talk(&desk, system, &[password, lines].concat());
                let asked = answers.iter().position(|one| one["need"] == "recovery_key");
                let after = &answers[asked.expect("asked for it") + 1];
                assert_eq!(after, outcome, "{lines:?}");
                assert!(!desk.file().exists(), "{lines:?}");
            }
        }
        assert_eq!(hello.credentials(), 0);
        assert!(chip.asked.borrow().is_empty(), "nobody is asked for it");
    }

    /// The app writes spaces over the password it sent, and they come in front of the next line.
    #[test]
    fn spaces_in_front_of_the_recovery_key_mean_nothing() {
        let desk = Desk::new();
        let line = " ".repeat(password::MAX_BYTES + 1) + &recovery();
        let made = first_talk(&desk, None, &[RIGHT, &line]).pop().unwrap();
        list_of(&made);
        assert!(desk.file().exists());
    }

    #[test]
    fn a_first_entry_that_cannot_be_asks_nobody_and_makes_nothing() {
        let desk = Desk::new();
        for (name, value) in [
            ("account_id", json!("")),
            ("account_id", json!("two words")),
            ("name", json!("x".repeat(129))),
            ("agree_key", json!("AAAA")),
            // It is asked for later, when the key is there.
            ("recovery_key", json!(recovery())),
            ("at", json!(1u64 << 53)),
            ("more", json!(1)),
        ] {
            let mut start = start();
            start[name] = value;
            let request = json!({
                "id": 1, "command": "create", "file": desk.file(), "way": "password",
                "start": start,
            });
            let answers = talk(None, &request, &[]);
            assert_eq!(answers.len(), 1, "{name}");
            assert_eq!(answers[0]["detail"], "bad_request", "{name}");
        }
        assert!(!desk.file().exists());
    }

    /// The answers to a change from `old` to `new`.
    fn change(desk: &Desk, key: &Value, old: &str, new: &str) -> Vec<Value> {
        let request = json!({
            "id": 5, "command": "change_password", "file": desk.file(), "public_key": key,
        });
        let word = |text: &str| {
            let text = serde_json::to_string(&Bytes(text.as_bytes().to_vec())).unwrap();
            text.trim_matches('"').to_owned()
        };
        talk(None, &request, &[&format!("{} {}", word(old), word(new))])
    }

    #[test]
    fn another_password_opens_the_same_key() {
        let desk = Desk::new();
        let made = desk.create(None, &[RIGHT]);
        let key = &made["public_key"];
        let new = "  ein anderes Wört";
        let done = change(&desk, key, RIGHT, new);
        let need = json!({"id": 5, "need": "passwords"});
        assert_eq!(done, [need, json!({"id": 5, "outcome": "ok"})]);
        assert_eq!(desk.sign(None, key, &[RIGHT])["outcome"], "wrong_password");
        assert!(signed(&desk.sign(None, key, &[new]), key));
        assert_eq!(desk.status(None)["key"]["wait_seconds"], 0);
    }

    /// What another password cannot change, because the key stays the same: a copy of the file from
    /// before opens with the old one.
    #[test]
    fn a_copy_from_before_still_signs_with_the_old_password() {
        let desk = Desk::new();
        let made = desk.create(None, &[RIGHT]);
        let key = &made["public_key"];
        let copy = std::fs::read(desk.file()).unwrap();
        let done = change(&desk, key, RIGHT, "another password").pop().unwrap();
        assert_eq!(done["outcome"], "ok");
        std::fs::write(desk.file(), copy).unwrap();
        assert!(signed(&desk.sign(None, key, &[RIGHT]), key));
    }

    /// A program that is stopped between writing and renaming leaves a second file with the same
    /// key in it, maybe locked with a password from before.
    #[test]
    fn forgetting_a_key_also_takes_what_a_stopped_try_left() {
        let desk = Desk::new();
        desk.create(None, &[RIGHT]);
        let left = desk.dir.path().join("approval-key.0badcafe.new");
        std::fs::copy(desk.file(), &left).unwrap();
        let forget = json!({"id": 4, "command": "forget", "file": desk.file()});
        assert_eq!(talk(None, &forget, &[])[0]["outcome"], "ok");
        assert!(!desk.file().exists());
        assert!(!left.exists(), "the key is still in {left:?}");
    }

    #[test]
    fn forget_without_the_final_file_takes_only_exact_temporary_names() {
        let desk = Desk::new();
        let put = |name| {
            let path = desk.dir.path().join(name);
            std::fs::write(&path, b"unfinished").unwrap();
            path
        };
        let left = ["approval-key.00000001.new", "approval-key.abcdefab.new"].map(put);
        let others = [
            "approval-key.extra.01234567.new",
            "other-approval-key.01234567.new",
            "approval-key.0123456.new",
            "approval-key.012345678.new",
            "approval-key.0000000g.new",
            "approval-key.12345678.new.bak",
        ]
        .map(put);
        let folder = desk.dir.path().join("approval-key.aaaaaaaa.new");
        std::fs::create_dir(&folder).unwrap();
        let forget = json!({"id": 4, "command": "forget", "file": desk.file()});
        assert_eq!(talk(None, &forget, &[])[0]["outcome"], "ok");
        assert!(left.iter().all(|path| !path.exists()));
        assert!(others.iter().all(|path| path.exists()));
        assert!(folder.is_dir());
    }

    #[test]
    fn two_that_begin_a_list_at_once_make_one_key() {
        let desk = Desk::new();
        let answers = std::thread::scope(|all| {
            let begin = || create_first(&desk, None, &[RIGHT]);
            let begun: Vec<_> = (0..4).map(|_| all.spawn(begin)).collect();
            begun
                .into_iter()
                .map(|one| one.join().unwrap())
                .collect::<Vec<_>>()
        });
        let (made, not): (Vec<_>, Vec<_>) = answers.iter().partition(|one| one["outcome"] == "ok");
        assert_eq!(made.len(), 1, "{answers:?}");
        assert!(not.iter().all(|one| one["detail"] == "exists"), "{not:?}");
        let key = &desk.status(None)["key"]["public_key"];
        assert_eq!(key_of(key), list_of(made[0]).devices()[0].record.sign_key);
    }

    #[test]
    fn a_password_changes_only_for_who_knows_it() {
        let desk = Desk::new();
        let made = desk.create(None, &[RIGHT]);
        let key = &made["public_key"];
        let before = std::fs::read(desk.file()).unwrap();
        for new in ["short", "with a\ttab in it", &"x".repeat(1025)] {
            let no = change(&desk, key, RIGHT, new).pop().unwrap();
            assert_eq!(no["detail"], "bad_password", "{new:?}");
        }
        assert_eq!(
            std::fs::read(desk.file()).unwrap(),
            before,
            "nothing counted"
        );
        let request = json!({
            "id": 5, "command": "change_password", "file": desk.file(), "public_key": key,
        });
        for line in ["YQ", "YQ YQ YQ", "not base64! YQ"] {
            let no = talk(None, &request, &[line]).pop().unwrap();
            assert_eq!(no["detail"], "bad_password", "{line:?}");
        }
        assert_eq!(
            talk(None, &request, &[""]).pop().unwrap()["outcome"],
            "cancelled"
        );
        // Wrong ones count as they do when it signs.
        for wait in [0, 0, 0, 0, 30] {
            let no = change(&desk, key, "a wrong password", "another password").pop();
            let wrong = json!({"id": 5, "outcome": "wrong_password", "wait_seconds": wait});
            assert_eq!(no.unwrap(), wrong);
        }
        let locked = json!({"id": 5, "outcome": "locked", "wait_seconds": 30});
        assert_eq!(talk(None, &request, &[]), [locked]);
        NOW.set(NOW.get() + 30);
        assert!(signed(&desk.sign(None, key, &[RIGHT]), key));
    }

    #[test]
    fn a_key_of_the_system_has_no_password_to_change() {
        let desk = Desk::new();
        let keys = HelloKeys::new(hello::tests::StandIn::default());
        let made = desk.create(Some(&keys), &[]);
        let request = json!({
            "id": 5, "command": "change_password", "file": desk.file(),
            "public_key": made["public_key"],
        });
        let no = json!({"id": 5, "outcome": "failed", "detail": "bad_request"});
        assert_eq!(talk(Some(&keys), &request, &[]), [no]);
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
        let mine = key_of(&key);
        let foreign = sealed::public_key(&sealed::new_key());
        let recover = Body::Recover {
            device: device("Laptop"),
            removes: vec![],
            recovery_key: foreign,
        };
        for bad in [
            with("file", json!("approval-key")),
            with("public_key", json!("AAAA")),
            with("public_key", json!("not base64!")),
            with("reason", json!("something harmless")),
            with("messages", json!([])),
            with("messages", json!(vec![two(&mine)[0].clone(); 9])),
            with("messages", json!([Bytes(b"not an entry".to_vec())])),
            with("messages", json!([Bytes(LABEL.to_vec())])),
            with("messages", json!([Bytes([LABEL, b"anything"].concat())])),
            with("messages", json!([two(&mine)[0], two(&foreign)[0]])),
            with("messages", json!([message(&entry(&mine, recover))])),
            with("password", json!(RIGHT)),
            with("command", json!("export")),
        ] {
            let answers = talk(None, &bad, &[]);
            assert_eq!(answers.len(), 1, "{bad}");
            assert_eq!(answers[0]["outcome"], "failed", "{bad}");
            assert_eq!(answers[0]["detail"], "bad_request", "{bad}");
        }
        assert!(MAX_LINE > 8 * (8192 + LABEL.len()).div_ceil(3) * 4 + 4096);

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
        assert!(chip.asked.borrow().is_empty(), "making it asks nobody");
        assert!(signed(&desk.sign(Some(&keys), key, &[]), key));
        assert_eq!(
            *chip.asked.borrow(),
            ["let one more device approve other devices, and stop a device from approving others"]
        );
        chip.refuses.set(true);
        assert_eq!(desk.sign(Some(&keys), key, &[])["outcome"], "cancelled");
        // The same file on a computer with another system.
        assert_eq!(desk.sign(None, key, &[])["outcome"], "unavailable");
    }

    #[test]
    fn the_first_entry_asks_at_setup_and_no_leaves_nothing() {
        let hello = hello::tests::StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        let desk = Desk::new();
        list_of(&create_first(&desk, Some(&keys), &[]));
        let words = "start a new list of devices with “Desk” as the first";
        assert_eq!(*hello.asked.borrow(), [words, hello::CHECK_KEY]);
        *hello.says.borrow_mut() = Some(Failure::Cancelled);
        let desk = Desk::new();
        let no = create_first(&desk, Some(&keys), &[]);
        assert_eq!(no, json!({"id": 1, "outcome": "cancelled"}));
        assert!(!desk.file().exists());
        assert_eq!(hello.credentials(), 1, "only the one from before");

        let chip = enclave::tests::StandIn::default();
        let keys = EnclaveKeys::new(chip.clone());
        let desk = Desk::new();
        list_of(&create_first(&desk, Some(&keys), &[]));
        assert_eq!(*chip.asked.borrow(), [words]);
        chip.refuses.set(true);
        let desk = Desk::new();
        assert_eq!(
            create_first(&desk, Some(&keys), &[])["outcome"],
            "cancelled"
        );
        assert!(!desk.file().exists());
    }

    #[test]
    fn a_no_or_lock_at_the_second_question_leaves_nothing_and_can_be_retried() {
        for (failure, outcome) in [
            (Failure::Cancelled, "cancelled"),
            (Failure::Locked { wait_seconds: None }, "locked"),
        ] {
            let desk = Desk::new();
            let hello = hello::tests::StandIn::default();
            let keys = HelloKeys::new(hello.clone());
            *hello.on_open.borrow_mut() = Some(failure);
            assert_eq!(
                first_talk(&desk, Some(&keys), &[]),
                [json!({"id": 1, "outcome": outcome})]
            );
            assert_eq!(hello.asked.borrow().len(), 2);
            assert_eq!(hello.credentials(), 0);
            assert!(!desk.file().exists());
            list_of(&create_first(&desk, Some(&keys), &[]));
            assert_eq!(hello.credentials(), 1);
        }
    }

    #[test]
    fn a_device_that_joins_also_has_to_open_its_key() {
        let desk = Desk::new();
        let hello = hello::tests::StandIn::default();
        let keys = HelloKeys::new(hello.clone());
        hello
            .cannot_open
            .borrow_mut()
            .extend([file::Padding::Oaep, file::Padding::Pkcs1]);
        assert_eq!(desk.create(Some(&keys), &[])["outcome"], "unavailable");
        assert!(!desk.file().exists());
        assert_eq!(hello.credentials(), 0);
        hello.cannot_open.borrow_mut().clear();
        hello.asked.borrow_mut().clear();
        let made = desk.create(Some(&keys), &[]);
        assert_eq!(made["outcome"], "ok");
        assert!(made.get("entry").is_none());
        assert_eq!(
            *hello.asked.borrow(),
            [
                "make the key with which this computer approves devices",
                hello::CHECK_KEY
            ]
        );
    }

    /// As with Windows Hello: whatever else than a no goes wrong while a key is made, the app can
    /// still offer an approval password. It does that for `unavailable` alone.
    #[test]
    fn a_chip_that_cannot_sign_leaves_the_approval_password() {
        let chip = enclave::tests::StandIn::default();
        chip.broken.set(true);
        let desk = Desk::new();
        let made = create_first(&desk, Some(&EnclaveKeys::new(chip)), &[]);
        assert!(!desk.file().exists());
        assert_eq!(made["outcome"], "unavailable", "{made}");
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
