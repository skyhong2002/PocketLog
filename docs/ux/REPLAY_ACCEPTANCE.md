# Replay acceptance checklist for 0.4.52

The Android tests use a sandbox with synthetic captures. The Web tests use a
mock server in Chromium. The [test history](ACCEPTANCE.md#current-behavior-in-0452)
includes earlier builds and measurements. The linked screenshots predate the
0.4.52 timeline integration. Jump buttons show playback seconds only. The capture
time they lead to is in the tooltip and accessible description.

## What a viewer can verify

| Try this | Expected result | Evidence |
| --- | --- | --- |
| Open a 15–30 minute period without a server response | One tap starts the first eligible phone picture in the card. A queued picture contributes to the small pending count. A later list preserves the current picture when it still belongs to the period. The offline day summary offers 設定離線回放 even while phone pictures are available. | [Card](screenshots/android-period-player-051.png) · [List refresh](ACCEPTANCE.md#offline-playback-and-list-refresh) |
| Open a period with a stalled first read and many missing files | Both views reached picture 49 of 64 automatically with immediate failures. Slow reads or a longer gap can still require 跳至. | [Bounded recovery](ACCEPTANCE.md#opening-a-period-with-many-unreadable-pictures) |
| Check what will play offline | Closed cards keep pictures private. On a single-app visit, local activity can guide a check for a missing minute away from the middle. The [bounded check](ACCEPTANCE.md#finding-a-break-away-from-the-middle-of-a-visit) can still miss gaps. An entirely unreadable list offers retry on the closed card. | [Offline card](screenshots/android-offline-card.png) · [Failed reads](ACCEPTANCE.md#when-an-offline-card-cannot-read-any-pictures) |
| Drag on the picture, slide up to fine-tune and zoom | Dragging seeks at normal size. A zoomed picture pans. The slider still seeks. Playback duration is labelled separately from capture-time jump destinations. Capture times appear during a drag or with keyboard focus. Triangles mark intervals of at least a minute. | [Android](screenshots/android-replay-player-051.png) · [Web](screenshots/web-period-player-051.png) · [Android gap](screenshots/android-replay-gaps.png) · [Web gaps](screenshots/web-replay-gaps.png) |
| Pause, change speed and enter full screen | The same picture stays selected. Slow reading holds each for two seconds. Landscape puts controls beside the picture. | [Android landscape](screenshots/android-landscape-051.png) · [Web landscape](screenshots/web-landscape-051.png) · [Slow reading](screenshots/web-reading-051.png) |
| Close while the final picture is loading | The card names the requested minute without claiming a watched percentage. Reopening starts at that picture. A displayed end clears the position. | [End seek](ACCEPTANCE.md#seeking-to-the-end-before-the-last-picture-loads) |

## Boundaries

- Pending captures expire within 72 hours and share the encrypted queue quota.
  After upload, only an opted-in reservation can retain a phone copy. The 256
  slots include reservations and expire within 24 hours. At ten-second intervals
  they cover about 43 minutes. App switches can shorten that span.
- Android keeps one encrypted position tied to a saved picture. Other positions
  can survive in task or process memory. Web needs an authorized server list
  and forgets positions on reload. See the [retention rules](../SECURITY.md).
- **Before downgrading, finish uploads.** An older build can discard queued
  pictures saved in the new format. [Storage evidence](ACCEPTANCE.md#queued-picture-storage)

The [Android 16 startup test](ACCEPTANCE.md#playback-duration-labels-and-retention-shortcut)
measured 333–418 ms from injected tap release to frame submission
with 121 pending pictures and no saved copies or server connection.
The new queue and encrypted indexes added 47,091 bytes to 16,536,179
bytes of synthetic compressed images.

## Evidence still needed

Earlier [Pixel 7 trials](ACCEPTANCE.md#offline-startup-from-touch-to-frame-submission)
measured 181–218 ms from injected tap release to frame submission. The current
build still needs physical touch, cold reads after reboot, cellular latency,
battery measurements and human listening with TalkBack and Safari VoiceOver.
Earlier intermittent emulator failures include lost window focus and a
zero-sized canvas. Their causes remain open.
