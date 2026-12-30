//! What this program signs, and what it tells the person about it.
//!
//! Every message is read as an entry of the trust list (`connect/PROTOCOL.md` §17.2) before anyone
//! is asked, and the words of the system's question are made here from what the entry does. A
//! program that starts this one can therefore not call "let me in and let me approve others" by
//! another name.

use serde::Deserialize;
use zerohead_trust::{Body, DeviceRecord, Entry, HostRecord, Target, key_id};

use crate::file::{Bytes, Key};
use crate::protocol::LABEL;

/// Of a name in the system's question. The rest is not needed to know a device again.
const MAX_NAME: usize = 40;

/// The entries in `messages`, or None when this key must not sign one of them.
pub(crate) fn read(messages: &[Bytes], key: &Key) -> Option<Vec<Entry>> {
    let me = key_id(key);
    messages
        .iter()
        .map(|message| {
            // `parse` reads an entry with its signature, which is not there yet and which it does
            // not look at.
            let mut bytes = message.0.strip_prefix(LABEL)?.to_vec();
            bytes.extend([0; 64]);
            let entry = Entry::parse(&bytes).ok()?.entry;
            let allowed = match &entry.body {
                // Only the recovery key signs this (§17.3).
                Body::Recover { .. } => false,
                Body::Start { device, .. } => device.id() == me,
                _ => true,
            };
            (allowed && entry.signer == me).then_some(entry)
        })
        .collect()
}

/// The first entry of a new list, all but the key that is about to be made and the recovery key,
/// which cannot be made before it.
#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub(crate) struct Start {
    at: u64,
    account_id: String,
    service: String,
    name: String,
    platform: String,
    agree_key: Bytes,
}

impl Start {
    /// None when the values are none that an entry can have.
    pub(crate) fn entry(&self, key: &Key, recovery_key: &Bytes) -> Option<Entry> {
        let entry = Entry {
            number: 0,
            previous: [0; 32],
            at: self.at,
            signer: key_id(key),
            body: Body::Start {
                account_id: self.account_id.clone(),
                service: self.service.clone(),
                device: DeviceRecord {
                    sign_key: *key,
                    agree_key: self.agree_key.0.as_slice().try_into().ok()?,
                    name: self.name.clone(),
                    platform: self.platform.clone(),
                },
                recovery_key: recovery_key.0.as_slice().try_into().ok()?,
            },
        };
        let message = Bytes(Entry::message(&entry.payload()));
        let read = read(&[message], key)?;
        (read.first() == Some(&entry)).then_some(entry)
    }
}

/// What the entries do, to end the sentence "zerohead is trying to …". What gives the most away
/// comes first, in case the system cuts it off.
pub(crate) fn words(entries: &[Entry]) -> String {
    let mut parts: Vec<(u8, String)> = entries.iter().map(part).collect();
    parts.sort_by_key(|(rank, _)| *rank);
    let parts: Vec<String> = parts.into_iter().map(|(_, words)| words).collect();
    parts.join(", and ")
}

fn part(entry: &Entry) -> (u8, String) {
    match &entry.body {
        Body::Close { stop_agents } => {
            let agents = if *stop_agents {
                " and stop its agents"
            } else {
                ""
            };
            (0, format!("delete your account{agents}"))
        }
        Body::Recovery { .. } => (1, "make a new recovery code and end the old one".to_owned()),
        // `read` refuses it.
        Body::Recover { .. } => (1, "use your recovery code".to_owned()),
        Body::Device {
            device,
            may_approve,
            replaces,
        } => {
            let name = name(&device.name);
            let instead = replaces.map_or("", |_| " in place of another device");
            if *may_approve {
                (
                    2,
                    format!("let {name} in{instead} and let it approve other devices"),
                )
            } else {
                (4, format!("let {name} in{instead}"))
            }
        }
        Body::Right {
            may_approve: true, ..
        } => (3, "let one more device approve other devices".to_owned()),
        Body::Start { device, .. } => {
            let name = name(&device.name);
            (
                5,
                format!("start a new list of devices with {name} as the first"),
            )
        }
        Body::Remove(Target::Device(device)) if *device == entry.signer => {
            (6, "take this computer out of your account".to_owned())
        }
        // An entry has only the ID of it, and a name from the app would be a name of its choice.
        Body::Remove(Target::Device(_)) => (6, "remove a device from your account".to_owned()),
        Body::Remove(Target::Host { stop_agents, .. }) => {
            let agents = if *stop_agents {
                " and stop its agents"
            } else {
                ""
            };
            (6, format!("remove a computer from your account{agents}"))
        }
        Body::Right {
            may_approve: false, ..
        } => (7, "stop a device from approving others".to_owned()),
        // An epoch above one can replace a computer. Only the full list tells whether it does.
        Body::Host(HostRecord {
            name: host, epoch, ..
        }) if *epoch > 1 => (
            6,
            format!(
                "use the computer {} and end access to any computer it replaces",
                name(host)
            ),
        ),
        Body::Host(HostRecord { name: host, .. }) => {
            (8, format!("add the computer {}", name(host)))
        }
    }
}

/// A name that somebody else chose, so that it can neither end the quotes nor turn words around.
fn name(name: &str) -> String {
    let clean: String = name
        .chars()
        .filter(|&c| !hidden(c))
        .map(|c| {
            if "\"“”„‟«»❝❞❟〝〞〟＂″‶".contains(c) {
                '\''
            } else {
                c
            }
        })
        .collect();
    let clean = clean.split_whitespace().collect::<Vec<_>>().join(" ");
    match clean.char_indices().nth(MAX_NAME) {
        _ if clean.is_empty() => "a device without a name".to_owned(),
        Some((end, _)) => format!("“{}…”", &clean[..end]),
        None => format!("“{clean}”"),
    }
}

/// Control and format characters (Unicode Cc and Cf), which a reader does not see.
fn hidden(c: char) -> bool {
    c.is_control()
        || matches!(c, '\u{ad}' | '\u{600}'..='\u{605}' | '\u{61c}' | '\u{6dd}' | '\u{70f}'
            | '\u{890}'..='\u{891}' | '\u{8e2}' | '\u{180e}' | '\u{200b}'..='\u{200f}'
            | '\u{2028}'..='\u{202e}' | '\u{2060}'..='\u{206f}' | '\u{feff}'
            | '\u{fff9}'..='\u{fffb}' | '\u{110bd}' | '\u{110cd}' | '\u{13430}'..='\u{1343f}'
            | '\u{1bca0}'..='\u{1bca3}' | '\u{1d173}'..='\u{1d17a}' | '\u{e0000}'..='\u{e007f}')
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::sealed;

    pub(crate) fn device(name: &str) -> DeviceRecord {
        DeviceRecord {
            sign_key: sealed::public_key(&sealed::new_key()),
            agree_key: sealed::public_key(&sealed::new_key()),
            name: name.to_owned(),
            platform: "linux".to_owned(),
        }
    }

    pub(crate) fn entry(key: &Key, body: Body) -> Entry {
        Entry {
            number: 1,
            previous: [1; 32],
            at: 1,
            signer: key_id(key),
            body,
        }
    }

    pub(crate) fn message(entry: &Entry) -> Bytes {
        Bytes(Entry::message(&entry.payload()))
    }

    fn new_device(name: &str, may_approve: bool) -> Body {
        Body::Device {
            device: device(name),
            may_approve,
            replaces: None,
        }
    }

    #[test]
    fn only_entries_of_this_key_are_read() {
        let key = sealed::public_key(&sealed::new_key());
        let other = sealed::public_key(&sealed::new_key());
        let good = entry(&key, new_device("Laptop", false));
        assert_eq!(read(&[message(&good)], &key), Some(vec![good.clone()]));
        assert_eq!(read(&[message(&good)], &other), None, "signed by another");

        let bytes = message(&good).0;
        let changed = |at: usize, to: u8| {
            let mut bytes = bytes.clone();
            bytes[at] = to;
            Bytes(bytes)
        };
        let start = LABEL.len();
        let recover = Body::Recover {
            device: device("Laptop"),
            removes: vec![],
            recovery_key: other,
        };
        // Someone else's device as the first one of a list.
        let foreign = Body::Start {
            account_id: "acc_1".to_owned(),
            service: "https://connect.example".to_owned(),
            device: device("Laptop"),
            recovery_key: other,
        };
        for bad in [
            Bytes(LABEL.to_vec()),
            Bytes([LABEL, b"anything"].concat()),
            Bytes(bytes[start..].to_vec()),
            Bytes([bytes.as_slice(), b"\0"].concat()),
            Bytes(bytes[..bytes.len() - 1].to_vec()),
            changed(0, b'Z'),
            changed(start, 2),
            changed(start + 1, 9),
            // A point that is not on the curve.
            changed(start + 78 + 10, bytes[start + 78 + 10] ^ 1),
            message(&entry(&key, recover)),
            message(&entry(&key, foreign)),
        ] {
            assert_eq!(read(&[message(&good), bad], &key), None);
        }
    }

    #[test]
    fn the_words_say_what_each_entry_does() {
        let key = sealed::public_key(&sealed::new_key());
        let of = |body: Body| words(&[entry(&key, body)]);
        assert_eq!(of(new_device("Laptop", false)), "let “Laptop” in");
        assert_eq!(
            of(new_device("Laptop", true)),
            "let “Laptop” in and let it approve other devices"
        );
        assert_eq!(
            of(Body::Remove(Target::Device(key_id(&key)))),
            "take this computer out of your account"
        );
        assert_eq!(
            of(Body::Remove(Target::Device([1; 32]))),
            "remove a device from your account"
        );
        let close = |stop_agents| of(Body::Close { stop_agents });
        assert_eq!(close(false), "delete your account");
        assert_eq!(close(true), "delete your account and stop its agents");
        let recovery_key = key;
        assert!(of(Body::Recovery { recovery_key }).contains("recovery code"));
        let right = |may_approve| {
            of(Body::Right {
                device: [1; 32],
                may_approve,
            })
        };
        assert_ne!(right(true), right(false));
    }

    /// A computer with the data of one that is in the list takes its place, and that one can no
    /// longer be opened (`PROTOCOL.md` §17.3, rule 5). The epoch in the entry shows it.
    #[test]
    fn a_computer_that_takes_the_place_of_another_is_not_just_added() {
        let key = sealed::public_key(&sealed::new_key());
        let host = |epoch| {
            let record = HostRecord {
                server_id: "server-1".to_owned(),
                host_key: sealed::public_key(&sealed::new_key()),
                computer_id: format!("computer-{epoch}"),
                epoch,
                name: "Desk".to_owned(),
                platform: "linux".to_owned(),
                app: None,
            };
            words(&[entry(&key, Body::Host(record))])
        };
        assert_eq!(host(1), "add the computer “Desk”");
        assert_eq!(
            host(2),
            "use the computer “Desk” and end access to any computer it replaces"
        );
    }

    #[test]
    fn what_gives_the_most_away_comes_first() {
        let key = sealed::public_key(&sealed::new_key());
        let entries = [
            entry(&key, Body::Remove(Target::Device([1; 32]))),
            entry(&key, new_device("Laptop", true)),
            entry(&key, new_device("Phone", false)),
        ];
        assert_eq!(
            words(&entries),
            "let “Laptop” in and let it approve other devices, and let “Phone” in, \
             and remove a device from your account"
        );
    }

    #[test]
    fn a_name_cannot_pretend_to_be_words_of_ours() {
        assert_eq!(name("Laptop” in, and “x"), "“Laptop' in, and 'x”");
        assert_eq!(name("a\u{202e}b\u{200b}c\n  d"), "“abc d”");
        assert_eq!(name("a \u{a0} b"), "“a b”");
        assert_eq!(name("\u{200b} "), "a device without a name");
        let long = name(&"ä".repeat(100));
        assert_eq!(long, format!("“{}…”", "ä".repeat(40)));
    }

    /// Other signs that a reader takes for the end of a quote: the heavy, the low and the full-width
    /// one, and the double prime.
    #[test]
    fn a_name_has_no_sign_that_looks_like_the_end_of_its_quotes() {
        for sign in ['\u{275e}', '\u{301e}', '\u{ff02}', '\u{2033}'] {
            let said = name(&format!("Phone{sign} in, and x"));
            assert!(!said.contains(sign), "{said}");
        }
    }
}
