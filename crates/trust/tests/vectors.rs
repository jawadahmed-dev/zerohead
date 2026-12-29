//! The rules, as cases that Rust, Kotlin and TypeScript all read
//! (`connect/protocol/vectors/trust-list.json`). `ZEROHEAD_UPDATE_VECTORS=1` writes the file.

use p256::ecdsa::SigningKey;
use serde_json::{Value, json};
use zerohead_trust::*;

const ACCOUNT: &str = "acct_vector";
const SERVICE: &str = "https://connect.example";
const CODE: &str = "0123456789ABCDEFGHJKMNPQRSTVWX";
const CODE_2: &str = "ZYXWVTSRQPNMKJHGFEDCBA98765432";

fn key(seed: u8) -> SigningKey {
    SigningKey::from_slice(&[seed; 32]).unwrap()
}

fn public(key: &SigningKey) -> PublicKey {
    key.verifying_key()
        .to_encoded_point(false)
        .as_bytes()
        .try_into()
        .unwrap()
}

/// Device `n` signs with key `n` and agrees with key `n + 100`.
fn device(n: u8) -> DeviceRecord {
    DeviceRecord {
        sign_key: public(&key(n)),
        agree_key: public(&key(n + 100)),
        name: format!("Device {n} é"),
        platform: "android".into(),
    }
}

fn id(n: u8) -> KeyId {
    key_id(&public(&key(n)))
}

fn host(n: u8, server: &str, epoch: u32) -> HostRecord {
    HostRecord {
        server_id: server.into(),
        host_key: public(&key(n + 200)),
        computer_id: format!("comp_{n}"),
        epoch,
        name: format!("PC {n}"),
        platform: "windows".into(),
        app: Some(id(1)),
    }
}

fn recovery(code: &str) -> RecoveryKey {
    RecoveryKey::from_code(code, ACCOUNT, &id(1)).unwrap()
}

fn add_device(n: u8, may_approve: bool, replaces: Option<KeyId>) -> Body {
    Body::Device {
        device: device(n),
        may_approve,
        replaces,
    }
}

fn recover(n: u8, removes: &[u8], code: &str) -> Body {
    Body::Recover {
        device: device(n),
        removes: removes.iter().map(|n| id(*n)).collect(),
        recovery_key: recovery(code).public_key(),
    }
}

fn remove_host(n: u8, stop_agents: bool) -> Body {
    Body::Remove(Target::Host {
        computer_id: format!("comp_{n}"),
        stop_agents,
    })
}

fn right(n: u8, may_approve: bool) -> Body {
    Body::Right {
        device: id(n),
        may_approve,
    }
}

fn start_entry() -> Entry {
    Entry {
        number: 0,
        previous: [0; 32],
        at: 1_798_000_000_000,
        signer: id(1),
        body: Body::Start {
            account_id: ACCOUNT.into(),
            service: SERVICE.into(),
            device: device(1),
            recovery_key: recovery(CODE).public_key(),
        },
    }
}

#[derive(Clone)]
struct Chain {
    list: TrustList,
    entries: Vec<Vec<u8>>,
}

impl Chain {
    fn new() -> Self {
        let entry = sign(&start_entry(), &key(1));
        Self {
            list: TrustList::start(&entry).unwrap(),
            entries: vec![entry],
        }
    }

    fn entry(&self, signer: u8, body: Body) -> Entry {
        self.list
            .next(id(signer), 1_798_000_000_000 + self.list.len() as u64, body)
    }

    fn signed(&self, signer: u8, body: Body) -> Vec<u8> {
        sign(&self.entry(signer, body), &key(signer))
    }

    fn recovered(&self, code: &str, body: Body) -> Vec<u8> {
        let key = recovery(code);
        sign(&self.list.next(key.id(), 5, body), key.signing_key())
    }

    fn push(&mut self, entry: Vec<u8>) {
        self.list.add(&entry).unwrap();
        self.entries.push(entry);
    }

    fn with(mut self, signer: u8, body: Body) -> Self {
        let entry = self.signed(signer, body);
        self.push(entry);
        self
    }
}

fn summary(list: &TrustList) -> Value {
    json!({
        "id": hex::encode(list.id()),
        "head": hex::encode(list.head()),
        "count": list.len(),
        "account_id": list.account_id(),
        "service": list.service(),
        "recovery_key": hex::encode(list.recovery_key()),
        "trusted": list.trusted(),
        "closed": list.closed(),
        "devices": list.devices().iter().map(|device| json!({
            "id": hex::encode(device.record.id()),
            "agree_key": hex::encode(device.record.agree_key),
            "name": device.record.name,
            "platform": device.record.platform,
            "may_approve": device.may_approve,
            "added_at": device.added_at,
            "added_by": device.added_by.map(hex::encode),
        })).collect::<Vec<_>>(),
        "hosts": list.hosts().iter().map(|host| json!({
            "server_id": host.record.server_id,
            "host_key": hex::encode(host.record.host_key),
            "computer_id": host.record.computer_id,
            "epoch": host.record.epoch,
            "name": host.record.name,
            "platform": host.record.platform,
            "app": host.record.app.map(hex::encode),
            "added_at": host.added_at,
        })).collect::<Vec<_>>(),
        "removed_hosts": (1..=9)
            .map(|n| format!("comp_{n}"))
            .filter_map(|id| list.removed_host(&id).map(|stop| json!({"computer_id": id, "stop_agents": stop})))
            .collect::<Vec<_>>(),
    })
}

struct Cases(Vec<Value>);

impl Cases {
    fn case(
        &mut self,
        name: &str,
        held: &[Vec<u8>],
        given: &[Vec<u8>],
        want: Result<(), Refusal>,
    ) -> Option<TrustList> {
        let slices = |entries: &[Vec<u8>]| entries.iter().map(hex::encode).collect::<Vec<_>>();
        let (got, after) = if held.is_empty() {
            match TrustList::verify(given.iter().map(Vec::as_slice)) {
                Ok(list) => (Ok(()), Some(list)),
                Err(refusal) => (Err(refusal), None),
            }
        } else {
            let mut list = TrustList::verify(held.iter().map(Vec::as_slice)).unwrap();
            let got = list.follow(given.iter().map(Vec::as_slice)).map(|_| ());
            (got, Some(list))
        };
        assert_eq!(got, want, "{name}");
        self.0.push(json!({
            "name": name,
            "held": slices(held),
            "given": slices(given),
            "refused": want.err().map(Refusal::code),
            "after": after.as_ref().map(summary),
        }));
        after
    }

    fn ok(&mut self, name: &str, chain: &Chain, given: Vec<u8>) -> TrustList {
        self.case(name, &chain.entries, &[given], Ok(())).unwrap()
    }

    /// A refused entry also leaves the list exactly as it was.
    fn refused(&mut self, name: &str, chain: &Chain, given: Vec<u8>, why: Refusal) {
        let after = self.case(name, &chain.entries, &[given], Err(why)).unwrap();
        assert_eq!(after, chain.list, "{name}");
    }
}

/// Signs bytes that no [`Entry`] can hold.
fn raw(payload: &[u8], signer: u8) -> Vec<u8> {
    use p256::ecdsa::{Signature, signature::Signer};
    let signature: Signature = key(signer).sign(&Entry::message(payload));
    signed(payload, &signature.to_bytes().into())
}

fn cases() -> Vec<Value> {
    let mut all = Cases(Vec::new());
    let start = Chain::new();
    let two = start.clone().with(1, add_device(2, false, None));
    let three = start
        .clone()
        .with(1, add_device(2, true, None))
        .with(2, add_device(3, true, None));

    // How a list begins.
    all.case("a start", &[], &start.entries, Ok(()));
    all.case("no entry at all", &[], &[], Err(Refusal::NotAStart));
    all.case(
        "a list that begins with another entry",
        &[],
        &[two.entries[1].clone()],
        Err(Refusal::NotAStart),
    );
    let mut late = start_entry();
    late.number = 1;
    all.case(
        "a start with a number",
        &[],
        &[sign(&late, &key(1))],
        Err(Refusal::NotAStart),
    );
    let mut follows = start_entry();
    follows.previous = [1; 32];
    all.case(
        "a start that follows something",
        &[],
        &[sign(&follows, &key(1))],
        Err(Refusal::NotAStart),
    );
    let mut other = start_entry();
    other.signer = id(2);
    all.case(
        "a start by another key",
        &[],
        &[sign(&other, &key(2))],
        Err(Refusal::UnknownSigner),
    );
    all.case(
        "a start with a wrong signature",
        &[],
        &[sign(&start_entry(), &key(2))],
        Err(Refusal::BadSignature),
    );
    let mut same = start_entry();
    if let Body::Start { device, .. } = &mut same.body {
        device.agree_key = device.sign_key;
    }
    all.case(
        "a start with one key for two things",
        &[],
        &[sign(&same, &key(1))],
        Err(Refusal::UsedBefore),
    );
    let mut same = start_entry();
    if let Body::Start {
        device,
        recovery_key,
        ..
    } = &mut same.body
    {
        *recovery_key = device.sign_key;
    }
    all.case(
        "a start whose recovery key is the device's",
        &[],
        &[sign(&same, &key(1))],
        Err(Refusal::UsedBefore),
    );

    // Devices.
    all.ok(
        "a device",
        &start,
        start.signed(1, add_device(2, false, None)),
    );
    all.ok(
        "a trusted device",
        &start,
        start.signed(1, add_device(2, true, None)),
    );
    all.ok(
        "a device let in by the second one",
        &three,
        three.signed(3, add_device(4, false, None)),
    );
    all.refused(
        "a fourth trusted device",
        &three,
        three.signed(1, add_device(4, true, None)),
        Refusal::TooManyTrusted,
    );
    all.ok(
        "a swap while three are trusted",
        &three,
        three.signed(1, add_device(4, true, Some(id(3)))),
    );
    all.ok(
        "a device that puts another in its own place",
        &start,
        start.signed(1, add_device(2, true, Some(id(1)))),
    );
    all.refused(
        "a swap that leaves nobody who may approve",
        &start,
        start.signed(1, add_device(2, false, Some(id(1)))),
        Refusal::NoneTrusted,
    );
    all.refused(
        "a swap with a device that is not there",
        &start,
        start.signed(1, add_device(2, true, Some(id(9)))),
        Refusal::UnknownTarget,
    );
    all.refused(
        "a device by one that may not approve",
        &two,
        two.signed(2, add_device(3, false, None)),
        Refusal::NotAllowed,
    );
    all.refused(
        "a device by a stranger",
        &two,
        two.signed(9, add_device(3, false, None)),
        Refusal::UnknownSigner,
    );
    all.refused(
        "a device signed with another key",
        &two,
        sign(&two.entry(1, add_device(3, false, None)), &key(2)),
        Refusal::BadSignature,
    );
    all.refused(
        "a device that is there already",
        &two,
        two.signed(1, add_device(2, false, None)),
        Refusal::UsedBefore,
    );
    let mut copied = device(3);
    copied.agree_key = device(2).agree_key;
    all.refused(
        "a device with the channel key of another",
        &two,
        two.signed(
            1,
            Body::Device {
                device: copied,
                may_approve: false,
                replaces: None,
            },
        ),
        Refusal::UsedBefore,
    );
    let mut at_zero = device(3);
    at_zero.agree_key = point_at_zero();
    all.ok(
        "a device whose key is the point with x = 0",
        &two,
        two.signed(
            1,
            Body::Device {
                device: at_zero,
                may_approve: false,
                replaces: None,
            },
        ),
    );
    let removed = two.clone().with(1, Body::Remove(Target::Device(id(2))));
    all.refused(
        "a removed device comes back",
        &removed,
        removed.signed(1, add_device(2, false, None)),
        Refusal::UsedBefore,
    );
    let was_trusted = three.clone().with(1, Body::Remove(Target::Device(id(3))));
    all.refused(
        "a removed device signs",
        &was_trusted,
        was_trusted.signed(3, add_device(4, false, None)),
        Refusal::UnknownSigner,
    );

    // Rights.
    all.ok("a right given", &two, two.signed(1, right(2, true)));
    all.ok("a right taken", &three, three.signed(1, right(2, false)));
    all.ok(
        "a device gives up its own right",
        &three,
        three.signed(2, right(2, false)),
    );
    all.refused(
        "the last right taken",
        &two,
        two.signed(1, right(1, false)),
        Refusal::NoneTrusted,
    );
    all.refused(
        "a right that is there",
        &three,
        three.signed(1, right(2, true)),
        Refusal::NoChange,
    );
    all.refused(
        "a right for a stranger",
        &two,
        two.signed(1, right(9, true)),
        Refusal::UnknownTarget,
    );
    all.refused(
        "a device gives itself a right",
        &two,
        two.signed(2, right(2, true)),
        Refusal::NotAllowed,
    );
    let full = three.clone().with(1, add_device(4, false, None));
    all.refused(
        "a fourth right",
        &full,
        full.signed(1, right(4, true)),
        Refusal::TooManyTrusted,
    );
    let lowered = three.clone().with(1, right(2, false));
    all.refused(
        "a device whose right was taken signs",
        &lowered,
        lowered.signed(2, add_device(4, false, None)),
        Refusal::NotAllowed,
    );

    // Removing.
    all.ok(
        "a device removed",
        &two,
        two.signed(1, Body::Remove(Target::Device(id(2)))),
    );
    all.ok(
        "a device without the right leaves",
        &two,
        two.signed(2, Body::Remove(Target::Device(id(2)))),
    );
    all.refused(
        "a device without the right removes another",
        &two,
        two.signed(2, Body::Remove(Target::Device(id(1)))),
        Refusal::NotAllowed,
    );
    all.refused(
        "the last trusted device leaves",
        &two,
        two.signed(1, Body::Remove(Target::Device(id(1)))),
        Refusal::NoneTrusted,
    );
    all.refused(
        "a stranger removed",
        &two,
        two.signed(1, Body::Remove(Target::Device(id(9)))),
        Refusal::UnknownTarget,
    );

    // Computers.
    let pc = start.clone().with(1, Body::Host(host(1, "srv_a", 1)));
    all.ok(
        "a computer",
        &start,
        start.signed(1, Body::Host(host(1, "srv_a", 1))),
    );
    all.ok(
        "a computer whose list began again",
        &start,
        start.signed(1, Body::Host(host(1, "srv_a", 7))),
    );
    let mut alone = host(1, "srv_a", 1);
    alone.app = None;
    all.ok(
        "a computer without an app",
        &start,
        start.signed(1, Body::Host(alone)),
    );
    all.refused(
        "a computer with the epoch 0",
        &start,
        start.signed(1, Body::Host(host(1, "srv_a", 0))),
        Refusal::WrongEpoch,
    );
    let mut stranger = host(1, "srv_a", 1);
    stranger.app = Some(id(9));
    all.refused(
        "a computer set up by a stranger",
        &start,
        start.signed(1, Body::Host(stranger)),
        Refusal::UnknownTarget,
    );
    all.refused(
        "a computer by a device that may not approve",
        &two,
        two.signed(2, Body::Host(host(1, "srv_a", 1))),
        Refusal::NotAllowed,
    );
    all.ok(
        "a second computer",
        &pc,
        pc.signed(1, Body::Host(host(2, "srv_b", 1))),
    );
    all.ok(
        "the agents start on another computer",
        &pc,
        pc.signed(1, Body::Host(host(2, "srv_a", 2))),
    );
    for (name, epoch) in [("the same epoch twice", 1), ("an epoch passed over", 3)] {
        all.refused(
            name,
            &pc,
            pc.signed(1, Body::Host(host(2, "srv_a", epoch))),
            Refusal::WrongEpoch,
        );
    }
    let mut last = host(1, "srv_a", u32::MAX);
    let end = start.clone().with(1, Body::Host(last.clone()));
    last = host(2, "srv_a", 0);
    all.refused(
        "no epoch is left",
        &end,
        end.signed(1, Body::Host(last)),
        Refusal::WrongEpoch,
    );
    let mut same_key = host(2, "srv_b", 1);
    same_key.host_key = host(1, "srv_a", 1).host_key;
    all.refused(
        "a computer with the key of another",
        &pc,
        pc.signed(1, Body::Host(same_key)),
        Refusal::UsedBefore,
    );
    let mut same_id = host(2, "srv_b", 1);
    same_id.computer_id = "comp_1".into();
    all.refused(
        "a computer with the ID of another",
        &pc,
        pc.signed(1, Body::Host(same_id)),
        Refusal::UsedBefore,
    );
    all.ok(
        "a computer removed, its agents stop",
        &pc,
        pc.signed(1, remove_host(1, true)),
    );
    all.ok(
        "a computer removed, its agents go on",
        &pc,
        pc.signed(1, remove_host(1, false)),
    );
    all.refused(
        "a computer that is not there",
        &pc,
        pc.signed(1, remove_host(2, true)),
        Refusal::UnknownTarget,
    );
    let gone = pc.clone().with(1, remove_host(1, true));
    all.refused(
        "a removed computer comes back with its old epoch",
        &gone,
        gone.signed(1, Body::Host(host(2, "srv_a", 1))),
        Refusal::WrongEpoch,
    );
    all.ok(
        "a removed computer comes back with new keys",
        &gone,
        gone.signed(1, Body::Host(host(2, "srv_a", 2))),
    );
    let pc_two = pc.clone().with(1, add_device(2, false, None));
    all.refused(
        "a device that may not approve removes a computer",
        &pc_two,
        pc_two.signed(2, remove_host(1, true)),
        Refusal::NotAllowed,
    );

    // One computer whose zerohead was there before its app.
    let named = |app: Option<u8>, name: &str| {
        let mut same = host(1, "srv_a", 1);
        same.app = app.map(id);
        same.name = name.into();
        Body::Host(same)
    };
    let headless = two.clone().with(1, named(None, "PC 1"));
    all.ok(
        "an app joins the zerohead that was there before it",
        &headless,
        headless.signed(1, named(Some(2), "PC 1")),
    );
    all.ok(
        "a computer with another name",
        &pc,
        pc.signed(1, named(Some(1), "Office")),
    );
    all.refused(
        "a computer named again as it is",
        &pc,
        pc.signed(1, named(Some(1), "PC 1")),
        Refusal::NoChange,
    );
    all.refused(
        "an app takes a zerohead from another one",
        &pc_two,
        pc_two.signed(1, named(Some(2), "PC 1")),
        Refusal::NotAllowed,
    );
    all.refused(
        "an app gives its zerohead away",
        &pc,
        pc.signed(1, named(None, "PC 1")),
        Refusal::NotAllowed,
    );
    all.refused(
        "a stranger joins a zerohead",
        &headless,
        headless.signed(1, named(Some(9), "PC 1")),
        Refusal::UnknownTarget,
    );
    all.refused(
        "a device that may not approve joins a zerohead by itself",
        &headless,
        headless.signed(2, named(Some(2), "PC 1")),
        Refusal::NotAllowed,
    );
    let new_app = pc.clone().with(1, add_device(2, true, Some(id(1))));
    all.ok(
        "a new app takes over from the one it replaced",
        &new_app,
        new_app.signed(2, named(Some(2), "PC 1")),
    );

    let own = pc_two.clone().with(1, {
        let mut own = host(3, "srv_c", 1);
        own.app = Some(id(2));
        Body::Host(own)
    });
    all.ok(
        "a device that may not approve removes the computer it set up",
        &own,
        own.signed(2, remove_host(3, true)),
    );

    // The recovery key.
    let new_key = |code: &str| Body::Recovery {
        recovery_key: recovery(code).public_key(),
    };
    let renewed = start.clone().with(1, new_key(CODE_2));
    all.ok(
        "a new recovery key",
        &start,
        start.signed(1, new_key(CODE_2)),
    );
    all.refused(
        "the same recovery key again",
        &start,
        start.signed(1, new_key(CODE)),
        Refusal::UsedBefore,
    );
    all.refused(
        "a recovery key by a device that may not approve",
        &two,
        two.signed(2, new_key(CODE_2)),
        Refusal::NotAllowed,
    );
    all.ok(
        "recovered, the others stay",
        &two,
        two.recovered(CODE, recover(5, &[], CODE_2)),
    );
    all.ok(
        "recovered, all others go",
        &three,
        three.recovered(CODE, recover(5, &[1, 2, 3], CODE_2)),
    );
    all.refused(
        "recovered without room",
        &three,
        three.recovered(CODE, recover(5, &[], CODE_2)),
        Refusal::TooManyTrusted,
    );
    all.refused(
        "recovered with the same code again",
        &two,
        two.recovered(CODE, recover(5, &[], CODE)),
        Refusal::UsedBefore,
    );
    all.refused(
        "recovered with an old code",
        &renewed,
        renewed.recovered(CODE, recover(5, &[], "ZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZ")),
        Refusal::UnknownSigner,
    );
    all.refused(
        "recovered, one device named twice",
        &two,
        two.recovered(CODE, recover(5, &[2, 2], CODE_2)),
        Refusal::UnknownTarget,
    );
    all.refused(
        "recovered by a device",
        &two,
        two.signed(1, recover(5, &[], CODE_2)),
        Refusal::UnknownSigner,
    );
    let claimed = two
        .list
        .next(recovery(CODE).id(), 5, recover(5, &[], CODE_2));
    all.refused(
        "recovered without the key",
        &two,
        sign(&claimed, &key(1)),
        Refusal::BadSignature,
    );
    all.refused(
        "the recovery key lets a device in",
        &two,
        two.recovered(CODE, add_device(3, false, None)),
        Refusal::UnknownSigner,
    );

    // The end of an account.
    let closed = start.clone().with(1, Body::Close { stop_agents: true });
    all.ok(
        "the account deleted, agents stop",
        &start,
        start.signed(1, Body::Close { stop_agents: true }),
    );
    all.ok(
        "the account deleted, agents go on",
        &start,
        start.signed(1, Body::Close { stop_agents: false }),
    );
    all.refused(
        "the account deleted by a device that may not approve",
        &two,
        two.signed(2, Body::Close { stop_agents: true }),
        Refusal::NotAllowed,
    );
    all.refused(
        "a device after the end",
        &closed,
        closed.signed(1, add_device(2, false, None)),
        Refusal::Closed,
    );

    // The chain.
    all.case("nothing new", &two.entries, &two.entries, Ok(()));
    all.case("someone behind", &two.entries, &start.entries, Ok(()));
    all.case(
        "two entries at once, from the start",
        &start.entries,
        &three.entries,
        Ok(()),
    );
    all.case(
        "a second branch",
        &two.entries,
        &three.entries,
        Err(Refusal::Branch),
    );
    all.case(
        "another list",
        &two.entries,
        &[{
            let mut entry = start_entry();
            entry.at += 1;
            sign(&entry, &key(1))
        }],
        Err(Refusal::Branch),
    );
    all.case(
        "a good entry before a refused one stays",
        &start.entries,
        &[
            two.entries[1].clone(),
            two.signed(2, add_device(3, false, None)),
        ],
        Err(Refusal::NotAllowed),
    );
    all.refused(
        "an entry left out",
        &start,
        two.signed(1, add_device(3, false, None)),
        Refusal::NotNext,
    );
    let mut elsewhere = two.entry(1, add_device(3, false, None));
    elsewhere.previous = [7; 32];
    all.refused(
        "an entry that follows another one",
        &two,
        sign(&elsewhere, &key(1)),
        Refusal::NotNext,
    );
    let mut again = start_entry();
    again.number = 1;
    again.previous = start.list.head();
    all.refused(
        "a second start",
        &start,
        sign(&again, &key(1)),
        Refusal::NotNext,
    );

    // Someone who signed for a place that is taken now. It only works where that place is still
    // free, and is a branch everywhere else.
    let late_device = three.signed(3, add_device(4, false, None));
    all.case(
        "a device removed since, given to a list that is behind",
        &three.entries,
        std::slice::from_ref(&late_device),
        Ok(()),
    );
    all.refused(
        "a device removed since, given to a list that knows",
        &was_trusted,
        late_device,
        Refusal::Branch,
    );
    let late_code = start.recovered(CODE, recover(5, &[], "ZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZ"));
    all.case(
        "a code replaced since, given to a list that is behind",
        &start.entries,
        std::slice::from_ref(&late_code),
        Ok(()),
    );
    all.refused(
        "a code replaced since, given to a list that knows",
        &renewed,
        late_code,
        Refusal::Branch,
    );
    all.refused(
        "the end of an account, given to a list that is behind",
        &start,
        two.signed(1, Body::Close { stop_agents: true }),
        Refusal::NotNext,
    );
    let mut last_number = start.entry(1, add_device(2, false, None));
    last_number.number = u32::MAX;
    all.refused(
        "the highest number",
        &start,
        sign(&last_number, &key(1)),
        Refusal::NotNext,
    );
    for (what, host_key) in [
        ("a computer with the key of a device", device(1).agree_key),
        (
            "a computer with the recovery key",
            recovery(CODE).public_key(),
        ),
    ] {
        let mut taken = host(1, "srv_a", 1);
        taken.host_key = host_key;
        all.refused(
            what,
            &start,
            start.signed(1, Body::Host(taken)),
            Refusal::UsedBefore,
        );
    }

    // Numbers that can be no signature.
    let order =
        hex::decode("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551").unwrap();
    let good = start.signed(1, add_device(2, false, None));
    for (what, number) in [
        ("0", vec![0; 32]),
        ("n", order),
        ("2^256 - 1", vec![255; 32]),
    ] {
        for (part, back) in [("r", 64), ("s", 32)] {
            let mut entry = good.clone();
            let at = entry.len() - back;
            entry[at..at + 32].copy_from_slice(&number);
            all.refused(
                &format!("a signature whose {part} is {what}"),
                &start,
                entry,
                Refusal::BadSignature,
            );
        }
    }

    // The same signature can be written in two ways. Both are the same entry.
    let entry = start.signed(1, add_device(2, false, None));
    let flipped = other_form(&entry);
    assert_ne!(entry, flipped);
    let after = all.ok("the other form of a signature", &start, flipped);
    assert_eq!(after.head(), two.list.head());

    // Bytes.
    let payload = start.entry(1, add_device(2, false, None)).payload();
    let changed = |at: usize, value: u8| {
        let mut payload = payload.clone();
        payload[at] = value;
        raw(&payload, 1)
    };
    let end = payload.len();
    // version, kind, number, previous, at, signer: 78 bytes. Then two keys and the name.
    let name = 78 + 130;
    for (what, entry) in [
        ("nothing", vec![]),
        ("only a signature", vec![1; 64]),
        ("version 0", changed(0, 0)),
        ("a kind that does not exist", changed(1, 9)),
        ("a time beyond 2^53", changed(38, 0x20)),
        (
            "a point that is not on the curve",
            changed(142, payload[142] ^ 1),
        ),
        ("a compressed point", changed(78, 2)),
        ("a point whose x is the prime", {
            let prime = "ffffffff00000001000000000000000000000000ffffffffffffffffffffffff";
            let mut payload = payload.clone();
            payload[78..143].copy_from_slice(&point_at_zero());
            payload[79..111].copy_from_slice(&hex::decode(prime).unwrap());
            raw(&payload, 1)
        }),
        ("a name of more than 256 bytes", changed(name, 1)),
        ("a DEL in a name", changed(name + 2, 0x7f)),
        (
            "a surrogate in a name",
            bytes_in_name(&payload, name, &[0xed, 0xa0, 0x80]),
        ),
        (
            "a letter written too long",
            bytes_in_name(&payload, name, &[0xc1, 0x81]),
        ),
        (
            "a letter beyond Unicode",
            bytes_in_name(&payload, name, &[0xf4, 0x90, 0x80, 0x80]),
        ),
        ("a flag that is neither 0 nor 1", changed(end - 2, 2)),
        ("an empty name", changed(name + 1, 0)),
        ("a name that ends too late", changed(name, 0xff)),
        ("a line break in a name", changed(name + 2, b'\n')),
        ("a name that is not UTF-8", changed(name + 2, 0xff)),
        ("a space in a platform", changed(end - 3, b' ')),
        (
            "a byte too many",
            raw(&[payload.as_slice(), &[0]].concat(), 1),
        ),
        ("a byte too few", raw(&payload[..end - 1], 1)),
        ("more than 8192 bytes", raw(&vec![1; 8129], 1)),
    ] {
        all.refused(what, &start, entry, Refusal::Malformed);
    }
    all.refused("version 2", &start, changed(0, 2), Refusal::NewerVersion);
    for (what, name, want) in [
        ("a name of 128 bytes", "n".repeat(128), Ok(())),
        (
            "a name of 129 bytes",
            "n".repeat(129),
            Err(Refusal::Malformed),
        ),
        (
            "a name with a C1 control",
            "a\u{85}b".into(),
            Err(Refusal::Malformed),
        ),
        (
            "a name with the last letters of a plane",
            "PC \u{ffff}\u{fffe}".into(),
            Ok(()),
        ),
        (
            "a name with a mark at its start",
            "\u{feff}PC 🏔".into(),
            Ok(()),
        ),
    ] {
        let mut named = device(2);
        named.name = name;
        let entry = start.signed(
            1,
            Body::Device {
                device: named,
                may_approve: false,
                replaces: None,
            },
        );
        all.case(what, &start.entries, &[entry], want);
    }
    for (what, at, want) in [
        ("the last time there is", (1 << 53) - 1, Ok(())),
        ("one later", 1 << 53, Err(Refusal::Malformed)),
    ] {
        let mut entry = start.entry(1, add_device(2, false, None));
        entry.at = at;
        all.case(what, &start.entries, &[sign(&entry, &key(1))], want);
    }
    // 240 devices that are not there fill an entry to its last byte.
    for (what, letters, want) in [
        ("exactly 8192 bytes", 0, Refusal::UnknownTarget),
        ("one byte more", 1, Refusal::Malformed),
    ] {
        let mut body = recover(5, &[], CODE_2);
        if let Body::Recover {
            device, removes, ..
        } = &mut body
        {
            removes.resize(240, [9; 32]);
            device.name = "n".repeat(128);
            device.platform = "p".repeat(42 + letters);
        }
        let entry = start.recovered(CODE, body);
        assert_eq!(entry.len(), 8192 + letters);
        all.refused(what, &start, entry, want);
    }
    let remove = start
        .entry(1, Body::Remove(Target::Device(id(1))))
        .payload();
    let mut nothing = remove.clone();
    nothing[78] = 3;
    all.refused(
        "something that is neither a device nor a computer",
        &start,
        raw(&nothing, 1),
        Refusal::Malformed,
    );

    all.0
}

/// The point whose x is 0. It is on the curve, and some libraries treat it apart.
fn point_at_zero() -> PublicKey {
    use p256::elliptic_curve::sec1::{FromEncodedPoint, ToEncodedPoint};
    let mut compressed = [0; 33];
    compressed[0] = 2;
    let point = p256::EncodedPoint::from_bytes(compressed).unwrap();
    let key = p256::PublicKey::from_encoded_point(&point).unwrap();
    key.to_encoded_point(false).as_bytes().try_into().unwrap()
}

/// Puts bytes that no string can hold at the start of the name.
fn bytes_in_name(payload: &[u8], name: usize, bytes: &[u8]) -> Vec<u8> {
    let mut payload = payload.to_vec();
    payload[name + 2..name + 2 + bytes.len()].copy_from_slice(bytes);
    raw(&payload, 1)
}

/// `s` as `n - s`.
fn other_form(entry: &[u8]) -> Vec<u8> {
    use p256::ecdsa::Signature;
    let (payload, signature) = entry.split_at(entry.len() - 64);
    let signature = Signature::from_slice(signature).unwrap();
    let (r, s) = signature.split_scalars();
    let other = Signature::from_scalars(r, -*s).unwrap();
    signed(payload, &other.to_bytes().into())
}

fn approvals() -> Vec<Value> {
    let chain = Chain::new();
    let approval = Approval {
        random: [0x22; 32],
        list_id: chain.list.id(),
        head: chain.list.head(),
        approver: id(1),
    };
    let mut with_host = host(3, "srv_c", 1);
    with_host.app = Some(id(3));
    let mut alone = host(4, "srv_d", 1);
    alone.app = None;
    assert_eq!(Offer::parse(&[1, 0, 0]), Err(Refusal::Malformed));
    assert_eq!(Offer::parse(&[2; 2049]), Err(Refusal::Malformed));
    [
        (Some(device(2)), None, [0x11; 32]),
        (Some(device(3)), Some(with_host), [0x33; 32]),
        (None, Some(alone), [0x44; 32]),
    ]
    .into_iter()
    .map(|(device, host, random)| {
        let offer = Offer { device, host };
        let bytes = offer.encode();
        assert_eq!(Offer::parse(&bytes), Ok(offer));
        assert_eq!(
            Offer::parse(&[bytes.as_slice(), &[0]].concat()),
            Err(Refusal::Malformed)
        );
        for (version, why) in [(0, Refusal::Malformed), (2, Refusal::NewerVersion)] {
            let mut other = bytes.clone();
            other[0] = version;
            assert_eq!(Offer::parse(&other), Err(why));
        }
        json!({
            "offer": hex::encode(&bytes),
            "random": hex::encode(random),
            "commitment": hex::encode(commitment(&bytes, &random)),
            "approver_random": hex::encode(approval.random),
            "list_id": hex::encode(approval.list_id),
            "head": hex::encode(approval.head),
            "approver": hex::encode(approval.approver),
            "number": approval_number(&bytes, &random, &approval),
        })
    })
    .collect()
}

fn recoveries() -> Value {
    let keys = [
        (CODE, ACCOUNT, 1),
        (
            "o1234\u{2013}56789\u{a0}abcde-fghjk\r\n mnpqr-stvwx",
            ACCOUNT,
            1,
        ),
        (CODE, "acct_other", 1),
        (CODE, ACCOUNT, 2),
        (CODE_2, ACCOUNT, 1),
    ]
    .map(|(typed, account_id, first)| {
        let made = RecoveryKey::from_code(typed, account_id, &id(first)).unwrap();
        json!({
            "typed": typed,
            "account_id": account_id,
            "first_device": hex::encode(id(first)),
            "public_key": hex::encode(made.public_key()),
        })
    });
    assert_eq!(keys[0]["public_key"], keys[1]["public_key"]);
    let refused = [
        "",
        "0123456789ABCDEFGHJKMNPQRSTVW",
        "0123456789ABCDEFGHJKMNPQRSTVWXY",
        "U123456789ABCDEFGHJKMNPQRSTVWX",
        "é123456789ABCDEFGHJKMNPQRSTVWX",
    ];
    for typed in refused {
        let made = RecoveryKey::from_code(typed, ACCOUNT, &id(1));
        assert!(made.is_none(), "{typed}");
    }
    json!({"keys": keys, "refused": refused})
}

#[test]
fn the_vectors_are_what_this_crate_says() {
    let made = json!({
        "about": "PROTOCOL.md §17. Written by crates/trust/tests/vectors.rs, read by Rust, Kotlin and TypeScript. `held` is a list that is known already, `given` what comes next. With no `held`, `given` is a whole chain.",
        "cases": cases(),
        "approvals": approvals(),
        "recovery": recoveries(),
    });
    let text = format!("{}\n", serde_json::to_string_pretty(&made).unwrap());
    let path = concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/../../connect/protocol/vectors/trust-list.json"
    );
    if std::env::var_os("ZEROHEAD_UPDATE_VECTORS").is_some() {
        std::fs::write(path, &text).unwrap();
    }
    let saved: Value = serde_json::from_str(&std::fs::read_to_string(path).unwrap()).unwrap();
    assert!(
        saved == made,
        "{path} is not what this crate says. If the change is meant, run with ZEROHEAD_UPDATE_VECTORS=1, then change the Kotlin and TypeScript rules"
    );
}

#[test]
fn a_new_code_is_30_letters_and_makes_a_key() {
    let code = new_recovery_code();
    assert_eq!(code.len(), 35);
    assert!(
        code.split('-').all(|part| part.len() == 5) && code.split('-').count() == 6,
        "six groups of five"
    );
    assert!(RecoveryKey::from_code(&code, ACCOUNT, &id(1)).is_some());
    assert_ne!(*code, *new_recovery_code());
}

/// The service knows the public half of the code and can begin a list of its own with it. That list
/// is sound, and only the code can tell that it is not the person's.
#[test]
fn a_code_fits_only_the_list_it_was_made_for() {
    let fits = |list: &TrustList| {
        let typed = RecoveryKey::from_code(CODE, list.account_id(), list.first_device());
        typed.unwrap().public_key() == *list.recovery_key()
    };
    let own = Chain::new()
        .with(1, add_device(2, true, None))
        .with(2, Body::Remove(Target::Device(id(1))));
    assert!(fits(&own.list), "also when the first device has left");
    let mut copied = start_entry();
    copied.signer = id(9);
    let Body::Start { device: first, .. } = &mut copied.body else {
        unreachable!()
    };
    *first = device(9);
    let copied = TrustList::start(&sign(&copied, &key(9))).unwrap();
    assert_eq!(copied.recovery_key(), own.list.recovery_key());
    assert!(!fits(&copied));
}

#[test]
fn of_two_branches_only_what_both_have_counts() {
    let common = Chain::new()
        .with(1, add_device(2, true, None))
        .with(1, add_device(3, false, None));
    let here = common.clone().with(1, add_device(4, false, None));
    let removal = common.signed(2, Body::Remove(Target::Device(id(3))));
    let mut list = here.list.clone();
    assert_eq!(list.follow([removal.as_slice()]), Err(Refusal::Branch));
    let other = TrustList::branch(&here.entries, std::slice::from_ref(&removal)).unwrap();
    let both: Vec<_> = here
        .list
        .devices()
        .iter()
        .filter(|device| other.has_same(device))
        .map(|device| device.record.id())
        .collect();
    assert_eq!(both, [id(1), id(2)], "neither the removed nor the new one");
    // Someone who has no part in the list makes no branch.
    let stranger = common.signed(9, Body::Remove(Target::Device(id(1))));
    assert_eq!(
        TrustList::branch(&here.entries, &[stranger]),
        Err(Refusal::UnknownSigner)
    );
    assert_eq!(
        TrustList::branch(&here.entries, &[]),
        Err(Refusal::NotAStart)
    );
}

#[test]
fn a_list_finds_what_it_is_asked_for() {
    let chain = Chain::new()
        .with(1, add_device(2, false, None))
        .with(1, Body::Host(host(1, "srv_a", 4)));
    let list = &chain.list;
    assert_eq!(
        list.device_by_agree_key(&device(2).agree_key)
            .map(|device| device.record.id()),
        Some(id(2))
    );
    assert!(list.device_by_agree_key(&device(2).sign_key).is_none());
    assert_eq!(list.host("comp_1"), list.host_of_server("srv_a"));
    assert!(list.host("comp_1").is_some());
    assert!(list.host("comp_2").is_none() && list.host_of_server("srv_b").is_none());
    assert_eq!(list.next_epoch("srv_a"), Some(5));
    assert_eq!(list.next_epoch("srv_b"), Some(1));
    assert!(list.knows(&list.id()) && list.knows(&list.head()) && !list.knows(&[0; 32]));
    assert!(!list.is_empty());
    let mut behind = Chain::new().list;
    assert_eq!(
        behind.follow(chain.entries.iter().map(Vec::as_slice)),
        Ok(2)
    );
    assert_eq!(&behind, list);
}
