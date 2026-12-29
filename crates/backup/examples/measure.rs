//! One synthetic installation, no service. `cargo run --release -p zerohead-backup --example measure`.
use std::{
    fs,
    sync::{Arc, atomic::AtomicBool},
    time::Instant,
};
use zerohead_backup::{ExportHold, Progress};
use zerohead_store::Store;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    // Use the checkout's data volume: /tmp can be a small in-memory filesystem.
    let temp = tempfile::tempdir_in(std::env::current_dir()?)?;
    let store = Arc::new(Store::open(temp.path().join("source"))?);
    let company = store.create_company("Sample")?;
    let agent = store
        .company_dir(&company.id)
        .join("agents")
        .join(zerohead_core::AgentId::new().as_str())
        .join("documents/from-the-office/records-and-notes");
    let file = temp.path().join("copy.age");
    let mut data = vec![0; 23334];
    for i in 0..150_000 {
        let dir = agent.join(format!("{:04}", i / 500));
        if i % 500 == 0 {
            fs::create_dir_all(&dir)?;
        }
        data[..4].copy_from_slice(&(i as u32).to_le_bytes());
        fs::write(
            dir.join(format!("saved-document-number-{i:06}.txt")),
            &data[..23333 + usize::from(i < 50000)],
        )?;
    }
    let password = zerohead_backup::password(zerohead_backup::suggest_password()?)?;
    let progress = Progress {
        cancelled: &AtomicBool::new(false),
        report: &|_| {},
    };
    let start = Instant::now();
    let info = zerohead_backup::export(&ExportHold::take(store)?, &file, &password, &progress)?;
    println!(
        "Export incl. verification: {:?}; archive: {} bytes; exclusions: {:?}",
        start.elapsed(),
        file.metadata()?.len(),
        info.excluded
    );
    let start = Instant::now();
    let home = temp.path().join("destination");
    zerohead_backup::prepare(&Store::open(&home)?, &file, &password, &progress)?;
    zerohead_backup::apply_pending(&home)?;
    let restored = Store::open(&home)?;
    assert!(zerohead_backup::checklist(&restored)?.held);
    zerohead_backup::completed_start(&home)?;
    println!("Restore incl. verification and swap: {:?}", start.elapsed());
    drop(restored);
    temp.close()?;
    Ok(())
}
