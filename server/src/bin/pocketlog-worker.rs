#![forbid(unsafe_code)]
use std::time::{Duration, Instant};

fn main() -> Result<(), &'static str> {
    let path =
        std::env::var("POCKETLOG_DATABASE").unwrap_or_else(|_| "/data/pocketlog.sqlite".into());
    let mut db = rusqlite::Connection::open(path).map_err(|_| "cannot open journal")?;
    db.busy_timeout(Duration::from_secs(2))
        .map_err(|_| "cannot configure journal")?;
    db.execute_batch("PRAGMA secure_delete=ON;")
        .map_err(|_| "cannot configure journal")?;
    let config_directory = std::env::var("POCKETLOG_AI_CONFIG_DIR").ok();
    loop {
        let provider = match &config_directory {
            Some(directory) => {
                pocketlog_server::Provider::from_config_directory(std::path::Path::new(directory))
            }
            None => pocketlog_server::Provider::from_env(),
        };
        // Invalid or temporarily unavailable configuration fails closed: never send or consume jobs.
        let provider = match provider {
            Ok(provider) => provider,
            Err(_) => {
                eprintln!("AI settings unavailable");
                maintenance(&mut db);
                continue;
            }
        };
        if pocketlog_server::process_with_provider(&mut db, provider.as_ref()).is_err() {
            eprintln!("context processing failed");
        }
        if pocketlog_server::process_topics(&mut db, provider.as_ref()).is_err() {
            eprintln!("topic labeling failed");
        }
        if pocketlog_server::process_briefs(&mut db, provider.as_ref()).is_err() {
            eprintln!("brief processing failed");
        }
        maintenance(&mut db);
    }
}

/// Use the existing minute between analysis runs. Space out two small batches
/// when there is a backlog, without adding conversion time to the usual sleep.
fn maintenance(db: &mut rusqlite::Connection) {
    let start = Instant::now();
    let half = Duration::from_secs(30);
    let minute = Duration::from_secs(60);
    match pocketlog_server::compact_images(db) {
        Err(_) => eprintln!("image compaction failed"),
        Ok(0) => {}
        Ok(_) if start.elapsed() < half => {
            std::thread::sleep(half.saturating_sub(start.elapsed()));
            if pocketlog_server::compact_images(db).is_err() {
                eprintln!("image compaction failed");
            }
        }
        Ok(_) => {}
    }
    std::thread::sleep(minute.saturating_sub(start.elapsed()));
}
