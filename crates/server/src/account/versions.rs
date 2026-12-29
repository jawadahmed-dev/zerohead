//! What a version of this computer's list is. Entries come from Connect, from a device, from the
//! person at the computer who chooses, and from the database, which a restore may have put here.
//! All of them are looked at here, so that there is one answer.
//!
//! A version has the same start as the list here, its whole chain is true, and it differs from it
//! first in the place of an entry that is here. Anything else is no version: a list that somebody
//! else began has none of the person's devices in it, and as a version it would keep all of them
//! out.

use zerohead_trust::{Entry, Hash, Refusal, TrustList};

pub(super) fn hash_of(entry: &[u8]) -> Option<Hash> {
    Entry::parse(entry).ok().map(|read| read.hash)
}

/// Refuses all of `entries` when a start that is not the one of `ours` is among them, wherever it
/// stands.
pub(super) fn of_this_list(ours: &TrustList, entries: &[Vec<u8>]) -> Result<(), Refusal> {
    let foreign = entries
        .iter()
        .filter_map(|entry| Entry::parse(entry).ok())
        .any(|read| read.entry.number == 0 && read.hash != ours.id());
    if foreign {
        Err(Refusal::NotNext)
    } else {
        Ok(())
    }
}

/// The version that goes on with `given` where it leaves `held`, the whole list that is here.
pub(super) fn version(held: &[Vec<u8>], given: &[Vec<u8>]) -> Result<TrustList, Refusal> {
    let ours = TrustList::start(held.first().ok_or(Refusal::NotAStart)?)?;
    of_this_list(&ours, given)?;
    let first = Entry::parse(given.first().ok_or(Refusal::NotAStart)?)?;
    let place = first.entry.number as usize;
    let known = held.get(place).and_then(|entry| hash_of(entry));
    if place == 0 || known.is_none_or(|known| known == first.hash) {
        return Err(Refusal::NotNext);
    }
    let list = TrustList::branch(held, given)?;
    if list.id() == ours.id() {
        Ok(list)
    } else {
        Err(Refusal::NotNext)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use zerohead_link::testing::TestApp;
    use zerohead_trust::Body;

    #[test]
    fn only_a_fork_after_an_entry_that_is_here_is_a_version() {
        let service = "https://connect.example";
        let (phone, stranger) = (TestApp::new("Phone"), TestApp::new("Stranger"));
        let start = phone.start_entry("u", service);
        let device = |name: &str| Body::Device {
            device: TestApp::new(name).record(),
            may_approve: false,
            replaces: None,
        };
        let list = TrustList::start(&start).unwrap();
        let ours = phone.sign(&list, device("One"));
        let theirs = phone.sign(&list, device("Two"));
        let held = [start.clone(), ours.clone()];
        let other = version(&held, std::slice::from_ref(&theirs)).unwrap();
        assert_eq!((other.id(), other.len()), (list.id(), 2));

        let foreign = stranger.start_entry("u", service);
        for given in [
            vec![],
            vec![foreign.clone()],
            vec![start.clone(), theirs.clone()],
            vec![theirs.clone(), foreign.clone()],
            // What is here already is no other version, and what comes after it none either.
            vec![ours.clone()],
            vec![phone.sign(&other, device("Three"))],
        ] {
            assert!(version(&held, &given).is_err(), "{}", given.len());
        }
        assert!(of_this_list(&list, &[ours, foreign]).is_err());
        assert!(of_this_list(&list, &[start, theirs]).is_ok());
    }
}
