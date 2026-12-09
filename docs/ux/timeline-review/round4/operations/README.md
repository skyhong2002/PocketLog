# Runtime regressions on the current implementation

Synthetic mutation states supplement the same ten review groups. The canonical
fixture is regenerated before the main after captures; edited dev databases and
raw driver logs are retained in the task scratch directory, not production.

- Android offline saved-card edit: cardY1407→1407, input focus retained.
- Editing the53rd loaded search card:1648→1648, focus retained, all53 results remain.
- Wi-Fi off/mobile data on, upload still restricted to Wi-Fi: query for a newly
  corrected title finds1 card and displays待同步 although server title is still old.
- ACK then API stopped before explicit timeline refresh: cold offline launch
  retains the accepted title, with no pending badge.

All data/images are synthetic. No claim of physical TalkBack, battery or Doze acceptance.
