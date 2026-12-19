# Android sync workload and battery checks

## Local measurements

Open **同步診斷 → 本次執行統計**. Seven in-memory numbers reset on process
restart or local clear. They have no event history, identifiers, file names,
request content, persistence or telemetry. Opening the page can itself add reads.

| Counter | Scope |
| --- | --- |
| Workers | Entries to JournalWorker, including stale work later skipped. Android may dispatch several jobs while already awake. |
| Batches | Nonempty queue batches read, including manual uploads and retried batches. Acknowledgement is tracked separately. |
| Retries | WorkManager Result.retry returns. A new delayed job is a separate worker start when it runs. |
| Requests | PocketLogApi HTTP attempts across the app, including browsing, control reads, capability checks and fallback. |
| Reads, writes | Successful private file decryptions and completed AtomicFile writes. Directory scans, metadata, deletes, system caches and preference writes are outside these counters. |
| Peak pending bytes | Largest size of pending payloads and their encrypted lookup files observed after pruning or on the diagnostic screen since reset. Quarantine and replay copies are separate. |

## Repeat the JVM comparison

Run from the repository root with the [Android development environment](../DEVELOPMENT.md).
The test uses a temporary directory and an ephemeral IPv4 loopback port.
It does not install an APK or use an existing journal.

```sh
flock "/tmp/observe-overnight-build-$UID.lock" ./android/gradlew -p android \
  --no-daemon --max-workers=2 -Dorg.gradle.parallel=false \
  :app:testDebugUnitTest --tests 'tw.skyhong.pocketlog.SyncWork*' --rerun
grep SYNC_REPLAY android/app/build/test-results/testDebugUnitTest/TEST-tw.skyhong.pocketlog.SyncWorkReplayTest.xml
```

The test replays the scheduling policy of base `a26074c` and the candidate
against the same JournalQueue and PocketLogApi. It models only one-time worker
dispatches with ideal constraint delivery and a fake clock. It measures HTTP
attempts and synthetic temporary file operations directly. The files contain
synthetic queue envelopes without Android Keystore overhead. The table records
the JVM run on 2026-12-20.

| Scenario | Workers | Batches | Result.retry | Deferred | HTTP | Reads | Writes | Peak bytes |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Empty × 6, base | 12 | 0 | 0 | 0 | 12 | 0 | 0 | 0 |
| Empty × 6, candidate | 6 | 0 | 0 | 0 | 6 | 0 | 0 | 0 |
| Reconnect, base | 8 | 3 | 6 | 0 | 68 | 65 | 65 | 13,770 |
| Reconnect, candidate | 2 | 3 | 0 | 1 | 67 | 65 | 65 | 13,770 |

- Empty queue, charging and unmetered. Six refreshes occur after the preceding
  work finishes. The base enqueues general and charger jobs even with no
  captures. The candidate retains one immediate control check per refresh.
- After reconnect, 65 queued synthetic requests, unmetered, charging restriction
  off. The first control read gets HTTP 429 with Retry-After of 240 seconds.
  Two independently named jobs used to retry after one, two and four minutes
  cumulatively, with the backoff check suppressing early HTTP attempts. The
  candidate shares the general job and defers once to minute four. All 65
  requests reach the fixture and the queue empties in both runs.
- The 15-minute periodic job is unchanged in frequency and excluded from this
  replay. Real dispatch may be later under Doze or OS limits. A new long
  server delay replaces an obsolete timer. A running delayed job can queue
  its successor at the new deadline without exponential retries.
  Explicit quarantine retry during a long wait reuses
  the same delayed work name. Reopening the app keeps the existing timer.
  A new app capture still arms upload work at most once per five elapsed minutes.
  Charging, metering, the strict >256 MiB exception, consent and pause rules
  still apply. The sampling cadence remains ten seconds plus app switches.

## Full-day physical protocol, outstanding

Follow the [battery protocol](../INFOVORE_PORT.md) on a dedicated, disposable
physical Android test phone. Use only the sandbox package
`tw.skyhong.pocketlog.sandbox`, a synthetic fixture and an isolated service
with a disposable journal device key valid throughout the run. Keep automatic
AI off. Leave owner apps, devices, accounts, notifications and grants untouched.
Use the [device workflow](../DEVELOPMENT.md) for every UI operation, including
releasing the test driver's own automation helper during capture. Obtain explicit
authorization for lab permissions and reset of lab battery statistics. Never
reset a shared phone's statistics. Keep raw reports private and outside Git.

1. Choose and record the acceptable incremental energy and sync-latency
   budgets before the comparison. Record device model, Android build, battery
   health, APK SHA-256, server revision, network type and signal, ambient
   temperature, display brightness and timeout. Match these, the starting
   charge, time zone, test schedule and Android battery optimization settings
   across runs. Keep USB power disconnected for the full measured period.
2. For each version (base and candidate), use separate matched runs of **at
   least 24 hours each** with recording off, usage metadata only, then usage
   plus continuous text and screenshots for the no-network fixture only.
   Start each trial with an empty pending queue and isolated fixture journal.
   Verify consent, actual service binding, an allowed capture and the editable
   exclusion before starting the context trial. Leave local and server replay off
   in the primary comparison. Repeat paired trials with local replay enabled
   separately if measuring its overhead.
3. On the dedicated lab phone, start private battery attribution using
   `adb -s "$LAB_SERIAL" shell dumpsys batterystats --reset` over an authorized
   wireless debugging link, then disconnect debugging. Record time and battery
   charge. Avoid any simulated unplug, forced Doze, debugger, polling,
   screenshotting or continuous device inspection.
4. Use an identical workload on all days. For example, start at 08:00,
   show the read-only fixture for ten minutes each hour through 19:00,
   switch out and back once at minute five, then lock between windows.
   Keep the device stationary and locked overnight for natural idle.
   Use the same unmetered test network, interrupt only the test service
   between 12:00 and 13:00, then restore it. Keep charging-only uploads on.
   Record deviations, real idle time, low-battery events and failed captures.
   Mark gaps without an active service as missing coverage.
5. At the end of the unplugged interval, record remaining charge and elapsed
   time before reconnecting power. Save package attribution privately using
   `adb -s "$LAB_SERIAL" shell dumpsys batterystats tw.skyhong.pocketlog.sandbox`.
   Record attributed mAh, screen-on time, wakeup alarms, jobs, wakelock time
   and network bytes. Record queue and cache sizes, peak pending bytes,
   capture attempts, failures, accepted counts and timeline delay where
   observable. Label any unavailable metric or process reset explicitly.
   Compare device totals and app attribution against the matched disabled
   run and base. Check that sampling coverage and accepted activity counts
   are comparable before interpreting energy differences.
6. Separately reconnect the charger on the test network, time automatic
   drain, verify ACKs and one timeline entry per synthetic activity, and
   record quarantine, expiry and drops. Repeat interrupted trials. A short
   JVM replay, emulator run or six-hour observation cannot establish
   full-day battery acceptance.

For a separate failure trial, return 401 from the isolated collection endpoint
for 24 hours with a disposable key. Count periodic checks and battery usage
against a paired idle run. Confirm that immediate work does not keep probing,
the phone stays opted out and expired edits never return when access resumes.
Keep this trial separate from the normal recording comparison.
