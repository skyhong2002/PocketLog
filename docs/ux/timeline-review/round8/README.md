# 第八版：連線中編輯的條件性阻斷修正（前後證據）

第七版獨立評審指出一個條件性阻斷：Android 在**連線正常**時編輯卡片，存檔後、伺服器確認前，標題列顯示「伺服器沒有回應 · 手機已保存」，同步完成時「{n} 項修改待同步」橫幅消失，使卡片位置漂移（第七版 `native-online-date.json` 記錄的第一次嘗試：Y1257→1058）。

## 修正前（第七版，ffccebe）
- [before/android-edit-return-round7-before.png](before/android-edit-return-round7-before.png)：第七版證據原圖，連線中卻顯示「伺服器沒有回應 · 手機已保存」與「待同步」。
- 第七版 `round7/native-online-date.json`：同步期間日期往返 1257→1058。

## 原因與修正
- 存檔後立即上傳，同時重讀當天；若伺服器在讀取途中確認修改，讀取改回傳手機保存副本，副本帶 `offline: true`，畫面因此被當成「伺服器失敗」。現在已確認的回傳會去掉 offline／cached 標記（`JournalSnapshotCache.kt`）。
- 「待同步」不再是狀態橫幅（避免橫幅消失造成位移）；卡片上的「待同步」標籤保留，伺服器確認後才重讀並移除。
- 背景重繪改以畫面上第一張可見卡片為錨點保留位置，並把鍵盤／TalkBack 焦點還給同一張卡（或卡內同一控制）。

## 修正後（隔離模擬器 Android 16，sky-server 隔離 dev API，連線正常）
| 證據 | 結果 |
| --- | --- |
| [native-edit-sync.json](native-edit-sync.json) | 標題改了再改回，各取 7 個時點（0–13 秒）：卡片 Y 全部 1280；沒有「伺服器沒有回應／手機已保存／無法載入／離線」文字；「待同步」標籤約 2.6 秒後消失；焦點全程在該卡 |
| [native-date-during-sync.json](native-date-during-sync.json) | 原失敗情境：編輯後在待同步期間立即日期往返，Y1280→1280，同步完成後仍 1280，無誤導文字 |
| [native-edit-sync-build1.json](native-edit-sync-build1.json) | 同一修正的前一個建置：位置與狀態文字已正確，但同步後重繪讓卡片失去焦點（focused true→false）；因此加入焦點還原後重測，即上列結果 |
| after/android-edit-sync-{a,b}-{pending,synced}.png | 存檔當下（有「待同步」）與同步後畫面 |

編輯的合成標題已經用同一介面改回；兩套 API 讀回原標題與分類。這不是 TalkBack 實機語音測試。完整第八版固定畫面與獨立評審另行進行。

## 第八版完整固定畫面

固定資料同第七版（[fixture.json](fixture.json)，hash `e62b69a1…`，以 2026-12-10 為今天，[fixture-diff.json](fixture-diff.json)；[兩套 API 讀取相同](api-parity.json)）。所有證據都在第八版程式（d1c4fb3 起的工作樹，只多了本證據）上重拍。

本版其他修正：Web 儲存後顯示「已儲存修改」；週回顧並列改為「主要為X／X、Y 並列最多／n 類時間相同」；日期、時間與「第 n / N 張」不在詞中間斷行（Android 用 U+00A0／U+2060，無障礙名稱仍是純文字）；搜尋結果最新在前；搜尋頁頂列在 320 寬 200% 不再固定、送出後按鈕不像停用；焦點框 3px；週圖文字 13px；超過 24 小時且整天沒有可回放卡片時說明「截圖只保留 24 小時，這天的卡片沒有回放」；Android 有保存資料時伺服器失敗改為警告色「伺服器沒有回應／先顯示手機上已保存的記錄／重試」，紅色「無法載入」只用於什麼都顯示不出時；空白日按鈕「前往最近有記錄的一天（12月5日）」；讀取圈 32dp；日／週與清單／時間表 48dp。

### Web
見 [web-evidence.md](web-evidence.md)：8 組設定全部通過（每組 36 次真實送出的搜尋、回放到第 7 / 12 張後收合、日期往返、結果→時間軸→返回、週→日→週）；axe 64 次 0 違規；鍵盤 164 個真按鍵、焦點框 3px；對比 154 節點 0 不足；[分頁保留](web-search-pages.json)、[編輯後返回](web-edit-local.json)、[部分載入週往返](web-week-partial-return.json)、503／截圖 503 恢復都通過。

### Android（隔離模擬器 Android 16）
| 操作 | 證據 | 結果 |
| --- | --- | --- |
| 伺服器回放（滑桿兩次真實拖曳到第 7 / 12 張）→放大→收合 | [native-online-core.json](native-online-core.json) | Y2058→2058，焦點回「回放」 |
| 日期往返 | [native-online-date.json](native-online-date.json) | Y1382→1382 |
| 空白日 | [native-empty-actions.json](native-empty-actions.json) | 「前往最近有記錄的一天（12月5日）」→12/5 |
| 週→日→週 | [native-online-week.json](native-online-week.json) | 12/8 列「4 類時間相同」，Y1443→1443，焦點回列；分類分配見 after/android-week-categories.png |
| 搜尋 | [native-search.json](native-search.json) | 今天／舊日期命中與未命中、改搜 30 天、多筆結果最新在前、結果→時間軸→返回 Y1485→1485 且焦點回結果、跨日界「在 12月9日 的時間軸」 |
| 大字體 | [native-large-core.json](native-large-core.json) | 第 7 / 12 張，控制在第一畫面，Y1219→1219 |
| 真正離線 | [native-offline-core.json](native-offline-core.json)、[native-offline-search-week.json](native-offline-search-week.json) | 「手機已保存的截圖 · 離線」第 7 / 12 張，Y856→856、焦點回「回放」；未命中只說明「離線時只搜尋手機已保存的 8 日」；週往返 Y1778→1778 |
| 故障注入（loopback gateway 放在 App 原端點前） | 截圖、[native-image-recovery.json](native-image-recovery.json) | 載入；503 警告＋重試→恢復；大字體 503；部分載入＋「重新載入」→完整；截圖 503 框內重試→恢復 |
| 鍵盤／D-pad | [keyboard-android.txt](keyboard-android.txt) | 真實 Tab／Enter／D-pad／Back 完成回放任務，Y1831→1831、焦點回「回放」 |
| 無障礙節點樹 | [android-a11y-tree.json](android-a11y-tree.json) | 6 個畫面無未標註節點，最長 116 字；唯一 <48dp 為 y=2053 被底部導覽裁切的下一張卡「回放」 |

這不是 TalkBack 實機語音測試。Android 150→157 個 unit tests、build、lint 通過；Web 測試通過；Rust 未變動。固定十組畫面共 76 張，由 [screen-groups.json](screen-groups.json) 逐檔雜湊。
