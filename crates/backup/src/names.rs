//! The data-directory contract shared by the app, export and explicit removal. Exact names,
//! including case. A prefix alone is never enough to identify a previous installation.
//!
//! A line has the scope, the kind, what an export does with it, and the names. `common-` before a
//! kind marks names that anybody could give a folder or a file of their own ([`common`]).

const TABLE: &str = include_str!("../../../contract/data-names.txt");

const COMMON: &str = "common-";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Folder,
    File,
}

fn names(scope: &str, kind: &str, action: &str) -> Vec<&'static str> {
    TABLE
        .lines()
        .filter_map(|line| {
            let mut fields = line.split_ascii_whitespace();
            let (s, k, a) = (fields.next()?, fields.next()?, fields.next()?);
            let k = k.strip_prefix(COMMON).unwrap_or(k);
            (s == scope && (kind.is_empty() || k == kind) && (action.is_empty() || a == action))
                .then_some(fields)
        })
        .flatten()
        .collect()
}

pub(crate) fn saved(company: bool) -> Vec<&'static str> {
    names(if company { "company" } else { "home" }, "folder", "save")
}

fn digits(s: &str) -> bool {
    !s.is_empty() && s.bytes().all(|c| c.is_ascii_digit())
}

pub fn id(s: &str) -> bool {
    s.len() == 36
        && s.char_indices().all(|(i, c)| match i {
            8 | 13 | 18 | 23 => c == '-',
            _ => c.is_ascii_digit() || ('a'..='f').contains(&c),
        })
}

pub fn previous(name: &str) -> bool {
    let Some(when) = name.strip_prefix("before-restore-") else {
        return false;
    };
    if let Some(recovery) = when.strip_prefix("recovery-") {
        return id(recovery);
    }
    let parts = when.split('-').collect::<Vec<_>>();
    let lengths = parts.iter().take(4).map(|s| s.len()).collect::<Vec<_>>();
    lengths == [4, 2, 2, 6] && parts.len() <= 5 && parts.iter().all(|p| digits(p))
}

fn fixed(scope: &str, name: &str) -> Option<Kind> {
    if names(scope, "folder", "").contains(&name) {
        return Some(Kind::Folder);
    }
    let file = ["-wal", "-shm", "-journal"]
        .iter()
        .find_map(|end| name.strip_suffix(end))
        .unwrap_or(name);
    if names(scope, "database", "").contains(&file) {
        return Some(Kind::File);
    }
    let files = names(scope, "file", "");
    if files.contains(&name) {
        return Some(Kind::File);
    }
    if scope == "home" {
        if name.starts_with(".saving-") || previous(name) {
            return Some(Kind::Folder);
        }
        if name.strip_suffix(".tmp").is_some_and(|base| {
            files.contains(&base)
                || base.starts_with(".connect-remotes.")
                || base.rsplit_once('.').is_some_and(|(file, number)| {
                    files.contains(&file)
                        && number
                            .split_once('-')
                            .is_some_and(|(pid, n)| digits(pid) && digits(n))
                })
        }) {
            return Some(Kind::File);
        }
    }
    None
}

/// server.lock is deliberately separate. Removal keeps it until every other name is done.
pub fn ours(name: &str) -> Option<Kind> {
    fixed("home", name)
}
pub fn ours_of_company(name: &str) -> Option<Kind> {
    fixed("company", name)
}

/// A name in the data folder that is zerohead's, but that anybody could have given. What is inside
/// the folder of a company is in a place that nobody else makes, so nothing there is marked.
pub fn common(name: &str) -> bool {
    TABLE.lines().any(|line| {
        let mut fields = line.split_ascii_whitespace();
        fields.next() == Some("home")
            && fields.next().is_some_and(|kind| kind.starts_with(COMMON))
            && fields.skip(1).any(|marked| marked == name)
    })
}

#[test]
fn only_marked_names_are_common_and_each_name_is_there_once() {
    for name in [
        "patches", "tmp", "logs", "updates", "skills", "voice", "browser", "chats", "app.json",
    ] {
        assert!(common(name) && ours(name).is_some(), "{name}");
    }
    for name in [
        "companies",
        "connector.key",
        "skills-pending",
        "local",
        "home",
        "mine",
    ] {
        assert!(!common(name), "{name}");
    }
    for scope in ["home", "company"] {
        let mut all = names(scope, "", "");
        let before = all.len();
        all.sort_unstable();
        all.dedup();
        assert_eq!(all.len(), before, "{scope}");
    }
}

#[test]
fn catalog_and_removal_agree_on_every_name() {
    for line in TABLE.lines() {
        let mut fields = line.split_ascii_whitespace();
        let scope = fields.next().unwrap();
        let kind = fields.next().unwrap();
        let kind = kind.strip_prefix(COMMON).unwrap_or(kind);
        let action = fields.next().unwrap();
        for name in fields {
            let example = match name {
                "before-restore-" => "before-restore-recovery-0197f0c2-3333-7abc-8def-001122334455",
                ".saving-" => ".saving-x",
                _ => name,
            };
            let expected = match kind {
                "folder" | "prefix" => Some(Kind::Folder),
                "file" | "database" => Some(Kind::File),
                "lock" => None,
                _ => panic!("{kind}"),
            };
            assert_eq!(fixed(scope, example), expected, "{line}");
            if kind == "folder" && action != "companies" {
                let path = if scope == "company" {
                    format!("companies/id/{name}")
                } else {
                    name.to_owned()
                };
                assert_eq!(
                    crate::catalog::allowed(&path, true),
                    action == "save",
                    "{path}"
                );
            }
        }
    }
}
