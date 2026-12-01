//! Separate opt-in, 24-hour screenshot archive. Analysis-only observations remain unreadable.
use super::*;
use crate::screenshots::{self, Format};
use base64::Engine;
use rusqlite::{OptionalExtension, TransactionBehavior};
pub(super) fn migrate(db: &Connection) -> rusqlite::Result<()> {
    db.execute_batch("CREATE TABLE IF NOT EXISTS image_replay(id TEXT PRIMARY KEY,at_ms INTEGER NOT NULL,app TEXT NOT NULL,jpeg TEXT NOT NULL,validated INTEGER NOT NULL DEFAULT 0);")?;
    let columns = db
        .prepare("PRAGMA table_info(image_replay)")?
        .query_map([], |r| r.get::<_, String>(1))?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    if !columns.iter().any(|column| column == "image_format") {
        db.execute("ALTER TABLE image_replay ADD COLUMN image_format TEXT", [])?;
    }
    Ok(())
}
pub(super) fn insert(
    db: &Connection,
    id: &str,
    at: i64,
    app: &str,
    encoded: &str,
    format: Option<&str>,
) -> Result<()> {
    // The replay archive is a bounded copy. Its capacity must not stop the
    // main observation transaction or block the phone's FIFO upload queue.
    if at <= now_ms() - DAY {
        return Ok(());
    }
    db.execute(
        "INSERT INTO image_replay(id,at_ms,app,jpeg,image_format) VALUES(?,?,?,?,?)",
        params![id, at, app, encoded, format],
    )
    .map_err(storage_error)?;
    db.execute(
        "DELETE FROM image_replay WHERE id IN (
            SELECT id FROM image_replay ORDER BY at_ms DESC,id DESC LIMIT -1 OFFSET 256
        )",
        [],
    )
    .map_err(storage_error)?;
    Ok(())
}
pub(super) fn routes() -> Router<AppState> {
    Router::new()
        .route("/v1/replay", get(list))
        .route("/v1/replay/{id}", get(read).delete(remove))
        .route("/v1/replay/{id}/image", get(image))
}
async fn list(
    State(state): State<AppState>,
    Query(w): Query<ReplayWindow>,
) -> Result<Json<serde_json::Value>> {
    let now = now_ms();
    if w.from_ms < 0
        || w.to_ms <= w.from_ms
        || w.to_ms > w.from_ms + RETENTION
        || w.to_ms > now + 60_000
        || w.card_id.as_deref().is_some_and(|id| !valid_id(id))
    {
        return Err(invalid());
    }
    state
        .database(move |db| {
            super::prune(db, now)?;
            let mut statement = db
                .prepare_cached(
                    "SELECT i.id,i.at_ms,i.app FROM image_replay i
                     WHERE i.validated=1 AND i.at_ms>=?1 AND i.at_ms<?2
                       AND (?3 IS NULL OR EXISTS(
                           SELECT 1 FROM screen_card_replay
                           WHERE card_id=?3 AND image_id=i.id))
                     ORDER BY i.at_ms,i.id LIMIT 256",
                )
                .map_err(storage_error)?;
            let rows = statement
                .query_map(params![w.from_ms, w.to_ms, w.card_id], |row| {
                    Ok(ReplayImage {
                        id: row.get(0)?,
                        at_ms: row.get(1)?,
                        app: row.get(2)?,
                    })
                })
                .map_err(storage_error)?
                .collect::<rusqlite::Result<Vec<_>>>()
                .map_err(storage_error)?;
            Ok(Json(
                serde_json::json!({"images":rows,"retention_hours":24}),
            ))
        })
        .await
}

#[derive(Deserialize)]
struct ReplayWindow {
    from_ms: i64,
    to_ms: i64,
    card_id: Option<String>,
}

#[derive(Serialize)]
struct ReplayImage {
    id: String,
    at_ms: i64,
    app: String,
}
async fn bytes(state: AppState, id: String) -> Result<(String, Option<String>)> {
    if !valid_id(&id) {
        return Err(invalid());
    }
    state
        .database(move |db| {
            super::prune(db, now_ms())?;
            db.query_row(
                "SELECT jpeg,image_format FROM image_replay WHERE id=? AND validated=1",
                [id],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()
            .map_err(storage_error)?
            .ok_or(ApiError(StatusCode::NOT_FOUND, "image not available"))
        })
        .await
}
async fn read(
    State(state): State<AppState>,
    axum::extract::Path(id): axum::extract::Path<String>,
) -> Result<Json<serde_json::Value>> {
    let (encoded, format) = bytes(state, id).await?;
    Ok(Json(match format {
        Some(format) => serde_json::json!({"screenshot":{"format":format,"base64":encoded}}),
        None => serde_json::json!({"jpeg_base64":encoded}),
    }))
}
async fn image(
    State(state): State<AppState>,
    axum::extract::Path(id): axum::extract::Path<String>,
) -> Result<impl IntoResponse> {
    let (encoded, format) = bytes(state, id).await?;
    let content_type = match format.as_deref() {
        None | Some("jpeg") => "image/jpeg",
        Some("webp") => "image/webp",
        Some(_) => return Err(storage_error("unknown replay image format")),
    };
    let clear = base64::engine::general_purpose::STANDARD
        .decode(encoded)
        .map_err(storage_error)?;
    Ok(([(header::CONTENT_TYPE, content_type)], clear))
}
async fn remove(
    State(state): State<AppState>,
    axum::extract::Path(id): axum::extract::Path<String>,
) -> Result<StatusCode> {
    if !valid_id(&id) {
        return Err(invalid());
    }
    state
        .database(move |db| {
            db.execute("DELETE FROM image_replay WHERE id=?", [id])
                .map_err(storage_error)?;
            Ok(())
        })
        .await?;
    Ok(StatusCode::NO_CONTENT)
}
// Decoder runs only in the isolated worker. Re-encode to strip metadata before exposing the image.
pub(crate) fn validate_pending(db: &mut Connection) -> Result<usize> {
    let epoch: i64 = db
        .query_row("SELECT epoch FROM journal_meta", [], |r| r.get(0))
        .map_err(storage_error)?;

    let rows: Vec<(String, String, Option<String>)> = db
        .prepare(
            "SELECT id,jpeg,image_format FROM image_replay WHERE validated=0 AND at_ms>? ORDER BY at_ms LIMIT 6",
        )
        .map_err(storage_error)?
        .query_map([now_ms() - DAY], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))
        .map_err(storage_error)?
        .collect::<std::result::Result<_, _>>()
        .map_err(storage_error)?;
    let mut count = 0;
    for (id, encoded, format) in rows {
        let sanitized = match format.as_deref() {
            None => screenshots::sanitize(&encoded, None),
            Some(name) => Format::from_storage(name)
                .and_then(|format| screenshots::sanitize(&encoded, Some(format))),
        };
        // Reserve the writer before taking the epoch snapshot so SQLite can
        // use the connection's busy timeout when the WAL writer is active.
        let tx = db
            .transaction_with_behavior(TransactionBehavior::Immediate)
            .map_err(storage_error)?;
        let current: i64 = tx
            .query_row("SELECT epoch FROM journal_meta", [], |r| r.get(0))
            .map_err(storage_error)?;
        if current != epoch {
            continue;
        }
        if let Some((encoded, format)) = sanitized {
            count += tx.execute(
                "UPDATE image_replay SET jpeg=?,image_format=?,validated=1 WHERE id=? AND at_ms>? AND validated=0",
                params![encoded, format.map(Format::name), id, now_ms() - DAY],
            )
            .map_err(storage_error)?;
        } else {
            tx.execute("DELETE FROM image_replay WHERE id=? AND validated=0", [id])
                .map_err(storage_error)?;
        }
        tx.commit().map_err(storage_error)?;
    }
    Ok(count)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validation_uses_the_busy_handler_when_a_wal_writer_is_active() {
        thread_local! {
            static WRITER: std::cell::Cell<Option<Connection>> = const { std::cell::Cell::new(None) };
        }

        let path = std::env::temp_dir().join(format!(
            "pocketlog-replay-{:016x}.sqlite",
            getrandom::u64().unwrap()
        ));
        let (result, remaining) = {
            let mut db = Connection::open(&path).unwrap();
            db.execute_batch(
                "PRAGMA journal_mode=WAL;
                 CREATE TABLE journal_meta(epoch INTEGER NOT NULL);
                 INSERT INTO journal_meta VALUES(0);",
            )
            .unwrap();
            migrate(&db).unwrap();
            insert(&db, "corrupt", now_ms(), "org.example", "AAAA", None).unwrap();

            let writer = Connection::open(&path).unwrap();
            writer.execute_batch("BEGIN IMMEDIATE").unwrap();
            WRITER.with(|slot| slot.set(Some(writer)));
            db.busy_handler(Some(|_| {
                // Release from the callback so the lock is held at the first attempt,
                // regardless of how quickly validation reaches the write.
                WRITER.with(|slot| {
                    slot.take()
                        .is_some_and(|writer| writer.execute_batch("ROLLBACK").is_ok())
                })
            }))
            .unwrap();
            let result = validate_pending(&mut db);
            WRITER.with(|slot| slot.take());
            let remaining: i64 = db
                .query_row("SELECT COUNT(*) FROM image_replay", [], |row| row.get(0))
                .unwrap();
            (result, remaining)
        };
        std::fs::remove_file(path).unwrap();
        assert_eq!(result.unwrap(), 0);
        assert_eq!(remaining, 0);
    }

    #[test]
    fn full_archive_keeps_newest_frames_without_rejecting_observations() {
        let db = Connection::open_in_memory().unwrap();
        migrate(&db).unwrap();
        let now = now_ms();
        for i in 0..256 {
            let id = format!("fixture-{i:03}");
            insert(&db, &id, now - 1000 + i, "org.example", "AAAA", None).unwrap();
        }
        insert(&db, "newest", now, "org.example", "AAAA", None).unwrap();
        insert(&db, "late", now - 2000, "org.example", "AAAA", None).unwrap();
        let actual: (i64, i64, i64) = db.query_row(
            "SELECT count(*),sum(id='newest'),sum(id IN ('fixture-000','late')) FROM image_replay",
            [],
            |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
        ).unwrap();
        assert_eq!(actual, (256, 1, 0));
    }
}
