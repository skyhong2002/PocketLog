//! Private context and user corrections. Raw context is never returned by a read route.
use super::*;
use axum::body::{Body, to_bytes};
use axum::extract::Request;
use flate2::read::MultiGzDecoder;
use std::collections::{BTreeMap, BTreeSet};
use std::io::Read;

const MAX_OBSERVATION_BODY: usize = 512 * 1024;

pub(super) fn routes() -> Router<AppState> {
    Router::new()
        // Observations carry one bounded screenshot; every other route keeps the global 64 KiB limit.
        .route(
            "/v1/observations",
            post(observe)
                .layer(DefaultBodyLimit::max(MAX_OBSERVATION_BODY))
                .layer(middleware::from_fn(decompress_observation)),
        )
        .route("/v1/cards", post(edit))
        .route("/v1/reflections", post(reflect))
        .route("/v1/status", get(status))
        .route("/v1/overview", get(overview))
}

// The private router authenticates before this route-specific middleware runs.
async fn decompress_observation(request: Request, next: Next) -> Result<Response> {
    let encodings = request.headers().get_all(header::CONTENT_ENCODING);
    let mut encodings = encodings.iter();
    let Some(encoding) = encodings.next() else {
        return Ok(next.run(request).await);
    };
    if encodings.next().is_some() {
        return Err(ApiError(
            StatusCode::UNSUPPORTED_MEDIA_TYPE,
            "unsupported content encoding",
        ));
    }
    if encoding.as_bytes().eq_ignore_ascii_case(b"identity") {
        return Ok(next.run(request).await);
    }
    if !encoding.as_bytes().eq_ignore_ascii_case(b"gzip") {
        return Err(ApiError(
            StatusCode::UNSUPPORTED_MEDIA_TYPE,
            "unsupported content encoding",
        ));
    }

    let (mut parts, body) = request.into_parts();
    let compressed = to_bytes(body, MAX_OBSERVATION_BODY)
        .await
        .map_err(|failure| {
            use std::error::Error;
            if failure
                .source()
                .is_some_and(|source| source.is::<http_body_util::LengthLimitError>())
            {
                ApiError(StatusCode::PAYLOAD_TOO_LARGE, "request too large")
            } else {
                ApiError(StatusCode::BAD_REQUEST, "invalid request body")
            }
        })?;
    let mut decoded = Vec::new();
    MultiGzDecoder::new(compressed.as_ref())
        .take((MAX_OBSERVATION_BODY + 1) as u64)
        .read_to_end(&mut decoded)
        .map_err(|_| ApiError(StatusCode::BAD_REQUEST, "invalid gzip body"))?;
    if decoded.len() > MAX_OBSERVATION_BODY {
        return Err(ApiError(StatusCode::PAYLOAD_TOO_LARGE, "request too large"));
    }
    parts.headers.remove(header::CONTENT_ENCODING);
    parts.headers.remove(header::CONTENT_LENGTH);
    Ok(next
        .run(Request::from_parts(parts, Body::from(decoded)))
        .await)
}

pub(super) fn prune(db: &Connection, now: i64) -> Result<()> {
    crate::conversations::prune(db, now)?;
    db.execute("DELETE FROM image_replay WHERE at_ms<=?", [now - DAY])
        .map_err(storage_error)?;
    db.execute(
        "DELETE FROM agent_sessions WHERE at_ms<=?",
        [now - RETENTION],
    )
    .map_err(storage_error)?;
    // Recent session updates cannot extend the lifetime of older imported turns.
    db.execute("UPDATE agent_sessions SET json=json_set(json,'$.revision',revision+1,'$.turns',json((SELECT json_group_array(json(value)) FROM json_each(agent_sessions.json,'$.turns') WHERE json_extract(value,'$.at_ms')>?1))),revision=revision+1 WHERE EXISTS(SELECT 1 FROM json_each(agent_sessions.json,'$.turns') WHERE json_extract(value,'$.at_ms')<=?1)",[now-RETENTION]).map_err(storage_error)?;
    db.execute("DELETE FROM briefs WHERE at_ms<=?", [now - RETENTION])
        .map_err(storage_error)?;
    db.execute(
        "DELETE FROM brief_attempts WHERE at_ms<=?",
        [now - RETENTION],
    )
    .map_err(storage_error)?;
    db.execute(
        "DELETE FROM focus_session WHERE at_ms<=?",
        [now - RETENTION],
    )
    .map_err(storage_error)?;
    db.execute(
        "DELETE FROM review_records WHERE at_ms <= ?",
        [now - RETENTION],
    )
    .map_err(storage_error)?;
    // Observations, receipts and reflections are journal records and are kept
    // permanently. Screenshots are bounded by storage::enforce.
    // Evidence that never matched an app session within the deferred-upload window
    // stops being pending (sessions upload sooner than context) but its text is kept.
    db.execute(
        "UPDATE observations SET processed=1 WHERE processed=0 AND at_ms<=?",
        [now - MAX_CONTEXT_AGE],
    )
    .map_err(storage_error)?;
    db.execute(
        "DELETE FROM notes WHERE id NOT IN (SELECT id FROM journal_activities)",
        [],
    )
    .map_err(storage_error)?;
    db.execute(
        "DELETE FROM analysis_jobs WHERE id NOT IN (SELECT id FROM activities)",
        [],
    )
    .map_err(storage_error)?;
    Ok(())
}
pub(super) fn erase(db: &Connection) -> Result<()> {
    db.execute_batch(
        "DELETE FROM image_replay; DELETE FROM agent_sessions; DELETE FROM briefs; DELETE FROM brief_attempts; UPDATE brief_schedule SET revision=revision+1,json=json_set(json,'$.enabled',json('false'),'$.revision',revision+1); DELETE FROM focus_session; DELETE FROM chat_turns; DELETE FROM chat_threads;",
    )
    .map_err(storage_error)?;
    db.execute("DELETE FROM review_records", [])
        .map_err(storage_error)?;
    db.execute_batch("UPDATE journal_meta SET epoch=epoch+1; DELETE FROM analysis_jobs; DELETE FROM screen_jobs; DELETE FROM screen_cards; DELETE FROM observations; DELETE FROM receipts; DELETE FROM notes; DELETE FROM reflections; DELETE FROM title_topics; UPDATE storage_settings SET text_only_before_ms=NULL; DELETE FROM image_compaction_skip;").map_err(storage_error)
}
#[derive(Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
struct Observation {
    id: String,
    at_ms: i64,
    app: String,
    text: String,
    analysis_consent: bool,
    #[serde(default)]
    external_ai_consent: bool,
    #[serde(default)]
    jpeg_base64: Option<String>,
    #[serde(default)]
    image_consent: bool,
    #[serde(default, skip_serializing_if = "is_false")]
    replay_consent: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    provider_id: Option<String>,
    /// The window was protected (FLAG_SECURE/DRM): text only, never pixels. Omitted
    /// when false so receipts for earlier payloads keep the same hash.
    #[serde(default, skip_serializing_if = "is_false")]
    protected_screen: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    screenshot: Option<Screenshot>,
}
#[derive(Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
struct Screenshot {
    format: crate::screenshots::Format,
    base64: String,
}
/// Phones defer screenshot uploads until charging, so context may arrive up to
/// three days after capture and must still be analysed.
pub(crate) const MAX_CONTEXT_AGE: i64 = 3 * DAY;
/// Bounds the analysis backlog, not retained history.
const MAX_PENDING_OBSERVATIONS: i64 = 20_000;
fn is_false(value: &bool) -> bool {
    !*value
}
async fn observe(State(state): State<AppState>, Json(o): Json<Observation>) -> Result<StatusCode> {
    let now = now_ms();
    let image = o
        .screenshot
        .as_ref()
        .map(|s| s.base64.as_str())
        .or(o.jpeg_base64.as_deref());
    let format = o.screenshot.as_ref().map(|s| s.format.name());
    if !valid_id(&o.id)
        || o.at_ms <= now - MAX_CONTEXT_AGE
        || o.at_ms > now + 60_000
        || o.app.is_empty()
        || o.app.len() > 200
        || !o
            .app
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b))
        || o.text.len() > 8000
        || o.text.chars().count() > 2000
        || o.text.contains('\0')
        || o.screenshot.is_some() && o.jpeg_base64.is_some()
        || image.is_some_and(|s| {
            !o.image_consent
                || s.is_empty()
                || s.len() > crate::screenshots::MAX_BASE64
                || !s
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b"+/=".contains(&b))
        })
        || o.provider_id
            .as_ref()
            .is_some_and(|id| id.len() != 64 || !id.bytes().all(|b| b.is_ascii_hexdigit()))
        || o.replay_consent && (!o.image_consent || image.is_none())
        || o.protected_screen && image.is_some()
        || !o.analysis_consent
    {
        return Err(invalid());
    }
    let hash = crate::hex_digest(serde_json::to_vec(&o).map_err(storage_error)?);
    let image = o.screenshot.map(|s| s.base64).or(o.jpeg_base64);
    state
        .database(move |db| {
            let tx = db.transaction().map_err(storage_error)?;
            super::prune(&tx, now)?;
            crate::collection::ensure_running(&tx)?;
            let existing: Option<String> = tx
                .query_row("SELECT hash FROM receipts WHERE id=?", [&o.id], |r| {
                    r.get(0)
                })
                .optional()
                .map_err(storage_error)?;
            if let Some(existing) = existing {
                if existing != hash {
                    return Err(ApiError(
                        StatusCode::CONFLICT,
                        "observation id already used",
                    ));
                }
            } else {
                let count: i64 = tx
                    .query_row(
                        "SELECT COUNT(*) FROM observations WHERE processed=0",
                        [],
                        |r| r.get(0),
                    )
                    .map_err(storage_error)?;
                if count >= MAX_PENDING_OBSERVATIONS {
                    return Err(ApiError(
                        StatusCode::INSUFFICIENT_STORAGE,
                        "context capacity reached",
                    ));
                }
                if o.replay_consent {
                    crate::replay::insert(
                        &tx,
                        &o.id,
                        o.at_ms,
                        &o.app,
                        image.as_deref().ok_or_else(invalid)?,
                        format,
                    )?;
                }
                tx.execute(
                    "INSERT INTO receipts VALUES (?,?,?)",
                    params![o.id, o.at_ms, hash],
                )
                .map_err(storage_error)?;
                tx.execute(
                    "INSERT INTO observations(id,at_ms,app,text,consent,jpeg_base64,provider_id,processed,jpeg_bytes,protected_screen,image_format) VALUES (?,?,?,?,?,?,?,0,?,?,?)",
                    params![
                        o.id,
                        o.at_ms,
                        o.app,
                        o.text,
                        if o.external_ai_consent { 2 } else { 1 },
                        image,
                        o.provider_id,
                        image.as_ref().map(|j| j.len() as i64),
                        o.protected_screen,
                        format
                    ],
                )
                .map_err(storage_error)?;
            }
            tx.commit().map_err(storage_error)?;
            Ok(())
        })
        .await?;
    Ok(StatusCode::NO_CONTENT)
}
use rusqlite::OptionalExtension;
#[derive(Serialize)]
struct CaptureGap {
    start_ms: i64,
    end_ms: i64,
}

#[derive(Serialize)]
pub(super) struct Card {
    pub(super) id: String,
    pub(super) start_ms: i64,
    pub(super) end_ms: i64,
    /// Stable keyset order when a day snapshot clipped the activity's beginning.
    #[serde(skip_serializing_if = "Option::is_none")]
    stored_start_ms: Option<i64>,
    pub(super) app: String,
    pub(super) title: String,
    pub(super) summary: String,
    pub(super) category: Category,
    source: &'static str,
    // Matching raw context remains on the server; this is neither a worker
    // execution state nor permission to send context to an external provider.
    pending_context: bool,
    /// Some captured evidence came from a protected (secure/DRM) window, so the card
    /// was understood from app and screen text without screenshots.
    protected_screen: bool,
    screen_derived: bool,
    #[serde(skip_serializing_if = "is_false")]
    replay_linked: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    has_replay: Option<bool>,
    /// Nonempty half-hour-or-shorter portions of a single long activity.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    replay_parts: Vec<i64>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub(super) replay_exclusions: Vec<String>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    capture_gaps: Vec<CaptureGap>,
}

/// Match the paged projection using stored intervals and gaps. Clipping can
/// otherwise make a partially covered app activity look fully covered.
pub(super) fn timeline_cards(
    db: &Connection,
    activities: &[Activity],
    from: i64,
    to: i64,
) -> Result<Vec<Card>> {
    let mut visible = screen_cards::timeline(db, from, to)?;
    if visible.is_empty() {
        return cards(db, activities);
    }
    let mut projected = db
        .prepare("SELECT 1 FROM visible_journal_activities_v3 WHERE id=?")
        .map_err(storage_error)?;
    for activity in activities {
        if projected.exists([&activity.id]).map_err(storage_error)? {
            visible.push(activity.clone());
        }
    }
    cards(db, &visible)
}

/// Advertise only pictures that can appear in the replay index. Replay reads
/// still check consent, validation, card scope and expiry independently.
pub(super) fn replay_availability(db: &Connection, cards: &mut [Card]) -> Result<()> {
    let images = db
        .prepare(
            "SELECT at_ms,app FROM image_replay WHERE validated=1 ORDER BY at_ms DESC LIMIT 256",
        )
        .map_err(storage_error)?
        .query_map([], |row| {
            Ok((row.get::<_, i64>(0)?, row.get::<_, String>(1)?))
        })
        .map_err(storage_error)?
        .collect::<rusqlite::Result<Vec<_>>>()
        .map_err(storage_error)?;
    let mut linked = db
        .prepare(
            "SELECT EXISTS(SELECT 1 FROM screen_card_replay r
             JOIN image_replay i ON i.id=r.image_id
             WHERE r.card_id=?1 AND i.validated=1 AND i.at_ms>=?2 AND i.at_ms<?3)",
        )
        .map_err(storage_error)?;
    for card in cards {
        let duration = card.end_ms - card.start_ms;
        const HALF_HOUR: i64 = 30 * 60_000;
        // Day clips are bounded, including a 25-hour day. Never expand arbitrary ranges.
        let parts = ((duration + HALF_HOUR - 1) / HALF_HOUR).clamp(1, 50);
        card.replay_parts.clear();
        card.has_replay = Some(false);
        for part in 0..parts {
            let from = card.start_ms + duration * part / parts;
            let to = card.start_ms + duration * (part + 1) / parts;
            let available = if card.replay_linked {
                linked
                    .query_row(params![card.id, from, to], |row| row.get::<_, bool>(0))
                    .map_err(storage_error)?
            } else {
                let first = images.partition_point(|(at, _)| *at >= to);
                images[first..]
                    .iter()
                    .take_while(|(at, _)| *at >= from)
                    .any(|(at, app)| {
                        (card.screen_derived || *app == card.app)
                            && !card
                                .capture_gaps
                                .iter()
                                .any(|gap| gap.start_ms <= *at && *at < gap.end_ms)
                    })
            };
            if available {
                card.has_replay = Some(true);
                if parts > 1 {
                    card.replay_parts.push(part);
                }
            }
        }
    }
    Ok(())
}

/// Only for the authenticated phone timeline. Exclude verified server images
/// outside an explicit card link without sending an image ID list.
pub(super) fn replay_scope_hints(db: &Connection, cards: &mut [Card]) -> Result<()> {
    let mut exclusions = db
        .prepare(
            "SELECT i.id FROM image_replay i
             WHERE i.at_ms>=?2 AND i.at_ms<?3 AND i.validated=1
               AND NOT EXISTS(SELECT 1 FROM screen_card_replay
                              WHERE card_id=?1 AND image_id=i.id)
             ORDER BY i.at_ms DESC, i.id LIMIT ?4",
        )
        .map_err(storage_error)?;
    let mut left = 256;
    for card in cards {
        if left == 0 {
            break;
        }
        if !card.replay_linked {
            continue;
        }
        let ids = exclusions
            .query_map(params![card.id, card.start_ms, card.end_ms, left], |row| {
                row.get::<_, String>(0)
            })
            .map_err(storage_error)?;
        for id in ids {
            let id = id.map_err(storage_error)?;
            card.replay_exclusions
                .push(crate::hex_digest(format!("{}\n{id}", card.id)));
            left -= 1;
        }
    }
    Ok(())
}

pub(super) fn cards(db: &Connection, activities: &[Activity]) -> Result<Vec<Card>> {
    let preferences = workspace::load(db)?;
    let mut gaps = db
        .prepare(
            "SELECT MAX(start_ms,?2),MIN(end_ms,?3) FROM screen_card_gaps
        WHERE card_id=?1 AND end_ms>?2 AND start_ms<?3 ORDER BY start_ms",
        )
        .map_err(storage_error)?;
    activities
        .iter()
        .map(|a| {
            // Timeline activities may be clipped to the requested window. Match
            // pending raw evidence against the stored activity's full interval.
            let (pending_context, protected_screen, screen_derived, replay_linked) = db
                .query_row(
                    "SELECT COALESCE(MAX(pending),0),COALESCE(MAX(protected),0),COALESCE(MAX(derived),0),COALESCE(MAX(linked),0) FROM (
                        SELECT o.processed=0 AS pending,o.protected_screen AS protected,0 AS derived,0 AS linked
                        FROM activities a JOIN observations o ON o.app=a.app AND o.at_ms>=a.start_ms AND o.at_ms<a.end_ms
                        WHERE a.id=?1
                        UNION ALL SELECT 0,protected_screen,1,
                            EXISTS(SELECT 1 FROM screen_card_replay_scope WHERE card_id=?1)
                        FROM screen_cards WHERE id=?1
                     )",
                    [&a.id],
                    |r| Ok((r.get::<_, bool>(0)?, r.get::<_, bool>(1)?, r.get::<_, bool>(2)?, r.get::<_, bool>(3)?)),
                )
                .map_err(storage_error)?;
            let note: Option<(String, String, String, i64)> = db
                .query_row(
                    "SELECT title,summary,category,edited FROM notes WHERE id=?",
                    [&a.id],
                    |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
                )
                .optional()
                .map_err(storage_error)?;
            let (title, summary, category, source) = match note {
                Some((t, s, c, edited)) => (
                    t,
                    s,
                    serde_json::from_str(&c).map_err(storage_error)?,
                    match edited {
                        1 => "user",
                        2 => "ai",
                        _ => "local_excerpt",
                    },
                ),
                None => (a.app.clone(), String::new(), a.category.clone(), "app_only"),
            };
            let category = preferences.classify(category, &a.app, &title, source == "user", source == "app_only");
            let stored_start: i64 = db.query_row(
                "SELECT start_ms FROM journal_activities WHERE id=? LIMIT 1", [&a.id], |r| r.get(0),
            ).map_err(storage_error)?;
            let capture_gaps = if screen_derived {
                gaps.query_map(params![a.id,a.start_ms,a.end_ms], |row| Ok(CaptureGap {
                    start_ms: row.get(0)?,
                    end_ms: row.get(1)?,
                })).map_err(storage_error)?.collect::<rusqlite::Result<_>>().map_err(storage_error)?
            } else {
                Vec::new()
            };
            Ok(Card {
                id: a.id.clone(),
                start_ms: a.start_ms,
                end_ms: a.end_ms,
                stored_start_ms: (stored_start != a.start_ms).then_some(stored_start),
                app: a.app.clone(),
                title,
                summary,
                category,
                source,
                pending_context,
                protected_screen,
                screen_derived,
                replay_linked,
                has_replay: None,
                replay_parts: Vec::new(),
                replay_exclusions: Vec::new(),
                capture_gaps,
            })
        })
        .collect()
}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Edit {
    id: String,
    title: String,
    summary: String,
    category: Category,
}
async fn edit(State(state): State<AppState>, Json(e): Json<Edit>) -> Result<StatusCode> {
    if !valid_id(&e.id)
        || e.title.trim().is_empty()
        || e.title.chars().count() > 200
        || e.summary.chars().count() > 1000
        || e.title.contains('\0')
        || e.summary.contains('\0')
    {
        return Err(invalid());
    }
    state.database(move |db| {
        super::prune(db,now_ms())?;
        workspace::ensure_category(db, &e.category)?;
        let exists: bool = db.query_row("SELECT EXISTS(SELECT 1 FROM journal_activities WHERE id=?)",[&e.id],|r|r.get(0)).map_err(storage_error)?;
        if !exists { return Err(ApiError(StatusCode::NOT_FOUND,"activity not found")); }
        db.execute("INSERT INTO notes VALUES (?,?,?,?,1) ON CONFLICT(id) DO UPDATE SET title=excluded.title, summary=excluded.summary,category=excluded.category,edited=1",params![e.id,e.title,e.summary,serde_json::to_string(&e.category).map_err(storage_error)?]).map_err(storage_error)?;
        Ok(())
    }).await?;
    Ok(StatusCode::NO_CONTENT)
}
#[derive(Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub(super) struct Reflection {
    id: String,
    at_ms: i64,
    text: String,
}
async fn reflect(State(state): State<AppState>, Json(r): Json<Reflection>) -> Result<StatusCode> {
    let now = now_ms();
    if !valid_id(&r.id)
        || r.at_ms <= 0
        || r.at_ms > now + 60_000
        || r.text.chars().count() > 2000
        || r.text.contains('\0')
    {
        return Err(invalid());
    }
    state.database(move |db| {
        let tx=db.transaction().map_err(storage_error)?;
        super::prune(&tx,now)?;
        let count: i64=tx.query_row("SELECT COUNT(*) FROM reflections",[],|r|r.get(0)).map_err(storage_error)?;
        let exists: bool=tx.query_row("SELECT EXISTS(SELECT 1 FROM reflections WHERE id=?)",[&r.id],|row|row.get(0)).map_err(storage_error)?;
        if count>=100_000 && !exists { return Err(ApiError(StatusCode::INSUFFICIENT_STORAGE,"reflection capacity reached")); }
        if r.text.trim().is_empty() { tx.execute("DELETE FROM reflections WHERE id=?",[&r.id]).map_err(storage_error)?; }
        else { tx.execute("INSERT INTO reflections VALUES (?,?,?) ON CONFLICT(id) DO UPDATE SET at_ms=excluded.at_ms,text=excluded.text",params![r.id,r.at_ms,r.text]).map_err(storage_error)?; }
        tx.commit().map_err(storage_error)?;
        Ok(())
    }).await?;
    Ok(StatusCode::NO_CONTENT)
}
pub(super) fn reflections(db: &Connection, from: i64, to: i64) -> Result<Vec<Reflection>> {
    db.prepare("SELECT id,at_ms,text FROM reflections WHERE at_ms>=? AND at_ms<? ORDER BY at_ms,id LIMIT 1001").map_err(storage_error)?
        .query_map([from,to],|r|Ok(Reflection {id:r.get(0)?,at_ms:r.get(1)?,text:r.get(2)?})).map_err(storage_error)?
        .collect::<std::result::Result<Vec<_>,_>>().map_err(storage_error)
}
async fn status(State(state): State<AppState>) -> Result<Json<serde_json::Value>> {
    state.database(|db| {
        super::prune(db,now_ms())?;
        let pending:i64=db.query_row("SELECT COUNT(*) FROM observations WHERE processed=0",[],|r|r.get(0)).map_err(storage_error)?;
        let storage=crate::storage::usage(db)?;
        Ok(Json(serde_json::json!({"schema_version":2,"api":crate::API_CAPABILITIES.clone(),"analysis":"local_excerpt_or_owner_enabled_model","raw_retention":"storage_budget","journal_retention":"permanent","pending_context":pending,"storage":storage})))
    }).await
}

#[derive(Serialize)]
struct CategoryTotal {
    category: Category,
    duration_ms: i64,
}
#[derive(Serialize)]
struct AppTotal {
    app: String,
    duration_ms: i64,
}
// Count journal wall time once, giving corrections and screen evidence precedence
// over broad usage intervals. App totals are computed separately from raw usage.
fn category_totals(db: &Connection, from: i64, to: i64) -> Result<Vec<CategoryTotal>> {
    let preferences = workspace::load(db)?;
    let mut stmt = db
        .prepare(
            "SELECT COALESCE(n.category,a.category),a.app,COALESCE(n.title,a.app),
                COALESCE(n.edited,0),MAX(a.start_ms,?1),MIN(a.end_ms,?2),
                CASE WHEN n.edited=1 THEN 3 WHEN c.id IS NOT NULL THEN 2
                     WHEN n.id IS NOT NULL THEN 1 ELSE 0 END AS priority
         FROM journal_activity_evidence a
         LEFT JOIN notes n ON n.id=a.id
         LEFT JOIN screen_cards c ON c.id=a.id
         WHERE a.end_ms>?1 AND a.start_ms<?2 AND a.end_ms>a.start_ms
         ORDER BY priority DESC, MAX(a.start_ms,?1) DESC, a.id DESC LIMIT 100000",
        )
        .map_err(storage_error)?;
    let mut rows = stmt.query([from, to]).map_err(storage_error)?;
    let mut categories = Vec::new();
    let mut edges = Vec::new();
    while let Some(row) = rows.next().map_err(storage_error)? {
        let raw: String = row.get(0).map_err(storage_error)?;
        let app: String = row.get(1).map_err(storage_error)?;
        let title: String = row.get(2).map_err(storage_error)?;
        let edited: i64 = row.get(3).map_err(storage_error)?;
        let start: i64 = row.get(4).map_err(storage_error)?;
        let end: i64 = row.get(5).map_err(storage_error)?;
        let priority: i64 = row.get(6).map_err(storage_error)?;
        let category = preferences.classify(
            serde_json::from_str(&raw).map_err(storage_error)?,
            &app,
            &title,
            edited == 1,
            priority == 0,
        );
        // Smaller indices have higher precedence according to the query order.
        let index = categories.len();
        categories.push(serde_json::to_string(&category).map_err(storage_error)?);
        edges.push((start, index, true));
        edges.push((end, index, false));
    }
    edges.sort_unstable();
    let mut active = BTreeSet::<usize>::new();
    let mut totals = BTreeMap::<&str, i64>::new();
    let mut previous = from;
    for (at, index, starts) in edges {
        if at > previous
            && let Some(&winner) = active.first()
        {
            *totals.entry(&categories[winner]).or_default() += at - previous;
        }
        if starts {
            active.insert(index);
        } else {
            active.remove(&index);
        }
        previous = at;
    }
    let mut result = totals
        .into_iter()
        .map(|(category, duration_ms)| {
            Ok(CategoryTotal {
                category: serde_json::from_str(category).map_err(storage_error)?,
                duration_ms,
            })
        })
        .collect::<Result<Vec<_>>>()?;
    result.sort_by_key(|row| std::cmp::Reverse(row.duration_ms));
    Ok(result)
}

async fn overview(
    State(state): State<AppState>,
    Query(w): Query<Window>,
) -> Result<Json<serde_json::Value>> {
    let now = now_ms();
    if w.from_ms < 0
        || w.to_ms > now + 60_000
        || w.to_ms <= w.from_ms
        || w.to_ms - w.from_ms > RETENTION
    {
        return Err(invalid());
    }
    state.database(move |db| {
        super::prune(db,now)?;
        let categories = category_totals(db, w.from_ms, w.to_ms)?;
        let apps:Vec<AppTotal>=db.prepare("SELECT app,SUM(MIN(end_ms,?2)-MAX(start_ms,?1)) FROM activities WHERE end_ms>?1 AND start_ms<?2 GROUP BY app ORDER BY 2 DESC,app LIMIT 20").map_err(storage_error)?
            .query_map([w.from_ms,w.to_ms],|r|Ok(AppTotal {app:r.get(0)?,duration_ms:r.get(1)?})).map_err(storage_error)?.collect::<std::result::Result<Vec<_>,_>>().map_err(storage_error)?;
        let (checkins,mood,energy):(i64,Option<f64>,Option<f64>)=db.query_row("SELECT COUNT(*),AVG(mood),AVG(energy) FROM checkins WHERE at_ms>=? AND at_ms<?",[w.from_ms,w.to_ms],|r|Ok((r.get(0)?,r.get(1)?,r.get(2)?))).map_err(storage_error)?;
        let titles:Vec<String>=db.prepare("SELECT n.title FROM notes n JOIN journal_activities a ON a.id=n.id WHERE a.end_ms>? AND a.start_ms<? ORDER BY a.start_ms DESC LIMIT 1000").map_err(storage_error)?
            .query_map([w.from_ms,w.to_ms],|r|r.get(0)).map_err(storage_error)?.collect::<std::result::Result<Vec<_>,_>>().map_err(storage_error)?;
        let (ranked,keyword_mode)=crate::topics::keywords(db,&titles)?;
        Ok(Json(serde_json::json!({"from_ms":w.from_ms,"to_ms":w.to_ms,"categories":categories,"apps":apps,"checkin_count":checkins,"mood_average":mood,"energy_average":energy,"title_keywords":ranked,"keyword_mode":keyword_mode,"keywords_sample_limit":1000})))
    }).await
}

#[cfg(test)]
mod pending_context_tests {
    use super::*;

    fn setup() -> (AppState, Activity) {
        let state = AppState::new(
            Connection::open_in_memory().unwrap(),
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        )
        .unwrap();
        let activity = Activity {
            id: "synthetic-activity".into(),
            start_ms: 100,
            end_ms: 200,
            app: "org.example.reader".into(),
            category: Category::Learning,
        };
        state
            .db
            .lock()
            .unwrap()
            .execute(
                "INSERT INTO activities VALUES (?,?,?,?,?)",
                params![
                    activity.id,
                    activity.start_ms,
                    activity.end_ms,
                    activity.app,
                    "\"learning\""
                ],
            )
            .unwrap();
        (state, activity)
    }

    fn observe(db: &Connection, id: &str, at: i64, app: &str) {
        db.execute(
            "INSERT INTO observations(id,at_ms,app,text,consent) VALUES (?,?,?,'synthetic private evidence',1)",
            params![id, at, app],
        )
        .unwrap();
    }

    #[test]
    fn replay_hints_follow_app_gaps_and_explicit_links() {
        let (state, activity) = setup();
        let db = state.db.lock().unwrap();
        let mut items = cards(&db, &[activity]).unwrap();
        db.execute_batch(
            "INSERT INTO image_replay(id,at_ms,app,jpeg,validated) VALUES
             ('other',120,'other','',1),('end',200,'org.example.reader','',1);",
        )
        .unwrap();
        let available = |items: &mut [Card]| {
            replay_availability(&db, items).unwrap();
            items[0].has_replay.unwrap()
        };
        assert!(!available(&mut items));
        items[0].screen_derived = true;
        assert!(available(&mut items));
        items[0].capture_gaps.push(CaptureGap {
            start_ms: 120,
            end_ms: 130,
        });
        assert!(!available(&mut items));
        items[0].capture_gaps.clear();
        items[0].replay_linked = true;
        assert!(!available(&mut items));
        db.execute(
            "INSERT INTO screen_card_replay VALUES (?1,'other')",
            [&items[0].id],
        )
        .unwrap();
        assert!(available(&mut items));
        items[0].end_ms = items[0].start_ms + 45 * 60_000;
        assert!(available(&mut items));
        assert_eq!(items[0].replay_parts, [0]);
        let middle = items[0].start_ms + 1_350_000;
        db.execute(
            "UPDATE image_replay SET at_ms=?1 WHERE id='other'",
            [middle],
        )
        .unwrap();
        assert!(available(&mut items));
        assert_eq!(items[0].replay_parts, [1]);
        items[0].replay_linked = false;
        assert!(available(&mut items));
        assert_eq!(items[0].replay_parts, [0, 1]);
        db.execute("UPDATE image_replay SET validated=0 WHERE id='other'", [])
            .unwrap();
        assert!(available(&mut items));
        assert_eq!(items[0].replay_parts, [0]);
        items[0].replay_linked = true;
        assert!(!available(&mut items));
        assert!(items[0].replay_parts.is_empty());
        db.execute("UPDATE image_replay SET validated=1 WHERE id='other'", [])
            .unwrap();
        assert!(available(&mut items));
        assert_eq!(items[0].replay_parts, [1]);
    }

    #[tokio::test]
    async fn linked_replay_matches_the_android_offline_day_fixture() {
        use axum::{body::Body, http::Request};
        use http_body_util::BodyExt;
        use tower::ServiceExt;

        let (state, _) = setup();
        let end = now_ms();
        let start = end - 1000;
        {
            let db = state.db.lock().unwrap();
            db.execute(
                r#"INSERT INTO screen_cards VALUES ('visit',?1,?1,?2,'chat','"work"',NULL,0)"#,
                params![start, end],
            )
            .unwrap();
            db.execute_batch(
                "INSERT INTO screen_card_replay_scope VALUES ('visit');
                 INSERT INTO screen_card_replay VALUES ('visit','matching');",
            )
            .unwrap();
            db.execute(
                "INSERT INTO image_replay(id,at_ms,app,jpeg,validated) VALUES
                 ('matching',?1,'chat','',1),('unrelated',?1,'chat','',1)",
                [start],
            )
            .unwrap();
        }
        let app = crate::router(state);
        for phone in [true, false] {
            let mut request = Request::builder()
                .uri(format!("/v1/timeline?from_ms={start}&to_ms={end}"))
                .header(
                    "authorization",
                    format!("Bearer {}", "0123456789abcdef".repeat(4)),
                );
            if phone {
                request = request.header("X-PocketLog-Replay-Hints", "1");
            }
            let response = app
                .clone()
                .oneshot(request.body(Body::empty()).unwrap())
                .await
                .unwrap();
            assert!(response.status().is_success());
            let bytes = response.into_body().collect().await.unwrap().to_bytes();
            let actual: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
            let mut expected: serde_json::Value =
                serde_json::from_str(include_str!("../tests/fixtures/replay/linked-day.json"))
                    .unwrap();
            let card = &mut expected["cards"][0];
            for field in ["start_ms", "end_ms"] {
                card[field] = (start + card[field].as_i64().unwrap()).into();
            }
            if !phone {
                card.as_object_mut().unwrap().remove("replay_exclusions");
            }
            assert_eq!(actual, expected);
        }
    }

    #[test]
    fn phone_hints_exclude_verified_unlinked_images_only_within_the_card() {
        let (state, activity) = setup();
        let db = state.db.lock().unwrap();
        let mut items = cards(&db, &[activity]).unwrap();
        items[0].replay_linked = true;
        db.execute_batch(
            "INSERT INTO image_replay(id,at_ms,app,jpeg,validated) VALUES
             ('a',120,'app','',1),('b',120,'app','',1),('unrelated',120,'app','',1),
             ('later',121,'app','',1),('pending',120,'app','',0),('other',120,'chat','',1),
             ('outside',200,'app','',1);",
        )
        .unwrap();
        for id in ["a", "b"] {
            db.execute(
                "INSERT INTO screen_card_replay VALUES (?1,?2)",
                params![items[0].id, id],
            )
            .unwrap();
        }
        replay_availability(&db, &mut items).unwrap();
        assert!(items[0].replay_exclusions.is_empty());
        replay_scope_hints(&db, &mut items).unwrap();
        let expected = ["later", "other", "unrelated"]
            .map(|id| crate::hex_digest(format!("{}\n{id}", items[0].id)));
        assert_eq!(items[0].replay_exclusions, expected);
    }

    #[test]
    fn app_defaults_apply_to_unannotated_usage_in_cards_and_overview() {
        let (state, mut activity) = setup();
        let db = state.db.lock().unwrap();
        activity.app = "com.discord".into();
        activity.category = Category::Unsorted;
        db.execute(
            r#"UPDATE activities SET app=?1, category='"unsorted"' WHERE id=?2"#,
            params![activity.app, activity.id],
        )
        .unwrap();
        assert_eq!(
            cards(&db, std::slice::from_ref(&activity)).unwrap()[0].category,
            Category::Communication
        );
        assert_eq!(
            category_totals(&db, 100, 200).unwrap()[0].category,
            Category::Communication
        );
        db.execute(
            r#"INSERT INTO notes VALUES (?1,'Private title','','"unsorted"',1)"#,
            [&activity.id],
        )
        .unwrap();
        assert_eq!(
            cards(&db, &[activity]).unwrap()[0].category,
            Category::Unsorted
        );
        assert_eq!(
            category_totals(&db, 100, 200).unwrap()[0].category,
            Category::Unsorted
        );
    }

    #[test]
    fn category_wall_time_prefers_screen_evidence_and_corrections() {
        let (state, _) = setup();
        let db = state.db.lock().unwrap();
        db.execute_batch(
            r#"DELETE FROM activities;
               INSERT INTO activities VALUES
                   ('raw',100,400,'org.example.reader','"unsorted"'),
                   ('manual',225,250,'org.example.reader','"unsorted"');
               INSERT INTO screen_cards VALUES
                   ('screen',0,200,300,'org.example.reader','"work"',NULL,0),
                   ('standalone',0,425,475,'org.example.other','"communication"',NULL,0);
               INSERT INTO notes VALUES
                   ('manual','Correction','Manual note','"news_reading"',1),
                   ('screen','Screen evidence','Observed work','"work"',2);"#,
        )
        .unwrap();

        let totals = category_totals(&db, 175, 450).unwrap();
        let actual: Vec<_> = totals
            .iter()
            .map(|row| (&row.category, row.duration_ms))
            .collect();
        assert_eq!(
            actual,
            vec![
                (&Category::Unsorted, 125),
                (&Category::Work, 75),
                (&Category::Communication, 25),
                (&Category::NewsReading, 25),
            ]
        );
    }

    #[test]
    fn screen_card_gap_does_not_hide_independent_app_usage() {
        let (state, _) = setup();
        let db = state.db.lock().unwrap();
        db.execute_batch(
            r#"DELETE FROM activities;
               INSERT INTO activities VALUES
                   ('raw',200,250,'org.example.reader','"unsorted"'),
                   ('covered',115,130,'org.example.reader','"unsorted"');
               INSERT INTO screen_cards VALUES
                   ('screen',0,100,400,'org.example.reader','"work"',NULL,0);
               INSERT INTO screen_card_gaps VALUES('screen',150,350);"#,
        )
        .unwrap();
        let totals = category_totals(&db, 100, 400).unwrap();
        assert_eq!(
            totals
                .iter()
                .map(|row| (&row.category, row.duration_ms))
                .collect::<Vec<_>>(),
            vec![(&Category::Work, 100), (&Category::Unsorted, 50)]
        );
        let visible = db
            .prepare("SELECT id FROM visible_journal_activities_v3 ORDER BY id")
            .unwrap()
            .query_map([], |row| row.get::<_, String>(0))
            .unwrap()
            .collect::<rusqlite::Result<Vec<_>>>()
            .unwrap();
        assert_eq!(visible, ["raw", "screen"]);
    }

    #[test]
    fn pending_matches_app_and_half_open_stored_interval() {
        for (at, app, expected) in [
            (99, "org.example.reader", false),
            (100, "org.example.reader", true),
            (150, "org.example.reader", true),
            (199, "org.example.reader", true),
            (200, "org.example.reader", false),
            (150, "org.example.other", false),
        ] {
            let (state, activity) = setup();
            let db = state.db.lock().unwrap();
            let initial = cards(&db, std::slice::from_ref(&activity)).unwrap();
            assert!(!initial[0].pending_context);
            assert_eq!(initial[0].source, "app_only");
            observe(&db, "synthetic-observation", at, app);
            let result = cards(&db, &[activity]).unwrap();
            assert_eq!(result[0].pending_context, expected);
            assert_eq!(result[0].source, "app_only");
            let json = serde_json::to_value(&result[0]).unwrap();
            assert_eq!(json["pending_context"], expected);
            assert!(!json.to_string().contains("synthetic private evidence"));
        }
    }

    #[test]
    fn clipped_card_uses_full_stored_activity_bounds() {
        let (state, mut activity) = setup();
        let db = state.db.lock().unwrap();
        activity.start_ms = 140;
        activity.end_ms = 160;
        for at in [110, 190] {
            observe(&db, "synthetic-observation", at, &activity.app);
            let result = cards(&db, std::slice::from_ref(&activity)).unwrap();
            assert!(result[0].pending_context);
            assert_eq!((result[0].start_ms, result[0].end_ms), (140, 160));
            db.execute("DELETE FROM observations", []).unwrap();
        }
    }

    #[test]
    fn late_context_preserves_note_source_and_tracks_remaining_raw_evidence() {
        for (edited, source) in [(0, "local_excerpt"), (1, "user"), (2, "ai")] {
            let (state, activity) = setup();
            let db = state.db.lock().unwrap();
            db.execute(
                "INSERT INTO notes VALUES (?,'Synthetic title','Synthetic summary','\"learning\"',?)",
                params![activity.id, edited],
            )
            .unwrap();
            assert!(!cards(&db, std::slice::from_ref(&activity)).unwrap()[0].pending_context);
            for index in 0..13 {
                observe(
                    &db,
                    &format!("synthetic-{index}"),
                    110 + index,
                    &activity.app,
                );
            }
            let result = cards(&db, std::slice::from_ref(&activity)).unwrap();
            assert!(result[0].pending_context);
            assert_eq!(result[0].source, source);
            assert_eq!(result[0].title, "Synthetic title");
            // Unprocessed evidence keeps the flag set even after a note was committed.
            db.execute("UPDATE observations SET processed=1 WHERE at_ms<122", [])
                .unwrap();
            assert!(cards(&db, std::slice::from_ref(&activity)).unwrap()[0].pending_context);
            // Analyzed observations are retained but no longer pending.
            db.execute("UPDATE observations SET processed=1", [])
                .unwrap();
            let result = cards(&db, &[activity]).unwrap();
            assert!(!result[0].pending_context);
            assert_eq!(result[0].source, source);
        }
    }
}
