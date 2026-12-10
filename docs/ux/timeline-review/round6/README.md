# 時間軸與回顧：第六版（重設計）操作證據

第六版依 [DESIGN.md](DESIGN.md) 重設計時間軸、卡內回放、搜尋、週回顧與狀態，Web 與 Android 共用同一套心智模型與用語。基準 `origin/main` 為 `25d0e4c`。尚未進行本版本的獨立 UX 評分；最終 correctness 審查保留到行為變更收斂後。

## 固定資料

[fixture.json](fixture.json) 是 53 張合成活動卡，hash `e62b69a1…`，以 2026-12-10 為「今天」。這是第五版以來的同內容、日期 +1 天錨定（[fixture-diff.json](fixture-diff.json)），因為產品截圖回放只保留 24 小時（未改規格）。本機 Rust dev API 與 sky-server 隔離 dev API 的 [17 筆讀取相同](api-parity.json)。目標卡 `d0-c12` 是 12/10 11:24–11:36「核對出貨清單與下週排程」，含 362 字摘要與 12 張合成截圖（同一張 JPEG、不同索引與時間）。正式安裝、私人資料與 production 沒有變動。

## Web

見 [web-evidence.md](web-evidence.md)。8 組設定（本機／遠端 × 1280×900、390×844、390×844 200%、320×700 200%）全部通過：回放到第 7 / 12 張後收合位置與焦點不變、日期往返、週→日→週、每組 36 次真實送出的搜尋。axe-core 33 次掃描 0 違規（[axe-web.json](axe-web.json)），[keyboard.json](keyboard.json) 有 165 個 CDP 真按鍵事件。200% 是 CSSOM 倍增所有 authored 字級，不是瀏覽器縮放。

## Android（隔離模擬器 Android 16，sandbox 套件）

| 操作 | 證據 | 結果 |
| --- | --- | --- |
| 伺服器回放：找卡→回放→第 7 / 12 張→放大→收合 | [native-online-core.json](native-online-core.json) | 收合後卡片 Y2003→2003，焦點回到「回放」。開啟時整張卡捲到日期列下方，截圖與四個控制都在第一畫面 |
| 日期往返 | [native-online-date.json](native-online-date.json) | 12/10→12/9→12/10，Y521→521 |
| 週→日→週 | [native-online-week.json](native-online-week.json) | 12/8 列 Y1430→1430，返回後焦點在該列 |
| 空白日動作 | [native-empty-actions.json](native-empty-actions.json) | 12/6「前往最近有記錄的一天」→12/5；「看本週回顧」開啟週回顧 |
| 搜尋→時間軸→返回 | [native-search-return.json](native-search-return.json) | 結果 Y1479→1479；開啟後在 12/10 時間軸聚焦目標卡；「改搜最近 30 天」顯示新的實際起訖 |
| 舊日期搜尋與跨日界 | [native-search-old.json](native-search-old.json) | 12/8 命中／未命中；跨 04:00 卡顯示「在 12月9日 的時間軸」 |
| 大字體（accessibility-large） | [native-large-core.json](native-large-core.json) | 第 7 / 12 張，控制列在第一畫面（y≤2010），收合 Y1232→1232 |
| 真正離線（Wi‑Fi／行動網路 off，自有 tunnel 停止，curl exit 7） | [native-offline-core.json](native-offline-core.json)、[native-offline-search-week.json](native-offline-search-week.json) | 「手機已保存的截圖 · 離線」第 7 / 12 張，收合 Y813→813；今天／舊日期搜尋命中與未命中；週往返 Y1763→1763 |
| 故障注入（loopback gateway 放在 App 原端點前，App 設定未改） | 截圖、[native-image-recovery.json](native-image-recovery.json) | 載入：「正在載入…」＋轉圈；伺服器 503：「無法載入 {日}／伺服器沒有回應，先顯示手機上已保存的記錄」＋「重試」，按下後恢復；12/8 部分載入與週「部分載入 · 至少 1 小時 36 分」；截圖 503 在框內顯示「這張截圖暫時無法載入」＋「重試」，按下後恢復 |
| 鍵盤／D-pad | [keyboard-android.txt](keyboard-android.txt) | 專案 instrumentation 以真實按鍵事件（Tab、Enter、D-pad 左、Back）完成回放任務：37 次 Tab 到目標「回放」→Enter 後焦點在「收合」→滑桿 D-pad 到第 7 / 12 張→「放大」→Back 收合，焦點回「回放」、Y1831→1831 |
| 無障礙節點樹 | [android-a11y-tree.json](android-a11y-tree.json) | 6 個畫面的可互動節點全部有文字或 contentDescription。低於 48dp 的只有：畫面邊緣被裁切的下一張卡「回放」（66×40dp 可見範圍），以及搜尋欄的無障礙範圍 46dp（程式 minHeight 為 48dp） |

這不是 TalkBack 實機語音測試；以上是無障礙節點樹、標籤與按鍵焦點檢查。

## 驗收中修正的問題

- Android：回放開啟時卡片若在畫面下方，面板落在第一畫面外；現在開啟時把整張卡捲到日期列下方，收合仍回到原位置（來源切換也保留最初位置）。
- Android：鍵盤在「回放」按 Enter 後焦點跳回頁首「搜尋活動」；現在進入面板的「收合」。
- Android：網路正常但伺服器 503 時，橫幅原本寫「目前離線」；現在顯示錯誤狀態「伺服器沒有回應，先顯示手機上已保存的記錄」＋「重試」，只有真的斷網才顯示「目前離線」。
- Web：見 web-evidence.md 的三項 200% 字級修正。

一般狀態的 Android 截圖拍攝於前兩項修正之後、第三項之前；第三項只影響伺服器失敗時的橫幅，相關狀態（錯誤、恢復、部分載入、截圖錯誤）都在最終版重拍，鍵盤走查也在最終版重跑。

## 檢查

Android 144 個 unit tests、assembleDebug、lintDebug、assembleSandbox、lintSandbox 通過；Web `node --check` 與 `scripts/test-web-timeline.cjs` 通過；`git diff --check` 通過。Rust 來源未變動。不宣稱全天耗電或 Doze 通過。

固定十組畫面由 [screen-groups.json](screen-groups.json) 逐檔雜湊，共 67 張，沒有缺圖。
