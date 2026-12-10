# PocketLog 時間軸 UX 獨立評審（Round 4，Claude）

- 評審 SHA：`84bc65d38083b994192410389c33a79f2f24e292`（已以 `git rev-parse HEAD` 核對，工作樹乾淨）
- Repo：`<repository>`
- 唯一 brief：`<private-test-evidence>/review-packet-round4.md`
- 身分／限制：唯讀評審；未改 source、未 commit/push、未發 PR 評論或 watch、未操作共用瀏覽器/裝置、未啟動子代理；未讀其他評審、前輪分數、before 圖、round4 根 README、sol*.md、execution-notes、source-fingerprint.json 或其他 round 目錄。

## 1. 實際檢視的材料

### 1.1 PNG（逐張實際讀圖，共 64 張）

after（53 張，依 `screen-groups.json` 分組）：

- S1（2）：web-desktop-list、web-desktop
- S2（5）：android-dense、android-long-content-detail、android-offline-dense、web-long-content-detail、web-phone-long-title
- S3（3）：android-sparse、web-sparse-desktop、web-sparse
- S4（4）：android-offline-replay、android-replay-context、android-replay、web-replay-phone
- S5（8）：android-offline-week、android-review-day、android-week-partial、android-week-to-timeline、android-week、web-week-desktop、web-week-partial-desktop、web-week-phone
- S6（8）：android-dense-large、android-replay-enlarged、android-replay-large、android-week-large、web-previous-week-large、web-replay-large、web-week-large、web-week-partial-large
- S7（2）：android-empty、web-empty
- S8（2）：android-loading、web-loading-large
- S9（4）：android-image-recovered、android-replay-error、web-error-large、web-replay-error-large
- S10（15）：android-boundary-search、android-offline-search-{old,today}-{hit,miss}、android-search-form、android-search-large、android-search-{old,today}-{hit,miss}、web-search-empty、web-search-form、web-search-large、web-search

operations（11 張，依 brief 歸原組）：

- S4：android-back-fixed-before、android-back-fixed-after
- S10：android-offline-ack-retained、android-offline-anchor-fixed、android-offline-page53-edited、android-offline-page53-retained、android-online-pending-search、android-server-search-{old,today}-{hit,miss}

### 1.2 JSON（皆位於 `docs/ux/timeline-review/round4/`）

`screen-groups.json`、`fixture.json`（53 卡、hash `811efc91…8ac`）、`source-matrix.json`（293 列＋3 條 limitations）、`operations/README.md`，以及根目錄操作 JSON：ack-without-refresh、boundary-search-fixed、final-api-parity、native-accessibility-target、native-back-fixed、native-final-date、native-final-error-recovery、native-final-search、native-final-week、native-large-final、native-offline-final-{before,date,replay,search,week}、native-root-back、offline-after-ack、offline-anchor-fixed、offline-conditions、offline-core-operations、online-pending-search、page53-edit、remote-date-recheck、web-remote-edit、webFinal{LocalDesktop,Local390Large,RemoteDesktop,Remote390,Remote390Large,Remote320,Remote320Large}。

### 1.3 機械檢查結果

- `source-matrix.json` 293 列 `passed` 全為 true；6 列標記為刻意 title/category mutation。
- 7 份 webFinal JSON 各 36 個真實送出查詢（兩日期×24h/7d/30d×文字/分類/分頁/跨界），共 252 案，`actual==expected` 且 `before==after` 全數成立；7d/30d「合成」首頁 50 筆、續頁後 53 筆，分頁有效。
- `final-api-parity.json`：本機與 server 7 天 timeline/overview 讀取 `equal:true`、`fullFieldsEqual:true`。
- **位元組完全相同的截圖**：after 的 `android-search-today-hit`≡`android-search-old-hit`、`today-miss`≡`old-miss`（offline 兩組亦同），而且 operations 的 4 張 `android-server-search-*` 也和 after 的 `android-search-*` 完全相同。所以 Android 這 12 張搜尋圖其實只有 4 種畫面（server hit/miss、offline hit/miss）。以「以現在為錨」的設計來說，結果相同是預期行為；但「從今天／舊日期送出」這件事在畫面上看不出來，只能靠 JSON 裡的 `selectedDay` 和前後 label/Y 來支持。

## 2. 固定任務逐項判讀

### 任務 1：找 d0-c12 → 卡內回放 → 第 7/12 張 11:25:00 → 收合返回；長摘要完整

- Android server：android-replay（03:52）顯示「11:25:00 · 7 / 12 · Notes」，滑桿位於中段，有上一張/播放/下一張；android-replay-context 顯示同卡展開、標題列改為「收合」。back-fixed-before→after：系統 Back 後卡片收合，回放按鈕有焦點圈，`native-back-fixed.json` before/after Y=1192 相同、`focusRestored:true`。
- Android offline：android-offline-replay（04:04，Wi-Fi／行動網路皆關）一樣是 7/12 11:25:00；`native-offline-final-replay.json` Y=1413 相同；`offline-core-operations.json` 另有 Y=1321 的一輪。
- Web：web-replay-phone 為 7/12 11:25:00，「收合」在卡頂；四種 Web 組合（1280 本機/遠端、320、390@200%、320@200%、390@200% 本機）的 replay 列都是 `decoded:12, selected:7`，before==after，`focusRestored:true`。
- 長摘要：web-long-content-detail 與 android-long-content-detail 都完整呈現 362 字摘要，沒有截斷。
- 結論：核心流程有完整證據支持，**未見阻斷**。

### 任務 2：切日期再返回；今天/舊日期送出 hit/miss；編輯後返回；分頁保留

- 日期往返：Web 各組 `date` before==after；Android server `native-final-date`（12/9↔12/8，Y=1192）；offline `native-offline-final-date`（Y=1413）。
- 送出搜尋（不是在時間軸上找到卡片）：Android server 與 offline 各 4 案（12/10 與 12/7 × hit/miss），起訖可見「2026/12/3 04:02 至 2026/12/10 04:02」與「結果使用實際日期；時間軸以 04:00 換日」；返回後 label 與 Y 相同。Web 共 252 案。
- 跨界：android-boundary-search 顯示「12月9日（週三）03:55–04:05 · 10 分」，與 `boundary-search-fixed.json` 一致。
- 編輯：page53-edited/retained 為第 53 張卡，顯示「你改過 · 待同步」，Y=1648 相同、焦點保留，53 筆結果仍在；offline-anchor-fixed 顯示「已核對 2」加「待同步」，Y=1407；ack-retained 為 ACK 後冷啟動仍保留新標題、沒有待同步標記；online-pending-search 是 Wi-Fi off、行動網路 on 的情況，可搜到新標題且標示待同步。Web 遠端編輯 `web-remote-edit` returnY=1889.5，焦點回到 search-card。依 brief，這些 mutation 證據早於最後的 Back-only 修正。
- 結論：**未見阻斷**；Android 範圍覆蓋見 §5 的證據缺口。

### 任務 3：週回顧 → 哪天/哪類、部分載入/未記錄 → 進入指定日 → 返回

- Android：android-week 每日列顯示「已載入記錄 · 時數 · 主要為工作」，12/10 為「未收到記錄，不代表零活動」，12/11 為「尚未到來」；android-week-partial 的 12/7 用斜線長條，文字為「部分載入 · 至少 1 小時 36 分」；android-week-to-timeline 進入 12/8 時間軸（41 分、4 張）；`native-final-week` Y=1435 相同；offline 週有「離線中：顯示手機上的副本。」。
- Web：web-week-desktop 有每日比較，加上全週分類分配與常用 app；partial 圖有斜線說明與「本週含部分載入日，比例可能改變」。
- 結論：任務可完成。但有一個數字一致性問題，見 §4 P2。

## 3. 原始 10×6 評分表

| 組 | D1 任務完成 | D2 資訊層級 | D3 可讀/密度 | D4 互動/恢復 | D5 跨螢幕一致 | D6 無障礙 | 組合計 | 組平均 |
|---|---|---|---|---|---|---|---|---|
| S1 桌機時間軸 | 8.5 | 8.0 | 8.5 | 8.0 | 8.0 | 7.5 | 48.5 | 8.083333… |
| S2 手機密集/長內容 | 8.5 | 7.5 | 8.5 | 8.0 | 8.0 | 7.5 | 48.0 | 8.000000 |
| S3 稀疏日 | 8.5 | 8.0 | 8.5 | 7.5 | 8.0 | 7.5 | 48.0 | 8.000000 |
| S4 卡內回放 | 8.5 | 7.5 | 8.0 | 8.0 | 7.5 | 7.5 | 47.0 | 7.833333… |
| S5 週比較/日週往返 | 8.0 | 7.5 | 8.0 | 7.5 | 7.5 | 7.5 | 46.0 | 7.666666… |
| S6 大字體 | 8.0 | 7.0 | 7.0 | 7.5 | 7.5 | 7.0 | 44.0 | 7.333333… |
| S7 空白 | 8.5 | 8.5 | 8.5 | 8.0 | 8.5 | 8.0 | 50.0 | 8.333333… |
| S8 載入 | 8.0 | 7.5 | 8.0 | 7.5 | 7.5 | 7.5 | 46.0 | 7.666666… |
| S9 失敗/恢復 | 7.5 | 7.5 | 7.5 | 7.5 | 7.0 | 7.0 | 44.0 | 7.333333… |
| S10 搜尋與返回 | 8.5 | 8.0 | 8.0 | 8.0 | 7.5 | 7.5 | 47.5 | 7.916666… |
| **維度合計** | 82.5 | 77.0 | 80.5 | 77.5 | 77.0 | 74.5 | **469.0** | |

### 3.1 各維度十組平均（分母 10）

- D1 = 82.5 / 10 = **8.25**
- D2 = 77.0 / 10 = **7.70**
- D3 = 80.5 / 10 = **8.05**
- D4 = 77.5 / 10 = **7.75**
- D5 = 77.0 / 10 = **7.70**
- D6 = 74.5 / 10 = **7.45**

### 3.2 總平均（六維等權，分母 6；等同 60 格／60）

(8.25 + 7.70 + 8.05 + 7.75 + 7.70 + 7.45) / 6 = 46.90 / 6 = **7.8166666…（= 469/60，循環小數，不四捨五入）**

驗算：十組平均之和 = 469/6，再除以 10 = 469/60 = 7.8166…，與上式一致。

## 4. 各組具體評語（可定位）

**S1 桌機時間軸**
- 優點：標題、日期切換、重新整理、摘要條、分類下拉、清單/時間表切換、搜尋，這些主要控制在 1280 寬度下層級清楚。時間表標出「05:00–08:00 未記錄 · 已縮短」，也說明「短卡會分欄避免文字重疊，不表示活動同時進行」，資訊誠實。
- 問題：web-desktop-list／web-desktop 在 12/9 把跨界卡顯示成「04:00–04:05 · 5 分」，卻沒有「接續前一天」的標記，摘要又寫「已觀察的 03:55–04:05」，兩者對不上。相較之下，12/8（web-sparse-desktop）有「隔天凌晨」分隔線，處理比較好。
- 「目前：尚未開始記錄」在歷史日期上仍占第一列，對回顧過去日期的使用者是雜訊。
- D6：Web 的鍵盤焦點只有 JSON 的 `focusRestored`，沒有可見焦點環截圖。

**S2 手機密集/長內容**
- 優點：362 字摘要在 Web 對話框與 Android bottom sheet 都完整呈現，行距舒適；卡片摘要用 2 行加省略號。
- 問題：android-offline-dense（04:03，離線）捲動後的可見範圍內沒有任何 App 內離線提示，只能靠系統狀態列判斷；週畫面則有離線橫幅，兩邊不一致。
- Android 詳情同時列出「手機截圖 11:25:50」與「來源截圖／瀏覽 12 張截圖」兩個入口，功能重複；Web 只有一個「查看來源截圖」disclosure，比較精簡。

**S3 稀疏日**
- 優點：12/8 的 41 分與 4 張卡數一致；Web 的「隔天凌晨」03:55–04:00 呈現清楚。
- 問題：android-sparse 的可見範圍看不到跨界卡怎麼收尾。這組幾乎沒有互動證據，所以 D4 保守評分。

**S4 卡內回放**
- 優點：兩端、兩個來源都定位到 7/12 11:25:00；Android 系統 Back 會先收合，並回到原 Y 與焦點（back-fixed 前後對照）；關閉目標 126px＝48dp（native-accessibility-target）。
- 問題：來源切換按鈕寫的是「改看手機截圖」或「改看伺服器截圖」，也就是寫可以切去哪裡，沒有寫目前在看哪個來源，使用者要反推。
- android-offline-replay 在離線時仍提供「改看伺服器截圖」，這個操作在離線時的結果沒有證據。
- Web 回放沒有「播放」鍵，Android 有；兩端控制與圖片的上下順序相反。這屬於平台差異，但會影響 D5。
- 12 張 frame 共用同一張合成 JPEG，所以拖曳換張「看得出畫面變化」這件事沒有實證。

**S5 週比較/日週往返**
- 優點：「只比較收到的記錄」「沒有記錄不等於零活動」「斜線：部分載入，只能確認至少記錄的時間」這些說明誠實；日→週→時間軸往返位置相同。
- 問題（P2，條件性）：web-week-partial-desktop 的 12/7 寫「至少記錄 1 小時 36 分」，同一畫面右側「記錄的時間分配」卻與完整週完全相同（工作 2h10m 27% 等），「前五合計 7 小時 58 分」也沒變（7h58m＝完整的 2h24m+41m+4h53m）。同一畫面上的數字互相矛盾，只有一句「比例可能改變」帶過。原因可能是故障 gateway 只讓 timeline 降級、overview 沒降級，但使用者看到的確實是不一致的數字。
- Android 週長條圖中，「未收到記錄」（12/10）與「尚未到來」（12/11+）都是同樣的空基線，只能靠下方文字區分。
- Android 週畫面的可見範圍沒有全週分類分配，Web 有。「哪類活動」在 Android 只能從每日「主要為…」文字得知。

**S6 大字體**
- 優點：Android accessibility-large 下，回放、週、搜尋都能完成（native-large-final 有實際捲動補位說明），標題換行合理。
- 問題：Web 200% 時，日期膠囊在括號中間斷行，變成「12月9日（週 / 三）」或「12月7日（週 / 一）」（web-replay-large、web-loading-large、web-error-large、web-search-large）。重新整理鈕被擠到單獨一列。
- Web icon 不隨字級放大，這是方法本身只放大 font-size 造成的。導覽列 icon 很小，但文字很大。
- web-week-large／partial-large 一屏只放得下一天的資料，週比較要大量捲動，降低 D3。

**S7 空白**
- 兩端都說明「沒有收到記錄，不代表沒有活動」，也給出下一步（切日期或搜尋）。這組最一致。

**S8 載入**
- Android 同時出現綠色橫幅「正在載入伺服器記錄」和卡片「正在確認這一天的記錄…」，兩條訊息重複；Web 用 skeleton 加「正在載入時間軸…」。
- 兩端都有明確說明「完成後才顯示活動或空白結果」，不會把空白誤判成沒有記錄，這點很好。
- 沒有取消／逾時提示；4 秒延遲還可接受。

**S9 失敗/恢復**
- Android 圖片 503 時顯示「暫時無法載入這張截圖」與「重試」，也有恢復後畫面（android-image-recovered，12/12 回到正常模式，JSON 有通過紀錄）。
- 問題：Web 的回放錯誤寫「這張截圖已到期或暫時無法顯示」，把「已過保留期」和「伺服器 503」混成同一句，使用者無法判斷該不該重試。
- Web 頁面錯誤寫「已保存的記錄沒有受到影響」，但 Web 沒有本地快取，這句容易被讀成「瀏覽器裡有保存」。
- Web 的 503 重試後**沒有恢復成功的截圖或 JSON**，見 §5 證據缺口。
- 兩端錯誤文案、恢復動作的命名都不同（「重試」vs「重新檢查截圖」），降低 D5。

**S10 搜尋與返回**
- 優點：範圍「以現在為準，不受時間軸日期影響」，並有實際起訖文字；offline 版本有「僅搜尋手機已保存的 8 日資料」與「已檢查 53 筆」；pending、ACK、第 53 張分頁編輯都有對應證據。
- 問題：Android 未命中狀態沒有「已搜尋完整期間／已檢查 N 筆」的確認（命中時有），也沒有建議改用 30 天或其他範圍。
- Web 未命中只有一行「這段期間沒有符合的活動。」，Web 命中也沒有已檢查筆數。兩端完整度不一致。
- Web 搜尋是嵌在時間軸裡的面板（有「返回當日時間軸」），Android 是對話框加獨立結果頁。這是平台差異，可以接受。
- 「修改搜尋」是無框文字，觸控範圍看起來偏小，但沒有尺寸證據。
- offline 敘述從 03:36 的「7 日資料」變成 04:04 的「8 日資料」，因為已保存天數變了，屬於正常資料變化。但 page53-retained 是早期 build，範圍說明少了「結果使用實際日期」那一行。依 brief，它早於最終修正。

## 5. 阻斷、條件性阻斷與證據缺口

### 5.1 已確認的產品阻斷

- **無**。三個固定任務在 Web（本機/遠端、多寬度）、Android（server/offline）都有可見畫面加上操作 JSON 支持，沒有發現讓任務無法完成的缺陷。

### 5.2 條件性阻斷／中度問題（不阻斷，但在特定情境會誤導）

1. **P2 週回顧數字自相矛盾**（web-week-partial-desktop）：部分載入日顯示「至少 1h36m」，但分類分配與 app 合計仍是完整的 7h58m。條件：overview 與 timeline 的載入狀態不同步時。
2. **P2 Web 回放錯誤文案混淆**（web-replay-error-large）：「已到期或暫時無法顯示」讓使用者分不出該等待還是該重試。
3. **P3 跨界卡在 12/9 沒有「接續前一天」標記**（web-desktop、android-dense）：時間顯示 04:00–04:05，摘要卻寫 03:55–04:05。
4. **P3 Android 時間軸與回放捲動後看不到離線狀態**（android-offline-dense、android-offline-replay、android-replay-large、offline-anchor-fixed），而且離線時仍提供「改看伺服器截圖」。
5. **P3 Web 200% 日期膠囊在括號中斷行、重新整理鈕單獨成列**（S6 多張）。

### 5.3 證據缺口

1. **Web 503 恢復**：只有錯誤畫面，沒有重試後恢復的圖或 JSON（Android 有）。
2. **Android 搜尋範圍**：只有「最近 7 天、全部分類」共 8 案（server 4、offline 4）＋跨界＋pending＋page53。沒有 Android 24h/30d、分類篩選、跨頁 cursor 的送出證據（page53 是 offline 編輯，早於最後修正）。Web 則有 252 案。依 brief，不把 Android 證據稱為 36 案。
3. **Android 搜尋截圖重複**：after 的 8 張 Android 搜尋圖＋operations 的 4 張，實際只有 4 種不同畫面；「從今天 vs 舊日期送出」與「返回原位」只靠 JSON 證明，沒有返回後的時間軸截圖。
4. **source-matrix 標記錯誤**：`native-offline-final-search` 的 4 列 `connection` 寫 `online`，但 source 是「wifi-off;mobile-off;api-unreachable」；`native-offline-final-replay` 的 `connection` 也寫 `online`；`native-offline-final-date` 的 source 寫成 `server-online`。內容 JSON 本身是 offline（native-offline-final-before.json 有 wifi/mobile off、tunnel stopped），但矩陣欄位和證據不一致，不能拿來當可信的機器分類。
5. **Web 覆蓋不對稱**：本機 Web 只有 1280 與 390@200%，沒有本機 320；遠端 Web390 一般字級只有 36 個搜尋案，沒有 replay/date/week 列。
6. **`native-root-back.json`**：在 root 按一次 Back 後的 package 是 `org.localplaud.android`，不是 launcher 也不是 sandbox app（`tw.skyhong.pocketlog.sandbox`）。JSON 自稱 `systemDefaultExit:true`，但無法從證據判斷那是什麼程式，也看不出回到了合理的位置。
7. **回放 frame 都是同一張 JPEG**：拖曳換張只能證明索引與時間標籤改變，不能證明畫面內容真的變了。
8. **鍵盤／TalkBack**：Web 焦點只有 JSON 布林值，沒有可見焦點環截圖；Android 沒有 TalkBack 實測（brief 已聲明）。對比度沒有量測數據，D6 只依目測。
9. **週任務的分類分布**：Android 週畫面只有每日「主要為…」文字，沒有可見的全週分類分配截圖（日回顧有 donut）。

## 6. 本機與 server 同資料操作一致性的限制

- 同一份 53 卡 fixture（hash `811efc91b62fea4d8239719817c647ba6fc926450bd0e01f9e35d7d3408e68ac`）。`final-api-parity` 證明本機 API 與 server API 的讀取結果在欄位層級相同；但這是 API 對 API 的比對，**不是**同一時刻的 UI 對 UI 比對。依 limitation 第 1 條，各操作發生在各自的時間點，rolling now 的起訖也不同（例如 03:51、04:02、04:04）。
- 多張截圖跨越 04:00 換日（03:47–04:07）。因此 Web 週表中 12/9 會一下是「持續累積」、一下是「已載入記錄」，12/10 也會在「尚未到來」與「沒有記錄 不代表零活動 持續累積」之間變化。這反映的是拍攝時間不同，不是兩個來源的資料不一致。
- Android「本機」指加密已保存副本加本機媒體，並在 Wi-Fi／行動網路皆關、tunnel 停止、curl connection refused 的條件下測試。Web「本機」指本機 dev API，**不代表 Web 斷網可用**，Web 也沒有瀏覽器日誌快取。
- 兩條資料路徑都走完完整 UI：找卡、送出搜尋、卡內回放 7/12 加收合、日期往返、週→日→返回、編輯。操作方式相同，沒有因為資料存放位置不同而強迫使用者換一套流程；離線時用橫幅或文字誠實限制搜尋範圍。但如 §5.3-4 所述，矩陣的 connection／source 欄位有標記錯誤。
- 編輯類證據（page53、anchor、ACK、pending、web-remote-edit）都是刻意在 fixture 上改 title/category，而且早於最後的 Back-only 修正，不能當成獨立使用者研究。

## 7. 總結

- 六維平均：D1 8.25、D2 7.70、D3 8.05、D4 7.75、D5 7.70、D6 7.45。
- **總平均 = 469/60 = 7.8166…（不四捨五入）**。
- 沒有已確認的產品阻斷。主要扣分來自：週回顧部分載入時數字矛盾、Web 錯誤文案混淆且缺少恢復證據、Web 200% 版面斷行、Android 離線狀態在時間軸與回放中不持續可見、跨界卡在 12/9 缺少延續標記，以及 Android 搜尋範圍覆蓋與 source-matrix 標記品質的證據缺口。
