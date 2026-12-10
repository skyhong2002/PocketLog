# 時間軸與回顧：第七版操作證據

第七版延續第六版的重設計（[DESIGN.md](../round6/DESIGN.md)），修正第六版獨立評審指出的問題並補上缺少的證據。基準 `origin/main` 為 `25d0e4c`。尚未進行本版本的獨立 UX 評分。

## 固定資料

[fixture.json](fixture.json)：53 張合成活動卡，hash `e62b69a1…`，Web 與 Android 全部證據都以 2026-12-10 為「今天」（[fixture-diff.json](fixture-diff.json)）。本機 Rust dev API 與 sky-server 隔離 dev API 的 [17 筆讀取相同](api-parity.json)。編輯驗收的合成修改都已經用同一介面改回，兩套 API 讀回原值。正式安裝、私人資料與 production 沒有變動。

## 本版修正（相對第六版）

| 範圍 | 修正 |
| --- | --- |
| Web | 超過 50 筆時標題「已顯示 50 張，還有更多」→ 載入後「找到 53 張活動卡」；開啟結果再返回仍保留已載入頁 |
| Web | 窄螢幕 200% 字級：完整頂列超過畫面 25% 時隨頁面捲走，改為固定的精簡列「‹ 12/10（四） › 搜尋活動」（約 11% 高）；內容下緣避開底部導覽 |
| Web | 日期、週範圍、時間不在詞中間斷行 |
| Web | 空白日主按鈕與 Android 一致：「前往最近有記錄的一天」（已載入資料或一次有界的 `/v1/activities` 讀取前 7 個記錄日；不明時「看前一天」） |
| 兩端 | 「目前：…」只在今天顯示 |
| 兩端 | 卡片無障礙名稱只含標題、時間、分類、例外標籤與摘要前 60 字 |
| 兩端 | 搜尋結果卡與時間軸卡同一順序（標題在前） |
| 兩端 | 週平均排除仍在累積的今天，標「平均（不含今天）」 |
| 兩端 | 部分載入橫幅加「重新載入」 |
| Web | 時間表改為整頁捲動，不再有內層捲軸；詳情儲存後關閉，焦點回到該卡 |
| Android | 離線沒有結果時不建議「改搜最近 30 天」，改說明「離線時只搜尋手機已保存的 8 日；連線後可搜尋更早的記錄」 |
| Android | 活動詳情的截圖入口合併為一個「截圖」區塊：「瀏覽 12 張截圖」＋來源切換連結 |
| Android | 週清單的部分載入日長條改為斜線 |
| Android | 伺服器失敗但網路正常時，各處不再寫「離線」，改為「伺服器沒有回應 · 手機已保存」 |
| Android | 搜尋欄最小高度 48dp |

## Web

見 [web-evidence.md](web-evidence.md)。8 組設定（本機／遠端 × 1280×900、390×844、390×844 200%、320×700 200%）全部通過：回放到第 7 / 12 張後收合，位置與焦點不變；日期往返；週→日→週；每組 36 次真實送出的搜尋。另有：
- [web-search-pages.json](web-search-pages.json)：53 筆分頁 → 開第 52 筆 → 返回後仍 53 筆、位置與焦點不變。
- [web-edit-local.json](web-edit-local.json)、[web-edit-remote.json](web-edit-remote.json)：編輯標題與分類後返回，位置與焦點不變，再改回原值。
- axe-core 48 次 0 違規（含 320×700 200%）、[keyboard.json](keyboard.json) 164 個真按鍵事件、對比 151 個文字節點 0 不足。

200% 是 CSSOM 倍增所有 authored 字級，不是瀏覽器縮放。

## Android（隔離模擬器 Android 16，sandbox 套件）

| 操作 | 證據 | 結果 |
| --- | --- | --- |
| 伺服器回放：第 7 / 12 張→放大→收合 | [native-online-core.json](native-online-core.json) | Y2026→2026，焦點回「回放」 |
| 編輯後返回（標題改了再改回） | [native-edit-return.json](native-edit-return.json) | 兩次都 Y1257→1257、焦點在該卡，卡上出現「待同步」；之後兩套 API 讀回原標題 |
| 日期往返 | [native-online-date.json](native-online-date.json) | 1058→1058。第一次嘗試在剛才的編輯仍在同步時進行，「待同步」狀態消失使卡片由 1257 移到 1058；同步完成後重跑通過，兩次都記錄 |
| 週→日→週 | [native-online-week.json](native-online-week.json) | 12/8 列 Y1432→1432，焦點回該列 |
| 空白日動作 | [native-empty-actions.json](native-empty-actions.json) | 12/6「前往最近有記錄的一天」→12/5 |
| 搜尋 | [native-search.json](native-search.json) | 今天／舊日期命中與未命中、「改搜最近 30 天」、結果→時間軸→返回 Y1485→1485、跨日界「在 12月9日 的時間軸」 |
| 大字體 | [native-large-core.json](native-large-core.json) | 第 7 / 12 張，控制在第一畫面，Y1204→1204；另有大字體錯誤畫面 |
| 真正離線（Wi‑Fi／行動網路 off，自有 tunnel 停止，curl exit 7） | [native-offline-core.json](native-offline-core.json)、[native-offline-search-week.json](native-offline-search-week.json) | 「手機已保存的截圖 · 離線」第 7 / 12 張，Y855→855、焦點回「回放」；搜尋不再建議改搜 30 天；週往返 Y1767→1767、焦點回列 |
| 故障注入（loopback gateway 放在 App 原端點前，App 設定未改） | 截圖、[native-image-recovery.json](native-image-recovery.json) | 載入轉圈；503「無法載入 {日}／伺服器沒有回應，先顯示手機上已保存的記錄」＋「重試」→恢復；12/8 部分載入與週「這週有 1 天只載入了一部分」→「重新載入」後恢復完整；截圖 503 框內「重試」→恢復 |
| 鍵盤／D-pad | [keyboard-android.txt](keyboard-android.txt) | 專案 instrumentation 以真實 Tab／Enter／D-pad／Back 完成回放任務，Back 收合後焦點回「回放」、Y1831→1831 |
| 無障礙節點樹 | [android-a11y-tree.json](android-a11y-tree.json) | 6 個畫面的可互動節點都有標籤，最長 116 字。唯一低於 48dp 的是 y=2053 的下一張卡「回放」，其下緣被底部導覽裁切（可見範圍 66×40dp） |

這不是 TalkBack 實機語音測試；以上是無障礙節點樹、標籤與按鍵焦點檢查。

## 檢查

Android 150 個 unit tests、assembleDebug、lintDebug、assembleSandbox、lintSandbox 通過；Web `node --check` 與 `scripts/test-web-timeline.cjs` 通過；`git diff --check` 通過；Rust 來源未變動。不宣稱全天耗電或 Doze 通過。

固定十組畫面由 [screen-groups.json](screen-groups.json) 逐檔雜湊，共 71 張，沒有缺圖。
