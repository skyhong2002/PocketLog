# PocketLog 獨立 UX 評審：round 3

評審標的：`84d1c3cd1f9c5fdf085f08a6c3bb6887af7fabbb`。本 SHA 取自指定證據包；本次不讀程式碼或其他產品文件，也未另行核對圖片產生時的 Git 狀態。

本次僅閱讀 [review-packet-round3.md](/home/deck/.t3/scratch/pocketlog-p1-dec10/review-packet-round3.md)、[web-tasks.json](../round3/web-tasks.json)、[android-tasks.json](../round3/android-tasks.json)，並以 `view_image` 逐張實際檢視下列全部 38 張固定及補充圖片。沒有閱讀其他評審、reviews 目錄、舊評分或 before 圖，沒有操作裝置、瀏覽器、PR 或變更程式。

## 結論

十組、六維等權的總平均為 **617／75 = 8.226666666666…／10**，亦即 **8.226666666666…／10**；這是未四捨五入的值。

固定核心操作有相當完整的合成資料操作證據：找到指定活動、卡內回放、定位截圖、收合與日期／搜尋／週往返，都有成功結果與位置數值。畫面也能清楚區分未記錄、部分載入、載入中與連線失敗。沒有證據顯示所有路徑都被阻斷的核心流程缺陷。

但不能據此判定所有 UX 狀態均已驗收。**Web 持續 200% 字級的週圖表日期標籤明顯重疊，直接阻礙圖表辨讀**；可閱讀的日期列提供替代路徑，不會使圖表缺陷消失。其他主要摩擦為回放內容過長與重複控制、搜尋結果的大字體卡片邊界溢出，以及 Web／Android「最近 7 天」的邊界定義不同。rubric 沒有設定通過門檻，因此本報告不自行以總平均替代驗收決策。

## 評分方法與 10×6 原始分數

每項 0–10 分。同組多張圖片先整體判讀，保留不利畫面的影響；不按圖片數加權。大字體回放、搜尋與錯誤圖分別納入 S4、S10、S9；S6 評估指定週回顧／跳轉大字體畫面。操作 JSON 是提供的測試紀錄，不視為本評審親自重跑或使用者研究。

| 狀態組 | 任務完成 | 資訊層級 | 可讀性與資訊密度 | 互動與錯誤恢復 | 跨螢幕一致性 | 無障礙 |
|---|---:|---:|---:|---:|---:|---:|
| S1 桌機時間軸 | 9.0 | 8.0 | 8.0 | 8.8 | 8.3 | 8.0 |
| S2 手機密集／長內容 | 9.0 | 8.5 | 8.4 | 8.8 | 8.6 | 8.0 |
| S3 稀疏日 | 9.0 | 8.5 | 8.2 | 8.6 | 8.5 | 8.0 |
| S4 卡內回放 | 9.2 | 7.6 | 7.5 | 9.1 | 7.8 | 7.7 |
| S5 週比較 | 8.8 | 8.0 | 7.8 | 8.5 | 8.0 | 7.6 |
| S6 大字體 | 8.0 | 6.8 | 5.8 | 8.5 | 7.0 | 6.0 |
| S7 空白 | 9.0 | 8.8 | 9.0 | 8.5 | 8.8 | 8.2 |
| S8 載入 | 8.5 | 8.2 | 8.5 | 8.3 | 8.0 | 7.8 |
| S9 失敗／恢復 | 9.0 | 8.5 | 8.5 | 9.0 | 8.3 | 8.0 |
| S10 搜尋與返回 | 9.0 | 8.2 | 7.8 | 9.0 | 7.0 | 7.8 |
| 每維十組總分 | 88.5 | 81.1 | 79.5 | 87.1 | 80.3 | 77.1 |
| 每維十組平均 | **8.85** | **8.11** | **7.95** | **8.71** | **8.03** | **7.71** |

令第 s 組、第 d 維的分數為 x(s,d)：

- 每維平均 A(d) = Σ(s=1…10) x(s,d)／10。
- 總平均 T = Σ(d=1…6) A(d)／6。
- T = (8.85 + 8.11 + 7.95 + 8.71 + 8.03 + 7.71)／6。
- T = 49.36／6 = 493.6／60 = **617／75 = 8.226666666666…**。
- 每一格權重都是 1／60，每組總權重都是 1／10。未先對任何維度平均進行四捨五入。

## 各組具體評語

### S1 桌機時間軸

預設清單的粗體標題、時間、分類與「你改過」能快速建立閱讀順序，固定目標活動清晰可見。「回放」有獨立文字按鈕，比只靠點擊整張卡更容易發現。時間表能一次看到更多活動，並明示 04:00 記錄日起點與空白不等於無活動。

扣分在於兩張桌機圖右側都有很大的未選取詳情區，僅顯示一句提示；預設清單因此以大量空白換取較窄的閱讀欄。時間表左右交錯的卡片需要來回掃讀，且卡片分類主要仰賴色條對照上方圖例，沒有清單上的文字分類標籤那麼直接。這些是資訊效率問題，不是找不到固定活動的證據。

### S2 手機密集／長內容

兩端都能辨認固定活動、時間及分類，摘要截短避免密集清單被單張長卡占滿；362 字全文在詳情圖確實保留，關閉控制可見，沒有把截短清單誤當內容遺失。Android 額外列出 Notes 與小時分組，Web 則用分類膠囊與較緊湊的卡片排列，各有合理用途。

清單截短處沒有就地「閱讀全文」文字，使用者須發現卡片可點擊，容易先把注意力放到「回放」。詳情的長摘要形成連續文字塊，來源截圖與分類被推到下方。兩端內容層級相近，但 Web 與 Android 的來源截圖入口外觀差異較大。固定樣本只有 362 字摘要與一般長度標題；不把檔名中的 long-title 當成極端長標題已通過的證據。

### S3 稀疏日

「已記錄 36 分」配三類各 12 分，日期與今天入口清楚；空白是未記錄的說明避免把少量資料當作完整一天。兩端都保留搜尋／日期逃生路徑。

Android 的狀態、總量、清單／時間表切換、記錄日說明、張數與篩選占用相當多首屏高度，三張活動仍需要捲動才能看齊。Web 較緊湊，但部分卡片摘要仍會截斷。畫面同時出現「目前：尚未開始記錄」與歷史「已記錄 36 分」在語義上可成立，惟依賴讀者理解「目前」是全域狀態；改成更明確的手機目前記錄狀態會減少誤讀。

### S4 卡內回放

7／12、時間與 Notes 能明確定位當前截圖；兩端都有上一張／下一張與放大控制。Android 放大圖保留進度與控制，Web 鍵盤圖有清楚可見的進度焦點框。JSON 支持 Web 五種寬度／字級組合均解碼 12 張，收合回原位置與焦點；Android 支持定位 7／12 後收合返回原位置。

Web 一般字級圖同一個卡內區域出現兩次活動標題、兩個「收合」，增加視覺重複與操作層級疑問。大字體時標題、保存說明、進度和控制將截圖推到畫面下方；Android 大字體則由大幅截圖將控制推近底部，兩端都要捲動才能在內容與操作間往返。Web 控制先於圖片，Android 圖片先於控制，且 Android 有「播放」、Web 所示沒有對應控制，跨端肌肉記憶較弱。

Android accessible sample 的「收合」矩形是 126×63 實體像素，其餘多數控制高 126 像素。這是值得檢查的小目標訊號；未提供密度換算及擴大命中區證據，不能直接宣稱違反某個 dp 尺寸標準。

### S5 週比較

部分載入用斜線、文字及至少記錄時間表示，不只依賴顏色；未來日期、已載入與持續累積有不同文字。桌機的每日總量、分類比例、時段分布可同時掃讀，且明示不是全天活動，避免把資料完整度與活動量混淆。Android 日期列有箭頭，進入日期的可點擊性較直接。

Web 手機先放每日圖、再放熱度圖，日期細項與分類資訊距離較遠，完成「哪天／哪類」需要較多捲動。熱度圖的淺色階不易作精細判讀，固定圖片也沒有顯示逐格文字替代。Android 日期列的「工作、學習等 4 類並列最多」承認平手，卻未直接列齊其餘並列類別。相同語意整體一致，但資訊順序與密度尚可收斂。

### S6 大字體

Android 週圖日期縮成 7、8、9…，仍能分辨各柱；Web 補充日期列保留完整日期、分鐘、分類描述及狀態。Web skip link 有明確文字及焦點框，日期控制在 JSON 所測位置沒有互相重疊。

明確缺陷在 [web-week-large.png](../round3/after/web-week-large.png)：七個日期標籤擠在固定寬度圖表底下，7 日至 13 日的文字相互壓疊，無法可靠對應日期與柱狀。這不是單純在首屏外，而是同一水平區域的字彼此蓋住。[web-week-rows-large.png](../round3/after/web-week-rows-large.png) 的可讀日期列降低任務阻斷程度，仍不能視為圖表已 reflow 成功。

[web-keyboard-skip.png](../round3/after/web-keyboard-skip.png) 的分類圖例把「工作／學習／休息／社交」拆成逐字直向排列，單位也分行，讀取一項分類與時長的成本增加。[web-previous-week-large.png](../round3/after/web-previous-week-large.png) 的跨月日期區可換行，沒有可見控制重疊；其圖表底部在截圖範圍外，不能從該圖推定所有軸標籤均正常。S6 的較低分主要反映這些具體可讀性問題，而非否認大字體操作測試成功。

### S7 空白

兩端都明示「沒有收到記錄」不代表沒有活動，並提供切換日期與搜尋其他日的方向。Android 更精簡；Web 額外保留分類篩選與通用說明，使空白狀態稍顯冗長。

可改善的是把「搜尋其他天」做成就地操作，而非只在段落中告知再到上方找搜尋圖示。沒有把未記錄日當成零活動的明顯誤導，也沒有看到核心導覽被空白狀態鎖住。

### S8 載入

Web 用載入文字和骨架線，Android 用「正在確認這一天的記錄」並明示載入後才決定活動或空白結果；都沒有提前宣告無資料。JSON 支持 Web 完成後出現 24 卡並移除載入、Android 正確切換狀態。

Android 上方「正在載入伺服器記錄」與中央「正在確認」語意重複，且較偏技術來源描述。固定證據未涵蓋很慢的請求、取消、連續切換日期時的競態，也未提供載入狀態的螢幕閱讀器即時播報。這些是證據限制，不是已證實失敗；評分不給滿分，但不虛構阻斷。

### S9 失敗／恢復

Web 整頁錯誤有清楚原因、主動作「重試」與次要說明入口，大字體也完整排版。Android 離線畫面分清手機本機與尚未確認的伺服器結果，並提供重試連線。Android 截圖錯誤保留 12／12、切張與重試，恢復圖顯示同一末張重新可見；Web JSON 也保留位置 6 與 enlarged=true，重查後解碼成功。

Web 大字體截圖錯誤畫面，錯誤訊息取代了原本張數／時間附近的顯示，視覺上較難直接確認失敗的是哪一張；該截圖可見區沒有與文案同名的「重新檢查截圖」按鈕，卻看得到「在新分頁開啟原圖」。JSON 證明恢復成功，因此不能斷言沒有重試路徑，但復原入口的可發現性弱於 Android 就地重試。Android 無圖時仍出現放大預覽，也可能讓使用者做沒有幫助的操作。

離線 fixture 沒有本機記錄，重連後是空白；這只支持狀態與重試流程，不能支持快取資料保全驗收。Web「已保存的記錄沒有受到影響」是畫面文案，本報告沒有以此另行驗證資料耐久性。

### S10 搜尋與返回

兩端表單與結果明示搜尋起訖、不受選定時間軸日期影響，命中與未命中都有實際查詢紀錄。結果可辨認日期、固定活動、分類與修改狀態。Web 鍵盤從搜尋進詳情回放、ArrowRight、Escape 與返回原日期／位置有連續證據，互動恢復是強項。

Web 保留表單與結果，便於修正查詢；Android 結果頁可見的主要出口是返回，未命中畫面沒有就地改關鍵字或擴大期間的按鈕。Web 大字體結果圖中，時間／時長那一行超出卡片右邊界，雖未足以證明內容超出整個 viewport 消失，但已破壞卡片包覆與閱讀留白，應改成允許換行。

跨端最實質的差異是「最近 7 天」：Android 由記錄日 04:00 起算，Web 由現在往回 N×24 小時。兩者雖明示起訖，使用者仍可能在兩端得到不同邊界結果。固定案例避開邊界且都命中，不能據此推論兩端結果集合完全一致。搜尋範圍限制可理解，但宜統一期間定義或直接把記錄日與過去 168 小時寫進選項。

## 操作證據核對

| 路徑 | 所提供紀錄 | 可支持的結論 |
|---|---|---|
| Web 回放、日期與搜尋返回 | 一般字級 1280／390／320：1173.5／1506／1756.5，前後各自相等；持續 200% 字級 390／320：3930／4490，前後各自相等；每組 decoded=12、focusRestored=true | 固定活動在五組設定中可回放、解碼並返回原閱讀位置 |
| Web 週返回 | 283、595.5、721.5、1607、1858，各組 before=after | 週→日期→週的捲動位置保留 |
| Web 搜尋矩陣 | 五組設定各從 12/9、12/7 送出命中／未命中，共 20 案；count=1 或 0，返回原日期，600→600 | 全域搜尋與返回不是只看靜態結果圖 |
| Web 鍵盤／觸控 | range ArrowRight 到第 2／12 張；Escape 回搜尋卡；返回 y=7、focus=search-toggle；觸控收合 3930→3930 | 已測路徑可用鍵盤與觸控恢復上下文 |
| Web 載入／錯誤 | 載入結束 24 卡；錯誤重試後 24 卡；重試有按鈕焦點；圖片重查保留位置 6 與放大狀態並解碼 | 固定失敗可恢復，沒有靠換頁掩蓋圖片失敗 |
| Android 日期／回放／週 | 1756→1756；7／12 後收合 1617→1617；週 1339→1339 | 三條固定往返位置保留 |
| Android 搜尋矩陣 | 12/9 命中／未命中 1142→1142；12/7 命中／未命中 1206→1206 | 今天與舊日期均真正搜尋並返回 |
| Android 大字體 | 452→452 的日期與搜尋返回，found=true，回放 7／12 | 所提供大字體核心操作可完成；不是所有畫面都已完成無障礙驗收 |
| Android 圖片／離線恢復 | 圖片 503 重試後錯誤消失且有恢復圖；離線重連後空白 | 固定錯誤狀態可復原，不代表本機資料保全已測 |

JSON 保留最初收合焦點、非同步鍵盤控制尚未就緒、Android selector 與 fixture 到期等失敗後的重跑說明。本評審採目前成功結果作為對固定路徑的支持，沒有把早期探針失敗直接當成目前產品故障；同時沒有把一次成功擴張成任意網路時序皆可靠。

## 阻斷項與優先修正

1. **局部阻斷：Web 200% 字級週圖表日期辨讀。** 證據是 web-week-large.png 的軸標籤彼此重疊；影響任務三透過圖表判斷哪天。建議採可換行／橫向條列圖，或大字體時直接呈現同等資訊的日期列，讓日期、數值與部分載入狀態保持明確配對。這會阻擋「該圖表的大字體呈現已驗收」的結論；因已有日期列替代，不判定整個週回顧任務完全無路可走。
2. **非全流程阻斷，但應優先修正：大字體搜尋時間列超出卡片邊界、分類圖例逐字換行。** 調整 metadata 與圖例排列，依可用寬度改為單欄或自然換行；需連同 320 與 390 寬重看。現有任務 passed 不能取代文字邊界檢查。
3. **跨端語意缺口：搜尋期間定義不同。** 目前明示起訖已降低誤導；尚未看到邊界活動漏查的實際失敗，因此不將其描述為已證實阻斷。若驗收要求同期間兩端結果一致，則此項仍未滿足。
4. **其他非阻斷摩擦：** 合併 Web 回放重複標題／收合；讓圖片失敗就地顯示當前張數與明確重試；Android 未命中結果提供修改查詢入口；桌機未選取詳情時回收空白欄位。

在限定證據內，沒有發現需以「無法完成任何核心任務」描述的全域阻斷。無障礙、資料保全或實機耗電證據不足是驗收邊界，不應偽裝成已證實產品故障，也不應宣稱全部通過。

## 證據限制

- 全部是合成資料、固定樣本與 Android 16 隔離模擬器。沒有另做實際使用者研究、裝置或瀏覽器操作。
- Web 字級測試是持續作用於重建節點的 CSS 字級倍增，不是瀏覽器縮放。320 寬有任務 JSON 支持，沒有逐狀態的 320 寬固定圖片可供完整視覺覆蓋。
- Web 對比抽樣七項約 6.04–11.57，支持所抽到文字具良好對比；不等於全部圖表色階、焦點、disabled 控制與 Android 都已量測。
- Android accessible labels 與實體像素矩形是結構觀測，不是 TalkBack 語音錄影；沒有新的實機 TalkBack、完整觸控目標或動態狀態播報驗收。
- 原始標題不是極端長標題，長內容只有指定 362 字摘要。無法外推到任意長度、多語混排與特殊文字。
- 未測全天耗電／Doze；這些也不納入本次 UX 分數的額外懲罰。
- Android 離線 fixture 不含本機記錄；不推論同步衝突、快取保全或真實資料耐久性。
- 本次只輸出評審 Markdown，沒有程式變更，因此沒有建立程式提交或新 commit ID。

## 實際讀圖清單

以下每張均已使用 view_image 檢視。補充圖留在原組，沒有另加權。

- **S1（2 張）：** [web-desktop.png](../round3/after/web-desktop.png)、[web-desktop-list.png](../round3/after/web-desktop-list.png)。
- **S2（4 張）：** [web-phone-long-title.png](../round3/after/web-phone-long-title.png)、[android-dense.png](../round3/after/android-dense.png)、[web-long-content-detail.png](../round3/after/web-long-content-detail.png)、[android-long-content-detail.png](../round3/after/android-long-content-detail.png)。
- **S3（2 張）：** [web-sparse.png](../round3/after/web-sparse.png)、[android-sparse.png](../round3/after/android-sparse.png)。
- **S4（6 張）：** [web-replay-phone.png](../round3/after/web-replay-phone.png)、[android-replay.png](../round3/after/android-replay.png)、[android-replay-enlarged.png](../round3/after/android-replay-enlarged.png)、[web-replay-large.png](../round3/after/web-replay-large.png)、[android-replay-large.png](../round3/after/android-replay-large.png)、[web-keyboard-replay.png](../round3/after/web-keyboard-replay.png)。
- **S5（3 張）：** [web-week-desktop.png](../round3/after/web-week-desktop.png)、[web-week-phone.png](../round3/after/web-week-phone.png)、[android-week.png](../round3/after/android-week.png)。
- **S6（5 張）：** [web-week-large.png](../round3/after/web-week-large.png)、[web-previous-week-large.png](../round3/after/web-previous-week-large.png)、[android-week-large.png](../round3/after/android-week-large.png)、[web-week-rows-large.png](../round3/after/web-week-rows-large.png)、[web-keyboard-skip.png](../round3/after/web-keyboard-skip.png)。
- **S7（2 張）：** [web-empty.png](../round3/after/web-empty.png)、[android-empty.png](../round3/after/android-empty.png)。
- **S8（2 張）：** [web-loading.png](../round3/after/web-loading.png)、[android-loading.png](../round3/after/android-loading.png)。
- **S9（6 張）：** [web-error.png](../round3/after/web-error.png)、[android-offline.png](../round3/after/android-offline.png)、[android-replay-error.png](../round3/after/android-replay-error.png)、[web-error-large.png](../round3/after/web-error-large.png)、[web-replay-error-large.png](../round3/after/web-replay-error-large.png)、[android-image-recovered.png](../round3/after/android-image-recovered.png)。
- **S10（6 張）：** [android-search.png](../round3/after/android-search.png)、[web-search.png](../round3/after/web-search.png)、[web-search-large.png](../round3/after/web-search-large.png)、[android-search-large.png](../round3/after/android-search-large.png)、[android-search-form.png](../round3/after/android-search-form.png)、[android-search-empty.png](../round3/after/android-search-empty.png)。
