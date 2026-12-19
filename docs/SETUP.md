# First time here?

PocketLog has two parts: your private website stores and reviews the journal;
the Android app can optionally collect phone activity. Start on the website.
AI and automatic recording have separate consent. Manual mood entry is removed.
After entering a journal device key on Android, press「驗證並連線」. Back on the
website,「重新檢查連線」shows whether an active journal key has ever passed
verification. This is separate from first activity arrival and phone recording
permissions; an offline phone or delayed Android sync may still have a past
verification timestamp.

1. The person who deployed the server holds its **owner key**, which is the
   website password. The initializer creates it in `.secrets/owner_token` for
   development or `.secrets/production_owner_token` for production. Open that
   file privately on the server; never add its contents to a URL or screenshot.
   If someone else deployed it, ask them for private access. Device keys cannot
   sign into the owner website, and this single-owner service has no public signup.
2. Open your server's trusted HTTPS address and sign in. Complete the welcome
   steps, choose your goals, and leave AI off until you want it.
3. In website Settings, issue a **journal device key** for the phone. Install
   the APK and enter the same HTTPS address plus this device key. Keep the owner
   key for recovery instead of sharing it across phones.
4. Enable phone recording only if desired, granting
   its separate Android permissions. Check the first activity after sync; Android
   background scheduling can delay it. The browser does not collect phone activity.

On the deployment machine, `./scripts/setup-status.sh production` checks local
readiness and prints next steps without reading or revealing your key. Use
`development` for the default Compose instance. Details follow below.

# Run the development server

Prerequisites: Docker Compose, OpenSSL, and a way for your phone to reach the server
privately: a VPN / private network (Tailscale, Headscale, ZeroTier, WireGuard, NetBird, a home
LAN…) and, ideally, a trusted HTTPS reverse proxy (Caddy, nginx, Tailscale Serve…). One instance currently belongs to **one person**. This is not a
multi-user hosted service and should stay behind your private network/ACLs.

```sh
./scripts/init-secret.sh
docker compose up --build -d
curl --fail http://127.0.0.1:18748/healthz
```

Expose loopback port 18748 through your HTTPS proxy, or publish it only on your VPN/private
network address. The Android client accepts trusted HTTPS anywhere and plain HTTP only for
private-network addresses (see [private network without HTTPS](#private-network-without-https)).
Do not publish the HTTP port to the internet. The token is in `.secrets/owner_token` (not printed by
initialization). Transfer it to the app through a private channel; never a URL,
public QR code, screenshot, log, or Git commit. QR/device pairing is future work.
The secret's parent directory is mode 0700; the bind-mounted file is readable by
the container's non-root UID. Protect copies of this directory just like the DB.

The default server does not call any AI provider. No captures or existing journal
records are copied during setup. Stop with `docker compose down`; this preserves
the journal volume. `docker compose down -v` permanently removes that volume.

## Private network without HTTPS

Some VPNs (ZeroTier, plain WireGuard, a LAN) give you a private address but no certificate
your phone trusts. PocketLog then works over plain HTTP **only on private addresses**:
loopback, 10.x, 172.16–31.x, 192.168.x, 100.64–127.x (CGNAT ranges used by Tailscale,
Headscale and others), IPv6 unique-local/link-local, and local names (`*.local`, `*.lan`,
`*.internal`, `*.home.arpa`, single-label names). The VPN must provide the encryption.

1. Publish the API on the private address, e.g. `ports: ["10.147.17.5:18748:8080"]` (never
   `0.0.0.0` on a machine with a public interface).
2. Set `POCKETLOG_PRIVATE_HTTP=true` on the API service so the website's login cookie works
   over plain HTTP (browsers refuse `Secure` cookies there).
3. In the app use `http://10.147.17.5:18748`; it shows a reminder that the connection relies on
   your VPN. Public `http://` addresses are always refused.

## AI providers and self-hosted proxies

設定 › AI offers OpenAI, Anthropic, Google Gemini, OpenRouter, DeepSeek and 自訂. 自訂
takes any OpenAI-compatible base URL, such as a CLIProxyAPI, LiteLLM, one-api, vLLM or Ollama
instance (`http://127.0.0.1:8317/v1`, `http://cliproxyapi:8317/v1`, `http://192.168.1.20:11434/v1`).
`/chat/completions` is appended for you, the key may be left empty if the proxy needs none,
and 載入模型清單 reads the proxy's `/models`. Plain HTTP is accepted only for the private
addresses listed above; anything else must be HTTPS. When the API runs in Docker,
`127.0.0.1` means the container itself: use the proxy's service name on a shared Compose
network, `host.docker.internal` (with `extra_hosts: ["host.docker.internal:host-gateway"]`), or
the host's LAN/VPN address.

## Personal production instance

This runs the current development implementation as a persistent single-owner
service with API and worker. Capture remains off until enabled on Android, and
no model provider is configured by default. Use separately issued device keys for Android; physical-device acceptance remains required. See
[security boundaries](SECURITY.md) for the remaining acceptance work.

```sh
./scripts/init-secret.sh production
docker compose -f compose.yaml -f compose.production.yaml up --build -d
curl --fail http://127.0.0.1:18748/healthz
tailscale serve --bg --https=12446 http://127.0.0.1:18748
```

The `tailscale serve` line is one example of private HTTPS; any VPN plus HTTPS proxy works
(Caddy with a certificate your phone trusts, Headscale with MagicDNS certificates, etc.).
Choose an unused Tailscale HTTPS port. In the app, use
`https://YOUR-MACHINE.YOUR-TAILNET.ts.net:12446` and the token stored in
`.secrets/production_owner_token`. Keep the token out of URLs, public files and
Git. This is Tailscale Serve (tailnet access only), not Funnel.

The production Compose project is `pocketlog-production`; its journal volume
and token are separate from the default development project. Both configurations
use loopback port 18748, so do not run them simultaneously without changing a
binding. The service restarts automatically after host reboot via Docker's
`unless-stopped` policy; Tailscale's `--bg` configuration persists too.

Use the same two `-f` options for future updates, status, restart and shutdown.
Never add `-v` to a production shutdown. SQLite is not application-encrypted;
host encryption and independently protected, tested backups remain the owner's
deployment responsibilities.


## Enable phone recording

Install the new APK over the existing app to retain its Keystore connection.
Open **紀錄、排除與同步設定**, consent to app usage recording, and grant Android's
Usage Access permission. Only activity after consent is eligible; no infovore
history is imported. The collector runs at most once per 15 minutes when work is
scheduled. Android controls actual timing, especially under Doze.

For context, choose a small app allowlist. In Android Settings →「排除與允許清單」,
「從已安裝 app 選擇」searches launcher app names or full package names without
granting broad package visibility. Selections survive searches; Cancel discards
the temporary edits.「填入清單」only fills the form; press「儲存清單」to apply it.
Manually entered packages outside the launcher list are preserved. Then read
and accept the separate context notice, then enable the PocketLog Accessibility
service in Android settings. Thumbnail capture has an additional opt-in; model
processing is the owner's automatic-summary switch in AI settings. Context is
captured every 10 seconds and on app switches while an allowed app is in front. Exclusions take precedence over allowlists; Settings, Support
and capture diagnostics warn when consent is on but no allowed app is eligible.
The eligible count is a package-rule check, not proof of permissions or successful
capture. Built-in sensitive-app matching is incomplete: explicitly exclude your
sensitive apps even if their package names do not look financial or private.
10-second and image capture are not battery-validated until a full-day device run is recorded.
Do not enable banking, authentication or private messaging apps just to increase
coverage. Review [capture limits](INFOVORE_PORT.md) and [analysis setup](ANALYSIS.md).

The default networking policy is unmetered only, not necessarily Wi-Fi. You can
explicitly permit metered mobile data. Queues hold at most 1 GiB / 32,768 records.
Automatic sync reads up to 32 requests per batch for up to 45 seconds per pass.
Screen context expires after 72 hours and other writes after 24 hours. Quarantine
and manual retry never restart these clocks.

### Why is an hour missing?

Open **同步診斷** from 時間軸 or 設定. Refresh the snapshot with the top-right
button. It works offline. The phone groups requests by hour using the same
04:00 day boundary as the timeline. One activity batch may cover multiple
hours. The total counts each request once. Edits and unknown times use queue
time. A pending item can already be present on the server if its reply was lost.
The last success is a confirmed write since upgrading or clearing local data.
Empty control checks do not count.

- Network, charging and retry delays can resolve automatically. Android controls
  actual dispatch, especially in Doze. The time shown is the earliest allowed
  retry. A new network, the end of backoff or plugging in may be needed together.
- A rejected key stops recording. If the rejection was temporary, the phone
  checks the same key on its regular 15-minute schedule, subject to Android
  delays, network policy and backoff. Successful validation lets retained
  edits upload again. Recording still requires new consent. For an expired
  or revoked key, check the connection guidance before replacing it.
  Replacing the connection clears local pending writes.
- A pause clears unsent collected activity. Explicit journal edits can still upload.
- Rejected requests stay isolated. After resolving the cause, use the confirmation
  in diagnostics to return them to normal scheduling. Retrying an older card
  correction can overwrite a later edit. Deletion remains in settings.
- Expired items will not retry. The expired count starts at this upgrade and
  excludes other drops. Saved replay copies are already uploaded and never
  increase the pending count.

Changing servers requires the local-clear action, which stops capture and discards
pending uploads/cache before entering another endpoint/token.

## Update and verify

Back up the SQLite database using SQLite's online backup API into protected,
encrypted storage before an upgrade; do not copy a live database file without its
WAL. Keep backups outside Git/APK shares. Run the Rust and Android checks and
`python3 scripts/smoke-private.py` against a freshly built
`pocketlog:implementation-check` image. The smoke test creates/removes its own
random Docker volume and credentials, never the production volume.

Update production using the existing Compose project and volume. The schema adds
tables/indexes without rewriting existing activities/check-ins. Verify health,
authenticated timeline/status, original record counts and both services afterward.
When reusing a local image tag, keep a rollback tag and explicitly recreate both
containers; a successful `up` reporting `Running` is not proof of a new image:

```sh
docker image tag pocketlog:production pocketlog:rollback-before-upgrade
docker image inspect pocketlog:validated-candidate --format '{{.Id}}'
docker image tag pocketlog:validated-candidate pocketlog:production
docker compose -f compose.yaml -f compose.production.yaml up -d --no-build --force-recreate
docker inspect pocketlog-production-server-1 pocketlog-production-worker-1 \
  --format '{{.Name}} {{.State.Status}} {{.Image}}'
```

Use the actual tested candidate tag. Both running image IDs must match that
candidate; otherwise the upgrade is incomplete. Verify `/healthz`, unauthenticated
journal rejection, authenticated status/timeline, database integrity and preserved
table counts through the existing private HTTPS origin. Preserve the project,
volumes, owner key and model configuration. Rollback uses the saved image tag and
the same recreate command, subject to schema compatibility; never use `down -v`.

Check `GET /v1/status` on each image eligible to serve Android uploads. Images
that advertise `observation_gzip` accept requests from v0.4.44 clients that have
already cached that capability. An older image without gzip support can return
HTTP 400 to those clients. Keep a gzip-capable rollback image while v0.4.44 clients
are in use. In v0.4.45, Android extends its plain-JSON retry for the same observation
to HTTP 400 as well as HTTP 415. The container checks exercise both rollback targets
with a disposable journal and verify that replay keeps one receipt per observation.

The worker receives no owner-token secret. Do not enable a provider by merely
adding a key; the owner must turn on 自動摘要 for the saved provider. The upgrade
adds `processed`/`jpeg_bytes` observation columns and stops 30-day journal and
24-hour raw deletion; screenshots are then bounded by the 10 GiB default storage
budget (Settings → 資料). No new production token is needed.

## Updating the app

Release builds of the Android app update themselves from this repository's GitHub releases.
Pushing a version tag (`git tag v0.5.0 && git push origin v0.5.0`) runs
`.github/workflows/release.yml`, which builds a signed release APK and publishes
`PocketLog-<version>-<versionCode>.apk` plus its `.sha256` file. Bump `versionCode` in
`android/app/build.gradle.kts` for every release; the app only offers a higher versionCode.

Before the first tag, create a release keystore once and keep it (and its passwords) safe outside
the repository, for example:

```sh
keytool -genkeypair -v -keystore pocketlog-release.jks -alias pocketlog -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 pocketlog-release.jks   # value for POCKETLOG_KEYSTORE_BASE64
```

Then add these repository secrets (Settings → Secrets and variables → Actions):
`POCKETLOG_KEYSTORE_BASE64`, `POCKETLOG_KEYSTORE_PASSWORD`, `POCKETLOG_KEY_ALIAS` and
`POCKETLOG_KEY_PASSWORD`. Without them the workflow fails instead of publishing an unsigned APK.
Local `assembleRelease` without these environment variables produces an unsigned APK.

On the phone, 設定 › 說明 › 檢查更新 shows the installed version; 自動檢查更新 (on by default)
checks at most every 12 hours when the app opens. The app downloads the APK only from GitHub over
HTTPS, verifies its SHA-256 and hands it to Android's installer, which asks you to confirm (and the
first time, to allow installs from PocketLog). Android only accepts an update signed with the same
key as the installed app: an installation signed with a different key (for example a debug build
or a build from another machine) must be uninstalled and reinstalled once from the release APK.
Sandbox and debug builds never check for updates.

## Private website and bring your own AI

Open the same trusted HTTPS origin used by Android. Sign in with the owner token;
it becomes a Secure/HttpOnly eight-hour session cookie, never a query parameter
or localStorage value. The public shell has no journal. Restart logs browsers out.
Complete onboarding in either client; the other reads its shared completion,
goals and category settings. Each phone still needs its own OS permissions and
separate capture/image consent. Browser use does not start screen capture.

The base Compose config mounts `ai_settings:/config` writable for the API and
read-only for the worker, setting `POCKETLOG_AI_CONFIG_DIR=/config` on both.
Configure an OpenAI-compatible, native Anthropic Messages or Gemini generateContent endpoint/model via Settings.
Use the synthetic test, then turn on 自動摘要 for that provider to summarize
phone context and label topic keywords automatically. Local models are addressed from the server/container network, not the
phone; verified HTTPS or literal loopback HTTP only. No CLI model process executes. See [analysis](ANALYSIS.md).

Back up both private volumes on encrypted storage. The config volume contains the
plaintext provider key (directory0700/file0600); do not publish it or include it in
source archives. Journal deletion preserves workspace/provider setup; disable AI
separately to remove its key. Neither operation can remove copied exports/backups
or requests already delivered to an AI provider.


For a phone, sign into the website with the owner token, open Settings → device
keys, and issue a **journal** credential with a short expiry. Enter that credential
in Android instead of sharing the owner token across installations. Device keys
cannot log into the owner website or manage credentials. A collector credential
is for bounded upload tools and cannot display a journal. Revocation is immediate
for new server requests; Android stops capture when sync discovers invalid auth.
Keep the owner token as recovery; rotating it invalidates all device keys on restart.

Daily/weekly AI briefs and background schedules have separate consent. Configure
IANA timezone and time (04:00–23:59); confirm ongoing derived-card transmission and
possible costs. Changing model configuration requires renewed schedule consent.
No schedule is enabled during upgrade. Deleting the journal disables it.

Short-term screenshot replay requires its own Android opt-in in addition to image
capture. Analysis-only images are never made readable retroactively. At most 256
worker-sanitized thumbnails are kept for 24 hours and can be individually deleted.
Privacy Shield conservatively skips visible text with suspected secrets before
pixels; it is not OCR pixel redaction and does not replace exclusions/allowlists.
