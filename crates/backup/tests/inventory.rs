//! Every column needs a decision even if it looks like ordinary history today.
use rusqlite::Connection;
use zerohead_store::Store;

#[test]
fn every_database_column_has_a_restore_rule() {
    let dir = tempfile::tempdir().unwrap();
    let store = Store::open(dir.path()).unwrap();
    let company = store.create_company("Inventory").unwrap();
    let mut actual = String::new();
    for (kind, path) in [
        ("instance", dir.path().join("instance.sqlite")),
        (
            "company",
            store.company_dir(&company.id).join("company.sqlite"),
        ),
    ] {
        let db = Connection::open(path).unwrap();
        let mut stmt=db.prepare("SELECT t.name,group_concat(c.name,' ' ORDER BY c.cid) FROM sqlite_schema t JOIN pragma_table_xinfo(t.name) c WHERE t.type='table' AND t.name NOT LIKE 'sqlite_%' GROUP BY t.name ORDER BY t.name").unwrap();
        let mut rows = stmt.query([]).unwrap();
        while let Some(row) = rows.next().unwrap() {
            let table: String = row.get(0).unwrap();
            let columns: String = row.get(1).unwrap();
            actual.push_str(&format!("{kind}.{table}: {columns}\n"));
        }
    }
    let path =
        std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../contract/backup-columns.md");
    if std::env::var_os("ZEROHEAD_UPDATE_FIXTURES").is_some() {
        std::fs::write(path, format!("```text\n{actual}```\n")).unwrap();
    } else {
        let rules = std::fs::read_to_string(path).unwrap();
        let listed = rules
            .lines()
            .filter(|s| s.starts_with("instance.") || s.starts_with("company."))
            .collect::<Vec<_>>()
            .join("\n");
        assert_eq!(
            listed,
            actual.trim_end(),
            "Record what happens to each changed column in contract/backup-columns.md"
        );
    }
}
