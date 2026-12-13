# PocketLog interface guidelines

PocketLog is a private activity journal. Keep the original pocket-and-phone mark.
Use the sunrise landscape for the recorded duration, with the text on the light
side. At large text sizes, give the duration the full width. The two implementations
use the same original artwork in SVG and WebP.

- Both clients have three destinations, 時間軸, 回顧 and 設定
  ([product scope](ux/SIMPLIFIED_IA.md)). Android uses platform controls. Desktop
  web uses a left navigation rail and a reading column. At 1100 px and above,
  the summary and activity inspector share a second column so opening a card
  preserves the width of the list. Phones have a three-item bottom bar.
- A day begins at 04:00 in each client's system timezone. Keep this visible.
  The list is chronological. Its markers show category and order, with no time
  scale. Use the schedule for proportional intervals. Keep true start and end
  times and never fill unrecorded gaps. Overlaps remain selectable.
- Use warm paper (#f8f7f2), panels (#fffefa), green actions (#31634f) and dark
  text (#243930). Accompany category colors with names. Keep total duration
  independent of category filtering. Offer the breakdown on demand. In reviews,
  put recorded data before AI actions. See the [0.4.50 design review](ux/timeline-review/dawn/README.md).
- The web uses self-hosted Noto Sans + Noto Sans TC, with
  real lowercase and regular 400 weight for the wordmark and primary headings.
  Use 26–30 px page titles, 16–21 px section titles and 14–16 px body text.
  Native Android uses the same paper palette and retains platform typography.
  Hour labels and metadata may be smaller in dense timelines. Labels,
  keyboard focus indicators and an accessible activity list matter more than icons.
- Onboarding has at most three skippable steps: the promise and what is / is never
  captured, connecting your AI, then connecting the phone. Share completion/settings
  across clients. Ask for OS access at the point where the phone needs it;
  completing product onboarding never means consenting to capture.
- Put the exact provider/model and outgoing data scope before AI consent. Saving
  credentials, testing synthetic text, future-capture consent and a one-off 問 AI
  request are separate actions (the website's 測試並儲存 saves first, then sends only
  the fixed test text, and says so beside the button). Distinguish model output, excerpts and user edits.
- Empty, offline, truncated, loading and failed states must be real states, with
  recovery actions. Do not display demo journals in an owner's production account.
- Treat each asynchronous read/write as belonging to its initiating page, dialog,
  selected data and submitted draft. Closing or replacing that context must prevent
  old responses from closing new editors, overwriting newer typing or expiring a
  newer UI. A successful save must distinguish submitted values from later edits.
- Arrival of new activity should preserve the current reading snapshot and offer
  an explicit reload. Foreground update checks must be bounded, stop while hidden
  and avoid interrupting editing. This is a display read, not capture or AI consent.
- Private exports and deletion need clear, specific confirmation. Keep routine
  reading/editing smooth. Never expose configuration paths or technical credentials
  in ordinary timeline cards. Never add analytics to measure UI use.

Current visual polish and native accessibility still need real-device review; the
native hourly canvas has equivalent editable text cards for accessibility. The
website respects reduced-motion preferences and has no autoplay/remote resources.

Canonical logo source: `docs/assets/logo.svg`. Regenerate web, documentation and
Android brand assets with `uv run --with pillow --with cairosvg --with fonttools
--with brotli scripts/generate-icons.py`. Documentation wordmarks outline the
selected Noto Sans 400 glyphs so the font does not depend on the viewer's system.
Activity category colors remain distinct and user-editable; red still identifies
destructive actions rather than serving as a brand accent.

### Timeline presentation

Both clients start with a chronological list. The web keeps the selected view
while navigating and resizing in the same tab. In the schedule the left color
strip shows actual recorded time. Short events reserve space for text and
dense groups open the list. Show overlapping time deducted from the total
even when the breakdown is closed. Keep the full category allocation available
inside the breakdown.

Keep the current phone status separate from historical totals. On large text,
place the play controls near the frame, keep clock values whole and offer
a jump to the first activity. Use one shared horizontal scale across the seven tappable weekly rows on Android and Web. Keep partially loaded and missing days distinct.
