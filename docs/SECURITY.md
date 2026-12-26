# Security boundaries

This development repository has not had an independent security audit. Please
report suspected vulnerabilities privately through the repository owner.

## Implemented

- No analytics, crash uploads, public journal endpoint, implicit external inference, shell
  execution, URL fetching, WebView or cross-origin API permission.
- One owner token, 32 random bytes encoded as 64 hex characters, supplied in a
  mounted secret file. The process retains a SHA-256 digest; comparison uses a
  constant-time primitive. Missing/weak-format configuration prevents startup.
  Format checks cannot measure entropy: use the supplied random initializer.
- All journal routes authenticate before JSON/query parsing. Token never belongs
  in a URL. No request/content logs. Generic storage failures avoid leaking SQL,
  filesystem paths and journal content. Health discloses process liveness only.
- Strict schemas, SQL parameters, 64 KiB input limit, per-batch and storage quotas,
  bounded query results, 10-second API timeout, eight outstanding DB operations.
  Blocking SQLite work stays off Tokio runtime threads. A timed-out write might
  still finish; stable request IDs make activity retries safe.
- Android uses HTTPS with system certificate verification anywhere; plain `http://` is
  accepted only for private-network hosts (the server's `private_network_host` rule:
  loopback, RFC 1918, 100.64/10, IPv6 ULA/link-local, `localhost`, `*.local`, `*.lan`,
  `*.internal`, `*.home.arpa`, single-label names), checked before every request so the
  device key is never sent over public HTTP. The network security config permits
  cleartext only so that this app check can decide; user-added CAs are not trusted.
  An http connection shows 「這個連線沒有 HTTPS，資料保護依賴你的 VPN／私人網路」. It refuses redirects,
  stores endpoint+token together using Android Keystore AES-GCM, excludes app
  data from backups/device transfer. Blocking screenshots of PocketLog itself
  (`FLAG_SECURE` on the activity and every dialog) is an explicit setting,
  「防止截圖這個 app」 in 設定 › 資料, **off by default** (owner decision 2026-11-17).
  Screen security flags do not protect against a rooted device or a camera.
- Container runs as UID/GID 10001, drops all capabilities, has a read-only root
  filesystem and bounded resources. The journal and dedicated AI settings volumes are writable/persistent for the API;
  the worker mounts AI settings read-only.
  The HTTP host port binds to loopback, for a TLS proxy (Caddy, nginx, Tailscale Serve…).
  Plain HTTP is supported only on private-network addresses for owners whose VPN
  (ZeroTier, WireGuard, a LAN) has no trusted certificate: the phone refuses public `http://`
  origins, the website needs the explicit `POCKETLOG_PRIVATE_HTTP=true` (non-`__Host-`,
  non-`Secure` session cookie), and confidentiality then depends on the VPN. AI endpoints
  follow the same rule so self-hosted OpenAI-compatible proxies (CLIProxyAPI, Ollama) work.

## Trust and known limitations

- Single owner only. Owner token grants all capabilities and browser login. Owner-issued
  device keys expire in 1–90 days and can be revoked individually. Journal keys have
  private journal/model access but cannot manage devices or create owner browser
  sessions; collector keys can only upload activities/context and read collection/model
  configuration. Only SHA-256 digests are stored, and keys are returned once. Owner
  rotation invalidates all device keys on service startup. Rotate the owner token
  by replacing the secret file with a fresh random value and recreating the
  container; update each client. Keep the generated token private. The owner-only
  device list includes one best-effort latest permitted-authentication timestamp,
  coarsened to a minute. It records no paths, IPs, request history or content and
  does not establish upload/capture success. It survives journal deletion with
  device configuration and is removed when the key is revoked/pruned or rotated.
- No built-in TLS termination or public-internet abuse protection. Keep behind
  VPN ACLs (Tailscale, Headscale, ZeroTier, WireGuard…) or an authenticated/private ingress. Do not expose raw
  container networking as a public service. Host firewall and proxy request/header,
  connection and rate limits remain necessary. Docker is not a VM security boundary.
- SQLite is plaintext inside the host volume. Use full-disk/volume encryption,
  restricted host accounts, encrypted backups and a tested restore process. The
  server administrator, a compromised host, or an opted-in AI provider can access
  whatever data is sent there. No claim of E2EE against server-side analysis.
- Deletion uses SQL secure_delete and a WAL checkpoint; backups, snapshots,
  flash wear leveling and copied exports may still retain data. Retention is
  enforced while the service runs, not while a host is powered off.
- Automatic collection defaults off. App usage consent and context consent are
  separate on the phone; granting context also turns on screenshots by default
  (Dayflow-style, disclosed in the same dialog) and screenshots can be turned off
  separately; model use is an owner server switch. Context requires an explicit app
  allowlist; exclusions override it. Built-in sensitive-app exclusions cover known
  packages and package-name patterns, not every sensitive app; explicitly exclude
  your financial, authentication and other private apps. Structural password/editable-field checks run
  before any screenshot/text capture; incomplete traversal fails closed. Locked
  screens are never captured. A window that Android refuses to screenshot because it
  is secure/DRM-protected (`ERROR_TAKE_SCREENSHOT_SECURE_WINDOW`) is no longer
  rejected outright: PocketLog never tries to bypass the protection, sends the app and
  its visible text with `protected_screen:true` and no image, and the card says
  受保護畫面（無截圖）. Mostly-black frames are never stored or uploaded. Existing
  context grants still deduplicate unchanged captures unless the owner explicitly
  enables continuous recording in Android settings. New context consent discloses
  continuous recording, which retains unchanged captures at the same cadence and
  may increase power, storage and upload costs. Quotas and privacy gates are unchanged. OS/AppOps behavior
  and permission revocation still require physical-device validation. UsageStats
  checkpoints retain observed permission state and restart their scan boundary
  when that state changes, including on app resume. A revoke-and-restore sequence
  entirely while the app is not executing is not detectable from the later
  current AppOps grant; do not treat this as continuous permission-history proof.
- Phone queues/checkpoints/cache use AndroidKeyStore AES-GCM and AtomicFile, with
  filename AAD. Queue max 1 GiB / 32,768 entries including quarantine. Screen captures (`/v1/observations`) are kept up to 72 h,
  matching the server acceptance window; every other queued write keeps 24 h.
  Automatic captures normally upload on charge (or on an unmetered network once
  more than 256 MiB are queued). The user can change the charging preference or
  start an upload from the timeline, with a one-time confirmation on metered
  networks if automatic uploads are limited to unmetered networks. Over
  the byte/record cap the oldest captures are dropped before app sessions or edits.
  Sync diagnostics use time buckets and counts only. They never request a
  screenshot or upload telemetry. To associate activity batches with the
  right hours the phone can read up to 192 small non-capture envelopes on
  demand. It falls back to enqueue time for the remainder. The queue's
  encrypted data stays in place. No new activity index is saved. Local
  preferences retain acknowledgement time, retry timing, rejection state
  and cumulative expiry count. Workload counters reset with the process.
  Screenshot entries are stored separately so edit reads never decrypt them;
  timeline cache max 30 entries, roughly 2.5 MiB and 30 days. Saved daily cards also support bounded offline title/summary/app search and day/week review; missing days stay explicitly incomplete. Editing a saved server card uses the same encrypted 24-hour write queue. Pending edits are overlaid without changing the server snapshot; acknowledged fields update destination-bound saved copies without renewing their age. A read dispatched before an acknowledgment cannot replace that updated copy. Unsummarized local capture records are still shown honestly as local evidence, not fabricated AI cards. The phone also keeps
  recent app sessions and excerpts of captured text for its timeline, up to 30
  days or 48 MiB. No image is copied into that store or the timeline cache. An
  acknowledged upload removes the image-bearing queue entry. The owner can view
  image-consented captures still in the phone queue, including uploads awaiting retry.
  New phone-generated JPEG and WebP observations keep the original compressed
  bytes after a versioned JSON header inside **one** encrypted queue file.
  This also applies in quarantine. The upload reader restores the original
  Base64 field after checking the destination. The upload body limit still
  applies before packing. The queue byte cap and unmetered backlog threshold
  still use stored sizes, so more captures can fit before either threshold.
  Existing JSON entries remain readable. Older Android builds cannot read
  the new queue format and could discard those entries on downgrade.
  New queued images have an encrypted lookup record with the destination, app,
  time and observation ID. It counts toward the queue byte quota and follows the
  capture through quarantine and retry. Acknowledgement, clearing and expiry remove
  it. Pruning also removes orphaned lookup records. Playback rechecks the full
  record before decoding. For older images missing a lookup record, the
  screen's day reader and player share up to 512 verified metadata entries
  in memory. Keys include the destination scope and file reference. They
  contain no pixels or captured text. Opening another screen starts a new
  index. Matching a cached entry still requires a present file, valid age,
  matching time range and applicable card checks.
  An upload acknowledgement alone does not make a
  server replay readable. The phone uses only image IDs confirmed by the
  authenticated replay index for the current scope to request remote pixels.
  With the default-off offline replay switch enabled, an encrypted marker
  reserves one of 256 slots at capture time. Pending and quarantined pictures
  use the existing encrypted queue payload. On upload acknowledgement the
  phone checks the marker and the setting. If both permit retention, it
  writes a destination-scoped replay copy before removing the queue entry.
  A local image write that fails with an I/O error gets one more attempt
  after the phone rechecks the reservation and expiry. A persistent
  failure counts as a drop. The phone releases the acknowledged queue
  entry even on failure. It never repeats the upload to save a copy.
  Reservations and copies share the 24-hour limit from capture and the same slot cap.
  Clearing copies revokes outstanding reservations. The original WebP or JPEG
  bytes, app, capture time and observation ID share one authenticated record
  with a separately encrypted lookup header.
  The timeline uses a per-card presence hint. An authenticated phone timeline
  request with `X-PocketLog-Replay-Hints: 1` can also receive up to 256 exclusion
  digests across the day. Only a validated replay image within an explicitly
  linked card's time range and absent from its link set qualifies. A digest
  binds the card ID and the unlinked capture ID. It can only exclude a local match. It grants no access to an image. These hints
  share the destination-bound encrypted timeline cache and its limits, are
  omitted before truncating a large response and are stripped from phone
  journal exports. The Web client does not request them. Reading an image
  still requires matching its destination, time window and capture scope.
  Disabling local preview, clearing timeline copies, rejection of
  the device key or resetting the phone journal erases these copies. The local
  switch grants no server replay or model permission. Android task state
  can restore speed and up to 32 relative replay offsets keyed by a digest
  of the destination and range. For simultaneous captures an additional digest
  distinguishes the selected observation or legacy file suffix. These values
  contain no pictures, raw capture IDs or app names.
  For automatically regrouped periods Android holds one additional hint
  in process memory, outside saved task state. It contains a destination
  and journal day digest, an offset within the day, a digest of capture ID
  and app, and a fraction within the picture. Web can reference the last
  period bookmark and its app within the current page. Both require the
  new period's scoped list to contain the same identified capture, app
  and time before resuming it. A hint never authorizes reading a picture.
  With offline retention enabled, Android also keeps one encrypted resume
  point for a saved picture when leaving the player or putting it in the
  background. It binds the destination and range digest, relative offset,
  fraction within the picture and optional tie digest to the saved file
  and its expiry. The encrypted record includes the local archive filename
  and expires by the earlier of enqueue and capture time plus 24 hours.
  The filename on disk uses a digest of that file's name. Removal,
  eviction or clearing of the copy also removes the point. Reading
  the position never bypasses normal scope, consent and image checks.
  A queued or server-only picture is ineligible for a disk position.
  If a queued capture has a reservation or an existing copy, the current
  process can hold one pending position, its expiry and the digest of the
  expected archive name in memory. After acknowledgement, a write still
  requires offline retention, the matching archive on disk, no pending or
  rejected entry for the same file and an unexpired position. A newer
  request or clearing retained copies cancels the handoff. No position
  goes to the server or browser storage.
  A phone copy can use a server picture as a fallback only when its
  capture ID, capture time and app match that picture. For an older
  phone copy without an ID the confirmation offers local deletion only.
  An app and timestamp cannot authorize a remote deletion, even if the
  current index contains only one candidate. Pending deletes require a
  validated ID, are encrypted, scoped to the original destination and
  pruned after the 24-hour replay window. Automatic sync retries up to
  four per pass. Unaddressed older marks expire without a request. The system photo picker
  grants access to a user-selected photo or video for display only. PocketLog
  neither copies it to the journal nor uploads it. With explicit
  recording consent the phone can record before pairing. Those queued captures
  may upload to the first verified server; changing servers resets the queue.
  Expiry runs while the app/workers execute, not while powered off. Key loss can make local records
  unrecoverable; corrupt files are discarded with a visible drop count.
- Analysis-only raw context is private and retained on the server (text
  permanently; screenshots until the owner storage budget evicts the oldest), never
  readable/exportable by API. Context is sampled every 10 seconds and on app switches;
  screenshots are at most 4,096 px per edge, 8.5 MP and 300,000 bytes. Android
  prefers native-resolution lossless WebP and falls back to JPEG, reducing
  dimensions if needed.
  Independent per-image `replay_consent` can additionally create a separate private
  archive (the newest 256 images from the last 24 hours). An archive at capacity
  discards its oldest copy and does not reject the analysis upload. Only
  worker-decoded and re-encoded (or, for WebP, chunk-stripped) images
  become readable, with metadata stripped and a 300,000-byte image cap. Legacy
  uploads still produce 480 px / 24 KiB JPEGs. No implicit archive of old
  images. Replay requires owner/journal-device authentication, remains no-store,
  is excluded from ordinary exports and is erased with the journal.
  An open web player can reuse up to 24 MiB of compressed image responses in
  memory, plus a small window of decoded pictures. It does not write them to
  browser storage. Closing the player releases its references. While open, the
  player removes expired images using the browser clock and drops images removed
  by its own delete action or a refreshed index. A disconnected page cannot
  learn of remote deletion or session revocation until it reconnects.
  This is not OCR
  masking. Default-on local suspected-secret text checks reject the whole window
  before pixels, with false positives and no guarantee for secrets rendered only
  as pixels. Receipts
  retain payload hashes/IDs permanently for deduplication. Analyzed raw records are
  marked processed, not deleted. Budget enforcement runs each worker pass; a stopped
  worker delays screenshot eviction, and freed SQLite pages are reused rather than
  returned to the filesystem. The API never decodes
  images. Worker decoding bounds dimensions, pixel count, encoded bytes and allocation.
- Long-term compaction uses the minute between analysis runs. Each batch converts
  up to four analyzed screenshots older than a day to AVIF (libaom, 4:4:4, crf 26,
  about 41 % of the size at SSIM 0.984 on real captures). If the first batch saves
  space within 30 seconds, a second batch starts at the half-minute mark. The worker decodes the
  image with the usual bounds and gives a fixed FFmpeg command (no shell) only raw RGB
  pixels on stdin, so FFmpeg never parses an uploaded file; its AVIF output goes to a
  fresh `0700` scratch directory (the muxer cannot write to a pipe) that is removed as
  soon as the call returns. A call is killed after 30 s. A row is replaced only when the
  result is valid and at least 10 % smaller; unsuitable images are recorded and skipped,
  while an encoder that cannot start leaves them for a later pass. Uploads cannot claim
  the storage-only AVIF format. Model requests read an
  AVIF back through FFmpeg into a bounded 720 px JPEG that is validated before use.
- Uploaded lossless/lossy WebP replay images keep their image data: only the single
  `VP8 `/`VP8L` chunk is kept and every other chunk (EXIF, XMP, ICC, animation) is
  dropped, instead of re-encoding to a larger JPEG. Trade-off: the uploaded VP8/VP8L
  bitstream itself now reaches the owner's browser and phone decoders unchanged, so
  re-encoding no longer shields them from a malicious image crafted by a holder of a
  journal device key.
- Optional model requests require server configuration and the owner's
  provider-bound automatic switch (legacy per-observation consent bound to the
  current provider is still honored). Cleaned card titles are also sent for topic
  labels while the switch is on.
  Text/images are untrusted evidence; no tools, browsing, shell or API owner token
  are provided to a model. Output schema/length/categories are validated; user
  corrections win. No emotions are inferred. The worker has DB access and any
  explicitly mounted provider key; process separation is not a sandbox against a
  compromised host or decoder. Saving any model setting rotates its identity and
  turns the automatic switch off until the owner re-enables it; turning it off
  invalidates jobs and discards in-flight results. No provider-side deletion is implemented.
- Experimental video input is off by default and requires explicit owner approval
  before the operator enables it. It sends the usable screenshots from the batch
  to the already-configured provider instead of sampling six. The worker runs a
  fixed FFmpeg command without a shell, consuming only worker-encoded frames via
  stdin; its bounded MP4 stays in memory and is never written to the journal.
  The provider may retain its received copy according to its own policy.
- Pausing/removing allowlists or revoking consent clears pending local context,
  not already transmitted server/provider copies. Owner deletion invalidates jobs
  and in-flight results, but cannot retract requests already sent to a model. The
  Android delete action first disables capture and clears local queue/cache.
  Shared server pause rejects new captures and clears unanalyzed server context
  (analyzed journal history is retained);
  phones apply it on the existing sync cadence and clear queued capture data.
  Offline phones, including a failed private-server connection, use their last known state until reconnection, not instant remote
  control. A 401 during sync stops capture, revokes local recording and
  replay grants, and clears collected uploads and saved replay. The existing
  periodic worker can revalidate the same key through the collection control
  endpoint, subject to network and backoff rules. Only a valid response
  clears the rejection. It never restores consent or removed data. Explicit
  edits still in the queue retain their original deadline.
  Transient control-read failures and server backoff preserve the normal local
  UsageStats cadence under existing consent/pause and encrypted queue bounds;
  no uploads occur on those paths. Confirmed authentication failure still stops
  capture, and confirmed pause clears queued capture. Retention is not extended.
  Failed server deletion must be retried; other installations can still upload
  with the shared owner token. Rotate/revoke that token when necessary.
- In-app updates (release builds only, at most every 12 h or on request) contact only
  `api.github.com` and GitHub's download hosts over HTTPS (redirects are followed only to GitHub
  hosts, 150 MB cap), send no journal data or credentials, refuse a release without a SHA-256
  digest, verify the APK before installing through `PackageInstaller`, and rely on Android's
  same-signing-key rule; release notes are shown as plain text.
- Raw screen content never belongs in logs or infovore. Daily exports contain
  private derived content and are outside app encryption/retention after export.
- Dependency auditing is a development check, not proof of safety. SQLite/native
  libraries and transitive dependencies remain within the supply-chain boundary.

## Required acceptance checks before routine personal use

Physical-device pairing and revocation verification; physical-device verification of consent, exclusions,
AndroidKeyStore and Doze; full-day battery benchmarks; backup+restore and import;
independent capture/worker threat review; and private integration scopes. Automated
queue, retention, deletion-race and model/decoder tests do not replace these checks.
See [port coverage](INFOVORE_PORT.md) and the roadmap.

## Browser, workspace and BYO AI configuration

The same-origin browser UI uses random, hashed, in-memory sessions (eight hours,
32 maximum), Secure/HttpOnly/SameSite=Strict host cookies, no CORS and a required
non-simple header on browser writes. Browser login also requires this header;
cross-site Fetch Metadata is rejected. No owner token in URLs or browser storage.
Session state is lost on restart, and owner-token rotation requires recreating the
service. The owner token still grants all journal capabilities. Use a trusted
HTTPS origin; a non-TLS remote site cannot use the secure session cookie.

CSP restricts page scripts/styles/images/connections to the same origin and
disallows framing, external base URLs and external form targets. User/model
content is inserted as text, never interpreted as HTML, Markdown, links or tools.
The public shell contains no journal. Authenticated responses remain no-store.

BYO settings use a separate volume, directory 0700/file 0600 with atomic rename.
Keys are plaintext to the host administrator, outside SQLite and exports, never
read back by the API. Endpoint changes do not reuse a previous key; model changes
on the same endpoint may retain it. Gemini names the model inside its path, so there
the parsed origin and the path before the model have to match. Tombstones disable legacy env fallback. A
failed/ambiguous save should be followed by a redacted settings read; filesystem
rename and SQLite commit are not a single cross-resource transaction. Provider
identity checks prevent old consent from authorizing a new configuration even
if the database commit fails. An already sent request cannot be recalled.

Chat requires consent on every request for the current provider identity. It
sends at most 100 derived activity cards/24,000 bytes of evidence and a 1,000-char
question, with no raw observations, images, reflections or check-ins. Optional
conversation/request IDs persist 500 pairs across 100 conversations for 30 days,
with at most six pairs/6,000 characters of same-provider dialogue per call. No
past dialogue is sent after provider identity changes. Completed request IDs replay
the saved answer without another model call. Model calls use an 8-second
request limit, a 64 KiB response bound and one concurrent explicit test/chat call.
Deletion/provider epoch changes invalidate in-flight answers.

Explicit model connection tests require the confirmed saved provider identity and
use that same loaded configuration. Changed identities are rejected before test
networking; clients require another confirmation after refreshing settings. Only
fixed synthetic text is sent, with no journal evidence. A request already sent to
the approved provider cannot be recalled. New clients check the advertised bound
probe capability before testing against older servers.

Shared onboarding is not collection consent. User-started focus, review and agent
summary records have quotas and 30-day retention and participate in journal
deletion. Agent files are chosen explicitly and parsed locally before per-turn approval.
Only selected text is uploaded; tool outputs, thinking, attachments and path/env
metadata are not imported. Sessions have revision/size/count/retention bounds and
are excluded from all model evidence. No desktop session tree is scanned, no shell
command executes, and no agent session path is opened.

Separate provider-bound brief scheduling consent is default off. It sends only
bounded derived cards, at most two periods/pass with three durable attempts each.
IANA timezone/DST determines completed periods. Provider changes stop the old
schedule; journal deletion disables it and invalidates in-flight results. Owner
configuration survives deletion, while all conversations, briefs, focus timers,
agent sessions and replay images are erased. Scheduled outputs are plain text,
never executable tools/HTML.
