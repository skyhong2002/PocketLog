# PocketLog 介面盤點與驗證（2026-12-23）

基準版本為 `79841f1`。網頁和 Android 都保留時間軸、回顧、設定三個分頁、日出插圖與暖白綠色系。一天仍從當地時間 04:00 起算。畫面擷取仍為每 10 秒及切換 app 時，未改研究頻率、上傳策略、保存期限或 AI 預設值。伺服器調整學習分類的預設色，並讓 Gemini 換模型時保留同一服務位址的 API 金鑰。

## 身分與平台

- 網站只有一位 Owner。自架者與受邀者是取得連線資訊的不同情境，受邀者不會取得獨立網頁帳號。網站說明區分 Owner 金鑰和裝置金鑰。
- Android 可尚未連線、只記錄使用時段、另行授權畫面、已配對、暫停、離線、待傳或金鑰失效。日誌金鑰可使用私人日誌與模型功能，不能管理其他裝置或建立 Owner 工作階段。
- Collector 僅有 API 權限，能上傳活動及畫面內容，讀取記錄與模型設定。沒有對應的互動式日誌頁面。伺服器的健康檢查、命令列和維運腳本也沒有產品頁面。
- 桌機與手機共用響應式網站。Android 是原生程式。本次沒有 iOS 原生客戶端、桌面安裝版或管理員後台可測。

## 覆蓋清單

「畫面」包含合成資料下的原生 View 或 Chromium 實際渲染。「操作」表示另有自動化步驟和斷言。「盤點」表示讀過程式路徑，沒有完成端對端驗證。相同畫面也保留對照，供檢查回歸。

|範圍|網頁|Android|仍只盤點或未驗證|
|---|---|---|---|
|登入、配對、導引|畫面與操作。登入、身分選擇、自架／受邀／手機指引、伺服器不可達、三步介紹|畫面。未配對啟動、伺服器與金鑰表單、三步介紹|真實登入、金鑰發放與撤銷、重新配對、跨裝置完成狀態|
|記錄與隱私|畫面與操作。設定摘要、暫停確認與取消、AI 自動整理說明|畫面。授權說明、使用情況存取、輔助使用、選取與排除 app、進階、最近記錄、同步診斷。操作。選取器、記錄前手動排除、草稿繼續編輯與放棄、暫停時儲存排除清單、改為只記錄時段、暫停時撤回回放權限、檢視舊清單後取消重新授權|Android 系統授權與實際擷取、系統中途撤權、充電及不計量網路的上傳、電量|
|時間軸|畫面與操作。清單、時間表、日期與分類、活動詳情、編輯與取消、儲存失敗及重試|畫面與操作。稀疏與密集清單、分類明細、長文、編輯、返回|Android 時間表與小時明細、連線時實際寫回、跨裝置修正衝突|
|搜尋|畫面與操作。範圍、關鍵字、命中、無結果、回到指定日期和位置|畫面與操作。未連線說明、搜尋、未命中、展開包含命中活動的群組、返回結果和時間軸|實際伺服器長清單、網路中斷後續頁|
|回放|畫面與操作。內嵌、全螢幕、續播、拖曳、空檔、網路錯誤、記憶體回收、重試|畫面與操作。直橫向、縮放、平移、跳轉、速度、離線卡、片段缺口、待傳銜接|實機 TalkBack、所有相簿手勢、雲端刪除及長時間壓力|
|回顧|畫面與操作。日／週、類別時間、進行中與未來日期、部分載入、週列返回、已存 AI 回顧|畫面與操作。日／週、日期定位、未來日、返回焦點|問 AI、重試對話、重產或刪除回顧、排程、服務費用與外部模型|
|設定|畫面與操作。六區導覽、AI 服務和模型、設定已存但測試失敗、切換自動化、輸出語言、分類規則、裝置金鑰、空間、刪除確認、說明|畫面。記錄、連線、資料、說明、規則編輯與試算、進階開關|連線版 AI 與儲存設定、更新安裝、匯出、清除及刪除、真正的模型清單與金鑰測試|
|例外與復原|畫面與操作。空日、待整理、截斷、載入、慢速、錯誤、過期工作階段、背景回應競態|畫面與操作。空日、慢速、錯誤、連線說明、多次重試、離線|實機儲存空間不足、服務端配額、失效金鑰復原及長期斷線|

## 改版重點

- Opus 5.6 High 實作 Android 待傳說明、先選 app 再同意、排除清單、授權與撤回確認、暫停說明和未連線搜尋入口。Astra 6.3 High 實作網頁與 Android 的其他調整、整合及測試。
- 開始記錄前可先選擇或手動輸入排除的 app。記錄暫停時仍可編輯排除清單。變更不會自行開啟權限。儲存按鈕留在捲動區外，返回時可選擇繼續編輯、放棄或儲存。
- 網頁登入先讓人選擇自己架設、受邀使用或連接手機。時間軸把回放與詳情分開，拖動進度時顯示目標擷取時間。
- 網頁與 Android 都說明離線手機可能錯過暫停通知，恢復連線時可能補傳。不改變同步協定。Android 會在清除待傳的畫面文字與截圖前說明影響範圍。

## 第八版的調整

- 重新授權會顯示 app 名稱及套件名稱，分開說明一般截圖及回放副本。合成測試核對 0、6、7、128 個 app，包含同名、查不到名稱與展開清單。另檢查色票選擇只更新欄位，不會直接送出分類設定。
- 收合的分類圖補上文字，Android 分類可用具名色票或手動色碼。網頁與原生回放分別標明已播、全長和擷取時間。網頁在尚未收到新卡時顯示重新檢查及檢查頻率。
- 一次網頁回放測試發現 320 × 568 放大日期列後遮住收合按鈕，已調整窄畫面的換行條件。

## 第九版的調整

- Android 首屏列出待傳上限，分開說明手機時間軸、伺服器日誌和回放副本。進階設定顯示保存回放副本受阻的原因及對應入口。
- 網頁登入直接顯示三個選項，手機設定保留區段導覽。空白時間軸還在等待記錄時，顯示重新檢查與頻率，避免誤稱 AI 正在處理。

## 第十版的調整

- Opus 改善 Android 混合分類、同意、重試和色票。Astra 改善回放按鈕、網頁搜尋與週回顧，整合新操作與回歸檢查。驗證合併卡的視覺與無障礙分類文字、連線說明展開時只有一個重試按鈕，以及橫向回放的逐張與按秒控制間距。另用隔離測試安裝檢查 0、2、3、6、7 和 128 個 app 的說明，包含同名和讀不到名稱。
- 手機週回顧只顯示一次滿格時數。桌機時間軸以箭頭和活動張數標示跳轉按鈕，保留鍵盤操作。單欄且高度足夠的時間表卡片放大標題和摘要。

## 第十一版的調整

- Astra 6.3 開始的網頁修改由 Opus 5.6 High 接手完成，Android 由 Opus 5.6 High 實作。清單與時間表的卡片一律開詳情，另設「回放」按鈕。首屏摘要縮短，第一張活動卡上移。
- 同意畫面把受保護畫面與耗電限制移到首層，「取消」與「同意」同樣大小並保持間距。權限已開齊時不再跳到系統設定。分類編輯改為名稱與顏色同列。
- 同步診斷頁不再單獨套用深色，與其他頁面一致。
- 測試中發現並修正三處本版回歸：320 × 568 時回放收合按鈕被日期列遮住、續播後的無障礙名稱漏掉畫面文字、Android 分類欄位下緣被裁切。最後一處新增控制項裁切檢查。

## 第十二版的調整

- 由 Opus 5.6 High 完成網頁與 Android。依三方案量測結果，手機網頁把日期與工具合成一列，兩端的回放把五個移動鍵對稱排在播放鍵兩側。
- Android 同意視窗加入「也記錄截圖」開關，預設與原本相同。隔離測試安裝確認只選文字時不會保存截圖授權，並已撤回。沒有取得 Android 系統權限，也沒有實際擷取。
- 合併卡改以時間最長的活動命名，空間用量列出截圖以外的部分，登入說明先講金鑰能做什麼。
- 對照新增 Android 時間表。日回顧的合成資料改為總計與時段一致，網頁空間用量改為合理比例，基準版以相同資料重拍。
- 重拍基準時曾誤用候選版套件，已在提交前發現並全部重拍。之後的腳本會先清除舊圖，並依版本使用正確的套件。

## 第十三版的調整

- 由 Opus 5.6 High 修改。網頁分類視窗在關閉前核對草稿，並以 Esc、×、取消三種方式在兩種寬度實測。Android 的引導、首次同意與分類編輯把主要按鈕固定在底部。
- 同意視窗的條款隨「也記錄截圖」更新，隔離測試安裝會檢查關閉後沒有殘留的截圖敘述。
- 時間表的混合卡依分類時段分色，回放說明改寫，常用 app 改用單色長條。手機網頁登入省略介紹段落，寬螢幕仍保留。
- 兩位 Claude Opus 5.6 High 分別做 Android 與網頁的唯讀程式複審，都要求修正，提出 14 項問題和 2 項待確認，已全部處理。包括連按 Escape 仍會先詢問、儲存中不再顯示可放棄、等待後續時清單變空不再卡住、同意文字依 Android 權限說明是否立即開始、分類編輯頁不再能從分頁列直接離開，以及 Gemini 換模型時保留同一服務的金鑰。
- 網頁播放器的對照圖改為等定位完成後再操作。先前部分桌機圖的播放列被切掉，是截圖腳本提早點擊所致。

## 交付後的修正（2026-12-26）

Android 分類儲存另外修正兩項：

- 伺服器上的分類與規則若和草稿完全相同，直接視為已儲存。名稱、顏色、角色、規則條件、啟用狀態與順序都須一致，有任何不同仍先比較並由使用者確認是否取代。
- 等待伺服器回應時暫停編輯、取消和試算，避免成功後丟掉剛輸入的內容。失敗時恢復原本的欄位與焦點。

Android 16 模擬器以本機合成伺服器檢查九種情況：旋轉後重試自己存好的內容、他人改過分類、只有規則不同、只有其他設定變動、分類仍在使用、讀取最新設定失敗後重試、慢速儲存時輸入、慢速儲存時取消，以及儲存失敗。修正前重現假衝突、輸入遺失，以及對已送出的修改詢問是否放棄。修正後全部通過，原有的旋轉、深色模式與試算頁草稿還原也通過。

|畫面|修正前 `ebebb9e8`|修正後|
|---|---|---|
|自己存好的分類，旋轉後再按儲存|![分類重試 修正前](fix/before-category-retry.webp)|![分類重試 修正後](fix/after-category-retry.webp)|

兩張圖使用同一部模擬器、同一組合成資料與相同步驟，橫向 2400 × 1080。重拍的分類編輯與試算畫面只有返回鍵的焦點底色不同，版面與文字相同，因此沿用原有的 129 組對照。以下測試數字為修正後的結果。這項修正沒有重新評分。

## 驗證結果

- 在 830 和 1440 px 建立三張 20 至 22 分鐘的重疊卡片，檢查完整標題仍在卡片內。由「資料」捲到底部後核對「說明」的目前位置，並且驗證首次設定已儲存 AI 但測試失敗時，保留錯誤及重試操作，導引更新為「下一步」。
- 原生範例問題只填入草稿，需再按送出。專用測試安裝檢查點選後內容與焦點留在輸入框，沒有建立 AI 請求。另測試清單未變更與變更後取消兩條路徑，授權版本均維持原值。實際清除待傳資料沒有列入測試。
- 以 1440、830、390 和 320 px 檢查時間表、鍵盤操作、搜尋回應倒序及設定。模擬更換 AI 服務並啟用圖片支援，儲存成功後讓連線測試回傳 502。確認再次開啟自動整理時顯示新模型與截圖範圍，送出的識別碼與測試的服務一致。未呼叫外部模型。
- 1366、390 和 320 px 另測閱讀位置、編輯儲存、背景更新。45 項網頁回放測試通過。清單與時間表另檢查點卡片只開詳情、按「回放」才播放，以及收合後焦點回到原按鈕。
- Android 16 模擬器驗證空白日返回、連線失敗後重試、搜尋後返回、更新後聚焦同群組的第二筆、週回顧日期定位。另以隔離的本機測試套件檢查暫停時回放開關仍勾選、可撤回，以及再次同意前顯示錄製清單、取消後未授權。
- Android 277 項單元測試通過，Debug、Sandbox 組建通過，兩種 lint 各有 0 個錯誤、48 項警告。其中 6 項涉及主動移動無障礙焦點。第十版的段落跳轉改用一般輸入焦點。另有 3 項涉及觸控點擊，仍需實機讀屏驗證。Rust 格式與 Clippy 檢查通過，116 項測試通過，1 項忽略。cargo audit 完成，列出 6 個相依套件警告，涵蓋停止維護與撤回發布的版本。
- 對照共 129 組。258 張圖逐一核對原始 PNG 像素及尺寸，未含 EXIF、XMP 或 IPTC。1 組前後像素相同，保留作為回歸對照。

## 對照與重現

- [網頁基準](web/before/)和[網頁改版](web/after/)各 41 個情境，每個情境有 1440 × 960 與 390 × 844 兩種尺寸。Chromium 固定繁中、Asia/Taipei、2026-12-23 16:30，減少動畫。檔名使用寬度與情境名稱。所有請求均由測試攔截，只對虛構來源提供讀取回應及指定的模擬寫入，回放使用程式繪製的合成花園筆記，分類色採用伺服器預設值。
- [Android 基準](native/before/)和[Android 改版](native/after/)各 47 個情境。使用同一部 Android 16 模擬器、同一套合成資料與腳本，直向 1080 × 2400，橫向 2400 × 1080。對話框以視窗本身的大小輸出。時間、游標與播放進度可能因執行時刻略有不同。這些是原生 View 的繪圖輸出，未包含系統鍵盤、通知和系統授權畫面。
- 使用無損 WebP 儲存原尺寸畫面。兩端都沒有把範例日誌放入產品。圖中出現的活動、伺服器、模型、時間與裝置狀態均來自測試。
- 在已安裝 Playwright 和 Chromium 的環境從專案根目錄執行以下命令。輸出放在一次性目錄。

```sh
proof=$(mktemp -d)
git archive 79841f1 server/web | tar -x -C "$proof"
export PLAYWRIGHT_MODULE=playwright
node scripts/fixtures/ui-surfaces.cjs "$proof/before" "$proof/server/web"
node scripts/fixtures/ui-surfaces.cjs "$proof/after"
WIDTH=320 LARGE_TEXT=yes node scripts/fixtures/ui-surfaces.cjs "$proof/large"
node scripts/fixtures/replay-continuation.cjs
```

Android 使用 `-PpocketlogInstrumentationBuildType=sandbox -PpocketlogStartupFixture=true` 建構測試 APK。基準的產品程式保留原樣，帶入相同的測試畫面渲染邏輯，略過需要改版功能的斷言。在未連線的專用模擬器上對 UiSnapshotInstrumentation 使用 `-e synthetic yes`，分別搭配 `-e surfaces yes` 和 `-e navigation yes`。另在一次性套件副本配合 ReplayPeriodFixture 的測試套件檢查，以 `-e periodFixture yes` 驗證回放。自第九版起，清單與授權對照使用本機專用套件，在沒有系統使用情況權限的模擬器預置系統內建的時鐘和日曆（畫面依模擬器語言顯示英文名稱），兩版以相同清單重拍，截取確認視窗後展開完整說明並按取消，再還原偏好。此步驟未整合至一般測試安裝。沒有重設既有安裝。

## 測試限制

- 320 px 另設根字級 30 px，與系統字級或整頁放大有差異。axe-core 在 320、390、1440 px 各抽測 15 個畫面。未發現自動規則違規仍需視障使用者及讀屏工具實測。
- 閱讀位置、編輯與背景更新檢查另使用專案 timeline-review 的測試資料，攔截回應並固定在 2026-12-13 19:30。每種寬度驗證 9 次模擬寫入。未送出實際修改、刪除或 AI 請求。
- 原生選取器檢查需要開啟防截圖偏好，預設關閉時原測試會報錯。在獨立測試安裝開啟此偏好後通過。使用時段模式另以本地測試程式預置 App 內的畫面授權旗標，檢查取消保留原選擇、確認關閉畫面及連續記錄、截圖不再生效。沒有授予系統擷取權限。沒有測試實際清除私人資料。
- 基準回放曾在長片跳轉逾時，重跑完整通過。較舊的 inlineFrames 測試未能找到現行回放控制項，未列為通過。此處的原生回放證據採用 periodFixture。
- 調整鍵盤收合時機時，兩版曾在返回空白日找不到按鈕，改版曾在重繪後失焦。截圖腳本在搜尋返回檢查後收合鍵盤，改版另等待實際按鈕和焦點就緒，再驗證更新前後的焦點與可見範圍。兩版導覽重跑通過，無法排除模擬器時序造成的間歇問題。
- 截圖是代表性狀態，沒有覆蓋每一條流程。回放五個畫面在第十三版重新執行。原生回放時間和進度依執行當下而定。離線活動卡按元件實際尺寸擷取，寬度固定為 941 px。回放改為獨立按鈕後，卡片高度為 362 px，基準為 356 px。內嵌播放器與片段缺口兩圖的控制列少一行擷取時刻，高度由 1901 變為 1851 px，寬度相同。授權確認視窗同寬 1024 px，加入清單和可展開的保存說明後，高度由 1114 增至 2163 px。均未裁切或拉伸。登入、系統權限、真實資料同步和外部服務未作端對端測試。電量、實機 TalkBack 和實際全天候記錄仍待驗證。

## 相同任務比較

在同一台 Android 16 模擬器上比較第七版（`7a09b3f`）與第八版（`cbeadaf`）。採用同組合成資料和相同視窗尺寸。這是畫面檢查和自動操作的結果，沒有招募受試者，也沒有量測真人完成時間。

|任務|第七版|第八版|取捨|
|---|---|---|---|
|未連線時判斷三天後還能補傳什麼|啟動及同意首屏沒有待傳時限。同步診斷列出 24 與 72 小時。|分開說明一般截圖和回放副本，但未說明待傳時限。原本首屏可見的同意按鈕需要捲動。|保留兩種保存方式的區別。兩版都未能在首次同意前說清手機待傳期限。|
|重新開啟畫面記錄，確認範圍後取消|對話框直接列套件名稱。取消未開啟記錄。|顯示名稱與套件，標出同名與無法辨識者。取消仍未開啟記錄。|採用有名稱的清單。首次沒有清單時，兩版都先要求畫面授權再選 app，還要比較先選 app 的流程。|
|在密集清單辨識可播放卡片和有缺口的回放進度|用三角圖示表示回放，進度兩端僅列 12 秒與 23 秒。|回放與詳情各有文字，進度列為已播 12 秒、全長 23 秒，另列 1 處空檔。|保留文字標示。離線卡的資訊列可能增加一行，橫向播放器兩側仍偏窄。|
|辨識分類和更改顏色|收合時只見色條，規則編輯要輸入色碼。|收合時可讀分類名與占比，色票只更新草稿，仍可手動輸入。|保留文字與色票。學習和休息的預設顏色仍相近。|

手機的畫面擷取最多待傳 72 小時，其他待傳資料最多 24 小時。隔離、重試不延長期限，過期就不再上傳。這是 [RecordingRules](../../../android/app/src/main/java/tw/skyhong/pocketlog/RecordingRules.kt) 與 [JournalQueue](../../../android/app/src/main/java/tw/skyhong/pocketlog/JournalQueue.kt) 定義的上限，與伺服器保存及回放副本不同。

## 第九版的任務比較

延續上表的任務，第八版使用已保存的原生和網頁畫面，第九版在相同模擬器上重做。另在 390 × 844 的手機網頁比較導覽。原生搜尋結果會隨測試執行時刻變化，只比較焦點和可用視窗，不比較筆數。下表記錄畫面和操作結果，沒有推算真人完成時間。

|任務|第八版|第九版|選擇依據|
|---|---|---|---|
|離線三天後確認可補傳的資料|得離開記錄流程，到同步診斷查期限。|首次使用與記錄首屏列出畫面擷取最多 72 小時、其他待傳資料 24 小時，並說明過期不再補傳。可直接跳到保存說明。|採用首屏摘要。即使仍在手機時間軸看得到文字，也能在同意前知道補傳有期限。|
|確認範圍並拒絕畫面記錄|空清單時先要求同意，之後才選 app。|未選或全部排除時先選 app。取消儲存不改清單，儲存也不會順帶授權。有清單時先列出 app，進入確認後仍能取消。|採用先選後同意。多一次範圍確認，換取能在授權前核對清單，並保留只記時段的路徑。|
|在活動中找到回放並查閱進度|已有文字標示，但橫向播放器的計時接近邊緣。|保留回放標籤、缺口和跳轉擷取時間，橫向計時增加內距。|保留擷取時間以便對照日誌，另驗證橫向計時文字完整可見及左右留白。|
|辨識學習和休息|兩個分類都是淺綠色，亮度對比約 1.02 比 1。|學習預設為靛藍，與休息約 3.38 比 1，分類名仍可見。|沿用使用者已儲存的分類色。調整預設值與離線色票，不以顏色單獨傳達分類。|
|受邀使用者查閱登入方式|先展開金鑰說明，再選擇身分。|金鑰欄前直接列出三種情境，選擇受邀後只顯示對應說明。|少一次展開，不需閱讀架設指令。|
|手機上跨區查看設定|深入頁面後需要回到頁首找各區。|六區導覽跟隨捲動，依實際高度預留標題空間。|採用隨頁導覽。另檢查窄螢幕放大字級後區段標題未被蓋住。|

## 第十版的任務比較

以第九版（`1ac492a`）為對照，使用同一組合成情境。網頁由 Chromium 實際執行，原生端檢查 Android View 及其無障礙描述。這些檢查不代表真人操作結果。

|任務|第九版|第十版|選擇依據|
|---|---|---|---|
|辨認 Notes 合併卡中的兩種活動|圓點使用首筆的工作分類色，沒有另一分類的文字。|使用中性圓點，顯示混合分類和名稱，無障礙描述也包含「工作」及「學習」。|避免把整段時間歸給第一個分類。明細仍可分別查看每筆。|
|未授權時檢視所選 app 與 AI 傳送條件後取消|主按鈕預告同意並開設定，接著才打開確認視窗。AI 說明在下方。|先按「檢視說明」，確認視窗列出擷取、期限、AI、自動整理的限制，還可展開保存詳情。取消後沒有授權。|按鈕描述眼前這一步。未選或全部排除時，仍須先調整範圍。|
|暫停後逐張查看，再跳過五秒|橫向的兩個逐張按鈕相接，擷取時刻靠近播放鍵。|逐張按鈕彼此分開，另以底色區隔按秒控制，保留目標擷取時刻。|依[既有回放驗收](../REPLAY_ACCEPTANCE.md)保留直接操作。暫停後不用開選單，跳過的播放秒數與目標擷取時刻可對照。|
|在手機和桌機換關鍵字|須先展開時間範圍，再更改關鍵字。|結果頁直接輸入新詞。變更範圍後標明舊結果的條件，停用沿用舊條件的按鈕。|少一次展開。測試先搜「花園」再改「雨傘」，也核對先送的回應晚到時不會覆蓋新結果。|
|替分類換色|顯示十六進位色碼欄和色票入口。|從具名色票選色，需要時再展開色碼欄。|選色只改草稿。手動輸入仍可用，原有自訂色不會被改寫。|
|檢查連線後重試|展開說明同時出現兩個重試按鈕。|收合時用上方按鈕，展開後只顯示步驟末端的按鈕。|同時只看見一個重試入口，收合會回到原按鈕。|

## 第十一版的任務比較

以第十版（`2fdf9cc`）為對照，沿用同一組合成情境。網頁由 Chromium 實際執行，原生端檢查 Android View 及其無障礙描述。這些檢查不代表真人操作結果。

|任務|第十版|第十一版|選擇依據|
|---|---|---|---|
|只想看活動詳情|清單中可回放的卡片點了會播放，其他卡片開詳情。網頁時間表則同時開詳情並播放。|兩端的清單與時間表都由卡片開詳情，另設「回放」按鈕，仍是一按即播。|相同外觀的卡片有相同結果。測試確認開詳情時沒有播放器，再按「回放」才開始。|
|打開今天就看到活動|390 px 網頁的第一張卡約在畫面高度的 50%。|390 × 844 的第一張卡在 354 px，約 42%。摘要、分類條和連線狀態合併成較矮的區塊。|摘要資訊全部保留，跳至首張仍可使用。|
|決定是否同意畫面記錄|「受保護畫面仍會留下文字」和耗電未實測只在展開後可見。取消與同意是純文字。|兩項都移到首層，兩個選項使用相同大小與底色。|同意前能看到限制，也不以視覺份量偏向同意。|
|權限已開齊時同意|仍會跳到 Android 輔助使用設定。|直接開始並回到流程，缺少權限時才開設定。|少一次沒有必要的跳轉。以程式路徑核對，沒有授予真實系統權限。|
|修改 AI 服務與自動化|同一視窗混用需儲存的欄位與立即生效的開關，沒有說明。|分成兩區，各自標明「測試並儲存」或「開關各自生效」。|避免誤以為開關還沒儲存。|
|編輯多個分類|Android 一屏放不下兩個分類。|名稱與顏色同列，色碼欄從色票清單開啟。|減少捲動，手動色碼仍可使用。|

「讓 AI 看截圖」與「防止截圖」的預設值是產品規格，本版只補充傳送範圍及防截圖的說明。暫停後逐張查看是[既有回放驗收](../REPLAY_ACCEPTANCE.md)的要求，因此保留。

## 第十二版的任務比較

第七至十一版的初評都在 8.0 至 8.2 之間，因此先用同一組合成資料做出三種明顯不同的安排，在 390 × 844 的 Chromium 量測後才實作。數字是畫面量測，不代表真人操作結果。

|任務|A 第十一版|B|C|採用|
|---|---|---|---|---|
|打開手機就看到活動|頁名、日期、摘要、連線狀態各占一列。首張卡在 354 px，完整可見 3 張。|連線狀態併入插圖，首張仍看得到時不顯示「跳至首張」。336 px，3 張。|日期、搜尋和重新整理合成一列，頁名由下方分頁標示。314 px，4 張。|C。實作後首張在 302 px，完整可見 4 張。文字放大或有「返回搜尋結果」時仍用兩列。|
|在回放中移動|逐張鍵在進度列，按秒鍵在播放鍵旁，另印兩個擷取時刻。12 個控制。|五個移動鍵對稱排在播放鍵兩側，只印播放秒數。12 個控制，時刻 0 個。|只留播放與全螢幕，逐張和按秒收進選單。8 個控制，每次多按一下。|B。保留[回放驗收](../REPLAY_ACCEPTANCE.md)的一按操作。目標擷取時刻改在按住、提示文字和無障礙描述提供。|

其餘任務直接對照第十一版（`82ecaea`）：

|任務|第十一版|第十二版|
|---|---|---|
|只同意文字、不同意截圖|只能全部同意，之後再到設定關閉截圖。|同意視窗內有「也記錄截圖」開關，預設與原本相同。關閉後只授權文字。外層寫明之後在哪裡分別關閉。|
|在忙碌的一天認出做了什麼|合併卡都叫「使用 Notes」，圓點全灰。|以時間最長的活動為標題，其他活動列在下方，圓點依分類分色。|
|結束回放|卡片與播放器各有一個關閉鍵。|播放中只有播放器的關閉鍵，結束後焦點回到原按鈕。|
|弄清楚空間用在哪裡|只列總量和截圖。|另列文字、活動卡與其他資料，並說明調低上限只刪截圖。|
|受邀者登入|欄位說明同時出現擁有者金鑰、64 字元和裝置金鑰。|先說明有金鑰的人能讀取和刪除整本日誌，欄位只說明向誰索取。|
|用時間表看今天|Android 固定從 04:00 畫起，08:30 才有活動時首屏全是空線。|從第一筆活動的整點畫到最後一筆，前段只留一行「04:00–08:00 未記錄」。尚未發生的時段不標未記錄。|

## 第十三版的任務比較

以第十二版（`e53885e`）為對照，優先修正會丟失修改或看不到下一步的問題。畫面與操作由 Chromium 和 Android 16 模擬器實際執行，不代表真人操作結果。

|任務|第十二版|第十三版|
|---|---|---|
|改了分類名稱後按 ×、Esc 或取消|網頁直接關閉，修改不見，沒有提示。|三種關法都先詢問，選擇繼續編輯時內容仍在。沒有變更就直接關閉。儲存與取消固定在視窗底部。|
|Android 開啟分類編輯後直接返回|沒有修改也會問是否放棄。|只有內容不同時才詢問。|
|第一次使用時找到下一步|「繼續」和「同意並繼續」在長內容最後，首屏看不到。|固定在底部。待傳期限移到「保存多久」。|
|只同意文字時讀懂條款|關閉截圖後，條款仍描述截圖。|擷取、AI 與限制三項隨選擇更新。|
|在時間表看出混合時段的分類|混合卡一律灰色。|色條依各分類的實際時間分段，標題寫明另有幾項。|
|理解 45 分鐘為何只播 10 秒|「縮時播放」「跳過 9 處空檔」。|「45 分縮成 10 秒」「9 處沒有記錄，已跳過」。卡片與詳情一致使用「續播」。|
|在 390 px 展開分類明細|連線狀態夾在開關與明細之間。|明細緊接開關，連線狀態在後。|
|看週回顧的常用 app|圓環借用相近的分類色。|改用單色長條，日、週回顧一致。|
|切換「讓 AI 看截圖」|只有文字說明需另外儲存。|改變後立即顯示「尚未儲存」。|

## 2026-12-27 網頁分類儲存重試

使用合成資料讓第一次儲存成功，但中斷回應。再次儲存遇到版本衝突時，網頁會讀取伺服器的最新內容。若分類與規則逐欄、逐項且順序相同，就顯示已儲存並保留伺服器的其他設定。若名稱或規則不同，仍須先比較並確認才可取代。核對時的提示也不再預告表單一定會自動關閉。

Chromium 在桌機與手機重現錯誤，修正後確認沒有送出第三次寫入，重新開啟可看到保存的名稱。另一部裝置修改名稱時，自己的草稿會保留在比較畫面。另測 830 px 和 320 px 大字。這次沒有重新評分。

|同一組合成分類與回應遺失情境|修正前 `4246844a`|修正後|
|---|---|---|
|桌機 1440 × 960|![桌機重試前](fix/before-1440-category-retry.webp)|![桌機重試後](fix/after-1440-category-retry.webp)|
|手機 390 × 844|![手機重試前](fix/before-390-category-retry.webp)|![手機重試後](fix/after-390-category-retry.webp)|

## 時間表、搜尋與 Android 清單

- 桌機開啟第二筆活動後，按時間表的「回放」會播放整段 09:00–09:20。原本只播放 09:10–09:20。測試核對實際請求區間，也確認查詢中斷後再按會重新查詢，暫停後再按仍可續播。下圖播放器使用純黑合成影格。
- 搜尋「雨傘」後，在回應抵達前改輸入「澆水」。舊結果的「繼續搜尋」與「改搜最近 30 天」都會停用，改回「雨傘」才恢復。測試涵蓋延遲回應和連續分頁。
- Android 16 模擬器以合成清單阻擋同步，重現儲存中仍能編輯的問題。修正後，直接儲存與確認後儲存都會鎖住輸入和按鈕，完成後核對排除清單與授權狀態。一般編輯畫面沿用下方原生對照。

|情境|修正前|修正後|
|---|---|---|
|桌機時間表 1280 × 800|![原本只播放子活動](fix/before-1280-period.webp)|![播放所選時段](fix/after-1280-period.webp)|
|桌機搜尋 1440 × 960|![桌機仍可繼續舊搜尋](fix/before-1440-search-draft.webp)|![桌機保護新輸入](fix/after-1440-search-draft.webp)|
|手機搜尋 390 × 844|![手機仍可繼續舊搜尋](fix/before-390-search-draft.webp)|![手機保護新輸入](fix/after-390-search-draft.webp)|

## 同版獨立盲評

|版本|Opus 5.6|Sonnet 5.6|Astra 6.3|Sol 6.2|四人等權平均|
|---|---|---|---|---|---|
|68d9996|503 未評分|503 未評分|7.5|7.2|無法計算|
|3a3b1ac|503 未評分|503 未評分|8.1|7.4|無法計算|
|f1b3176|503 未評分|503 未評分|8.1|7.8|無法計算|
|67fcf0b|503 未評分|503 未評分|8.2|7.8|無法計算|
|4c63533|503 未評分|503 未評分|7.6|7.9|無法計算|
|ff376d9|503 未評分|503 未評分|8.2|7.8|無法計算|
|7a09b3f|8.2|未送審|未送審|未送審|無法計算|
|cbeadaf|8.2|未送審|未送審|未送審|無法計算|
|1ac492a|8.0|未送審|未送審|未送審|無法計算|
|2fdf9cc|8.0|未送審|未送審|未送審|無法計算|
|82ecaea|8.1|未送審|待補|待補|無法計算|
|e53885e|8.1|未送審|待補|待補|無法計算|
|72475d5a|8.2|未送審|待補|待補|無法計算|

前六版均邀請四位評審，其中兩位遇到服務限流，缺分未補值。第七版起每版先請 Opus 獨立盲評，未達當時的初評條件就沒有送其他評審。第十一至十三版的設計迭代由 Claude 完成。評審不會收到其他意見、分數或條件。各版採用的門檻曾調整，原始分數都照實保留，沒有重抽或補算平均。Opus 的七次原分介於 8.0 至 8.2，後三版為 8.1、8.1、8.2，因此停止設計迭代，以完成實測與程式複審的第十三版為基礎。評分後另修正 Android 草稿還原、分類重試、儲存中輸入、搜尋與時間表回放。8.2 是 `72475d5a` 的原分，沒有套用到其他版本。

前三版各有 117 組對照。第四版加入網頁自動化與 AI 同意畫面、Android 選取器和空結果。第七版加入兩種寬度的登入身分選擇及暫停確認。第九版新增 Android 畫面授權確認視窗。


## 取捨

- 「讓 AI 看截圖」、同意視窗的「也記錄截圖」與「防止截圖」沿用原本的產品預設值。這次只補上說明，並讓截圖可以單獨關閉。
- 暫停後逐張查看與按秒跳轉都保留一按操作，因此回放控制仍偏多。
- 沒有加入深色主題，保留既有的暖白綠色系。
- 混合時段的卡片以時間最長的活動命名，其他活動列在下方。

## 已知限制

- 最後一版 Opus 原分為 8.2 / 10。評審仍認為 Android 的介紹與授權步驟偏長、首次同意時的待傳刪除提醒對新使用者多餘、時間表的混合卡底色偏灰，以及網頁 AI 設定的儲存按鈕需要捲動才看得到。
- Android 儲存分類途中旋轉手機後若繼續修改，再按儲存時仍會先顯示網站上的版本供比較，因為內容已不同。草稿會保留。
- 搜尋以伺服器儲存的欄位為準，可能找不到 Android 本機翻譯的 app 名稱。
- 未完成真實權限流程、長期離線後補傳及系統讀屏測試。離線手機若錯過暫停，使用者需在該手機關閉自動記錄才能立即停止。

## 逐畫面對照

展開各區查看相同情境。網頁分列桌機和手機，Android 依原生視窗顯示。

<details>
<summary>Web · 登入與導引（9）</summary>

|畫面|桌機 Before|桌機 After|手機 Before|手機 After|
|---|---|---|---|---|
|登入|![登入 桌機 before](web/before/1440-login.webp)|![登入 桌機 after](web/after/1440-login.webp)|![登入 手機 before](web/before/390-login.webp)|![登入 手機 after](web/after/390-login.webp)|
|角色分流|![角色分流 桌機 before](web/before/1440-guide.webp)|![角色分流 桌機 after](web/after/1440-guide.webp)|![角色分流 手機 before](web/before/390-guide.webp)|![角色分流 手機 after](web/after/390-guide.webp)|
|自架|![自架 桌機 before](web/before/1440-guide0.webp)|![自架 桌機 after](web/after/1440-guide0.webp)|![自架 手機 before](web/before/390-guide0.webp)|![自架 手機 after](web/after/390-guide0.webp)|
|受邀|![受邀 桌機 before](web/before/1440-guide1.webp)|![受邀 桌機 after](web/after/1440-guide1.webp)|![受邀 手機 before](web/before/390-guide1.webp)|![受邀 手機 after](web/after/390-guide1.webp)|
|連接手機|![連接手機 桌機 before](web/before/1440-guide2.webp)|![連接手機 桌機 after](web/after/1440-guide2.webp)|![連接手機 手機 before](web/before/390-guide2.webp)|![連接手機 手機 after](web/after/390-guide2.webp)|
|無法連線|![無法連線 桌機 before](web/before/1440-down.webp)|![無法連線 桌機 after](web/after/1440-down.webp)|![無法連線 手機 before](web/before/390-down.webp)|![無法連線 手機 after](web/after/390-down.webp)|
|記錄範圍|![記錄範圍 桌機 before](web/before/1440-intro0.webp)|![記錄範圍 桌機 after](web/after/1440-intro0.webp)|![記錄範圍 手機 before](web/before/390-intro0.webp)|![記錄範圍 手機 after](web/after/390-intro0.webp)|
|AI選項|![AI選項 桌機 before](web/before/1440-intro1.webp)|![AI選項 桌機 after](web/after/1440-intro1.webp)|![AI選項 手機 before](web/before/390-intro1.webp)|![AI選項 手機 after](web/after/390-intro1.webp)|
|連接步驟|![連接步驟 桌機 before](web/before/1440-intro2.webp)|![連接步驟 桌機 after](web/after/1440-intro2.webp)|![連接步驟 手機 before](web/before/390-intro2.webp)|![連接步驟 手機 after](web/after/390-intro2.webp)|

</details>

<details>
<summary>Web · 時間軸與回放（6）</summary>

|畫面|桌機 Before|桌機 After|手機 Before|手機 After|
|---|---|---|---|---|
|清單|![清單 桌機 before](web/before/1440-timeline.webp)|![清單 桌機 after](web/after/1440-timeline.webp)|![清單 手機 before](web/before/390-timeline.webp)|![清單 手機 after](web/after/390-timeline.webp)|
|分類展開|![分類展開 桌機 before](web/before/1440-breakdown.webp)|![分類展開 桌機 after](web/after/1440-breakdown.webp)|![分類展開 手機 before](web/before/390-breakdown.webp)|![分類展開 手機 after](web/after/390-breakdown.webp)|
|時間表|![時間表 桌機 before](web/before/1440-grid.webp)|![時間表 桌機 after](web/after/1440-grid.webp)|![時間表 手機 before](web/before/390-grid.webp)|![時間表 手機 after](web/after/390-grid.webp)|
|時段回放|![時段回放 桌機 before](web/before/1440-replay.webp)|![時段回放 桌機 after](web/after/1440-replay.webp)|![時段回放 手機 before](web/before/390-replay.webp)|![時段回放 手機 after](web/after/390-replay.webp)|
|詳情|![詳情 桌機 before](web/before/1440-detail.webp)|![詳情 桌機 after](web/after/1440-detail.webp)|![詳情 手機 before](web/before/390-detail.webp)|![詳情 手機 after](web/after/390-detail.webp)|
|編輯|![編輯 桌機 before](web/before/1440-edit.webp)|![編輯 桌機 after](web/after/1440-edit.webp)|![編輯 手機 before](web/before/390-edit.webp)|![編輯 手機 after](web/after/390-edit.webp)|

</details>

<details>
<summary>Web · 搜尋與回顧（5）</summary>

|畫面|桌機 Before|桌機 After|手機 Before|手機 After|
|---|---|---|---|---|
|搜尋|![搜尋 桌機 before](web/before/1440-search.webp)|![搜尋 桌機 after](web/after/1440-search.webp)|![搜尋 手機 before](web/before/390-search.webp)|![搜尋 手機 after](web/after/390-search.webp)|
|搜尋結果|![搜尋結果 桌機 before](web/before/1440-hits.webp)|![搜尋結果 桌機 after](web/after/1440-hits.webp)|![搜尋結果 手機 before](web/before/390-hits.webp)|![搜尋結果 手機 after](web/after/390-hits.webp)|
|查無結果|![查無結果 桌機 before](web/before/1440-miss.webp)|![查無結果 桌機 after](web/after/1440-miss.webp)|![查無結果 手機 before](web/before/390-miss.webp)|![查無結果 手機 after](web/after/390-miss.webp)|
|日回顧|![日回顧 桌機 before](web/before/1440-review.webp)|![日回顧 桌機 after](web/after/1440-review.webp)|![日回顧 手機 before](web/before/390-review.webp)|![日回顧 手機 after](web/after/390-review.webp)|
|週回顧|![週回顧 桌機 before](web/before/1440-week.webp)|![週回顧 桌機 after](web/after/1440-week.webp)|![週回顧 手機 before](web/before/390-week.webp)|![週回顧 手機 after](web/after/390-week.webp)|

</details>

<details>
<summary>Web · 設定（8）</summary>

|畫面|桌機 Before|桌機 After|手機 Before|手機 After|
|---|---|---|---|---|
|總覽|![總覽 桌機 before](web/before/1440-settings.webp)|![總覽 桌機 after](web/after/1440-settings.webp)|![總覽 手機 before](web/before/390-settings.webp)|![總覽 手機 after](web/after/390-settings.webp)|
|記錄|![記錄 桌機 before](web/before/1440-settings-record.webp)|![記錄 桌機 after](web/after/1440-settings-record.webp)|![記錄 手機 before](web/before/390-settings-record.webp)|![記錄 手機 after](web/after/390-settings-record.webp)|
|暫停確認|![暫停確認 桌機 before](web/before/1440-pause.webp)|![暫停確認 桌機 after](web/after/1440-pause.webp)|![暫停確認 手機 before](web/before/390-pause.webp)|![暫停確認 手機 after](web/after/390-pause.webp)|
|AI|![AI 桌機 before](web/before/1440-settings-ai.webp)|![AI 桌機 after](web/after/1440-settings-ai.webp)|![AI 手機 before](web/before/390-settings-ai.webp)|![AI 手機 after](web/after/390-settings-ai.webp)|
|分類|![分類 桌機 before](web/before/1440-settings-categories.webp)|![分類 桌機 after](web/after/1440-settings-categories.webp)|![分類 手機 before](web/before/390-settings-categories.webp)|![分類 手機 after](web/after/390-settings-categories.webp)|
|連線與裝置|![連線與裝置 桌機 before](web/before/1440-settings-devices.webp)|![連線與裝置 桌機 after](web/after/1440-settings-devices.webp)|![連線與裝置 手機 before](web/before/390-settings-devices.webp)|![連線與裝置 手機 after](web/after/390-settings-devices.webp)|
|資料|![資料 桌機 before](web/before/1440-settings-data.webp)|![資料 桌機 after](web/after/1440-settings-data.webp)|![資料 手機 before](web/before/390-settings-data.webp)|![資料 手機 after](web/after/390-settings-data.webp)|
|說明|![說明 桌機 before](web/before/1440-settings-help.webp)|![說明 桌機 after](web/after/1440-settings-help.webp)|![說明 手機 before](web/before/390-settings-help.webp)|![說明 手機 after](web/after/390-settings-help.webp)|

</details>

<details>
<summary>Web · 設定視窗（8）</summary>

|畫面|桌機 Before|桌機 After|手機 Before|手機 After|
|---|---|---|---|---|
|服務與模型|![服務與模型 桌機 before](web/before/1440-ai-setup.webp)|![服務與模型 桌機 after](web/after/1440-ai-setup.webp)|![服務與模型 手機 before](web/before/390-ai-setup.webp)|![服務與模型 手機 after](web/after/390-ai-setup.webp)|
|自動整理|![自動整理 桌機 before](web/before/1440-automation.webp)|![自動整理 桌機 after](web/after/1440-automation.webp)|![自動整理 手機 before](web/before/390-automation.webp)|![自動整理 手機 after](web/after/390-automation.webp)|
|AI傳送確認|![AI傳送確認 桌機 before](web/before/1440-ai-consent.webp)|![AI傳送確認 桌機 after](web/after/1440-ai-consent.webp)|![AI傳送確認 手機 before](web/before/390-ai-consent.webp)|![AI傳送確認 手機 after](web/after/390-ai-consent.webp)|
|輸出語言|![輸出語言 桌機 before](web/before/1440-language.webp)|![輸出語言 桌機 after](web/after/1440-language.webp)|![輸出語言 手機 before](web/before/390-language.webp)|![輸出語言 手機 after](web/after/390-language.webp)|
|分類規則|![分類規則 桌機 before](web/before/1440-categories-edit.webp)|![分類規則 桌機 after](web/after/1440-categories-edit.webp)|![分類規則 手機 before](web/before/390-categories-edit.webp)|![分類規則 手機 after](web/after/390-categories-edit.webp)|
|裝置金鑰|![裝置金鑰 桌機 before](web/before/1440-devices-manage.webp)|![裝置金鑰 桌機 after](web/after/1440-devices-manage.webp)|![裝置金鑰 手機 before](web/before/390-devices-manage.webp)|![裝置金鑰 手機 after](web/after/390-devices-manage.webp)|
|空間上限|![空間上限 桌機 before](web/before/1440-storage.webp)|![空間上限 桌機 after](web/after/1440-storage.webp)|![空間上限 手機 before](web/before/390-storage.webp)|![空間上限 手機 after](web/after/390-storage.webp)|
|刪除確認|![刪除確認 桌機 before](web/before/1440-delete.webp)|![刪除確認 桌機 after](web/after/1440-delete.webp)|![刪除確認 手機 before](web/before/390-delete.webp)|![刪除確認 手機 after](web/after/390-delete.webp)|

</details>

<details>
<summary>Web · 時間軸例外（5）</summary>

|畫面|桌機 Before|桌機 After|手機 Before|手機 After|
|---|---|---|---|---|
|尚無資料|![尚無資料 桌機 before](web/before/1440-empty.webp)|![尚無資料 桌機 after](web/after/1440-empty.webp)|![尚無資料 手機 before](web/before/390-empty.webp)|![尚無資料 手機 after](web/after/390-empty.webp)|
|待整理|![待整理 桌機 before](web/before/1440-pending.webp)|![待整理 桌機 after](web/after/1440-pending.webp)|![待整理 手機 before](web/before/390-pending.webp)|![待整理 手機 after](web/after/390-pending.webp)|
|資料不完整|![資料不完整 桌機 before](web/before/1440-partial.webp)|![資料不完整 桌機 after](web/after/1440-partial.webp)|![資料不完整 手機 before](web/before/390-partial.webp)|![資料不完整 手機 after](web/after/390-partial.webp)|
|讀取失敗|![讀取失敗 桌機 before](web/before/1440-error.webp)|![讀取失敗 桌機 after](web/after/1440-error.webp)|![讀取失敗 手機 before](web/before/390-error.webp)|![讀取失敗 手機 after](web/after/390-error.webp)|
|載入中|![載入中 桌機 before](web/before/1440-loading.webp)|![載入中 桌機 after](web/after/1440-loading.webp)|![載入中 手機 before](web/before/390-loading.webp)|![載入中 手機 after](web/after/390-loading.webp)|

</details>

<details>
<summary>Android · 初次使用與授權（12）</summary>

|畫面|Android Before|Android After|
|---|---|---|
|首次使用|![首次使用 Android before](native/before/first-run.webp)|![首次使用 Android after](native/after/first-run.webp)|
|連線|![連線 Android before](native/before/setup.webp)|![連線 Android after](native/after/setup.webp)|
|記錄範圍|![記錄範圍 Android before](native/before/intro0.webp)|![記錄範圍 Android after](native/after/intro0.webp)|
|AI選項|![AI選項 Android before](native/before/intro1.webp)|![AI選項 Android after](native/after/intro1.webp)|
|記錄說明|![記錄說明 Android before](native/before/intro2.webp)|![記錄說明 Android after](native/after/intro2.webp)|
|同意說明|![同意說明 Android before](native/before/record0.webp)|![同意說明 Android after](native/after/record0.webp)|
|使用情況存取|![使用情況存取 Android before](native/before/record1.webp)|![使用情況存取 Android after](native/after/record1.webp)|
|未選取的授權步驟|![未選取的授權步驟 Android before](native/before/record2.webp)|![未選取的授權步驟 Android after](native/after/record2.webp)|
|已有清單的授權步驟|![已有清單的授權步驟 Android before](native/before/record3.webp)|![已有清單的授權步驟 Android after](native/after/record3.webp)|
|畫面授權確認|![畫面授權確認 Android before](native/before/consent.webp)|![畫面授權確認 Android after](native/after/consent.webp)|
|選取清單|![選取清單 Android before](native/before/picker.webp)|![選取清單 Android after](native/after/picker.webp)|
|選取無結果|![選取無結果 Android before](native/before/picker-empty.webp)|![選取無結果 Android after](native/after/picker-empty.webp)|

</details>

<details>
<summary>Android · 時間軸與搜尋（12）</summary>

|畫面|Android Before|Android After|
|---|---|---|
|清單|![清單 Android before](native/before/timeline.webp)|![清單 Android after](native/after/timeline.webp)|
|密集活動|![密集活動 Android before](native/before/dense.webp)|![密集活動 Android after](native/after/dense.webp)|
|時間表|![時間表 Android before](native/before/schedule.webp)|![時間表 Android after](native/after/schedule.webp)|
|分類展開|![分類展開 Android before](native/before/expanded.webp)|![分類展開 Android after](native/after/expanded.webp)|
|長文詳情|![長文詳情 Android before](native/before/long.webp)|![長文詳情 Android after](native/after/long.webp)|
|編輯|![編輯 Android before](native/before/edit.webp)|![編輯 Android after](native/after/edit.webp)|
|搜尋|![搜尋 Android before](native/before/search.webp)|![搜尋 Android after](native/after/search.webp)|
|搜尋結果|![搜尋結果 Android before](native/before/hits.webp)|![搜尋結果 Android after](native/after/hits.webp)|
|查無結果|![查無結果 Android before](native/before/miss.webp)|![查無結果 Android after](native/after/miss.webp)|
|命中定位|![命中定位 Android before](native/before/hit-timeline.webp)|![命中定位 Android after](native/after/hit-timeline.webp)|
|返回結果|![返回結果 Android before](native/before/hit-return.webp)|![返回結果 Android after](native/after/hit-return.webp)|
|返回清單|![返回清單 Android before](native/before/search-return.webp)|![返回清單 Android after](native/after/search-return.webp)|

</details>

<details>
<summary>Android · 時段回放（5）</summary>

|畫面|Android Before|Android After|
|---|---|---|
|播放器|![播放器 Android before](native/before/period.webp)|![播放器 Android after](native/after/period.webp)|
|直向全螢幕|![直向全螢幕 Android before](native/before/full.webp)|![直向全螢幕 Android after](native/after/full.webp)|
|橫向全螢幕|![橫向全螢幕 Android before](native/before/landscape.webp)|![橫向全螢幕 Android after](native/after/landscape.webp)|
|片段缺口|![片段缺口 Android before](native/before/gaps.webp)|![片段缺口 Android after](native/after/gaps.webp)|
|離線活動卡|![離線活動卡 Android before](native/before/offline-card.webp)|![離線活動卡 Android after](native/after/offline-card.webp)|

</details>

<details>
<summary>Android · 回顧（5）</summary>

|畫面|Android Before|Android After|
|---|---|---|
|日回顧|![日回顧 Android before](native/before/review.webp)|![日回顧 Android after](native/after/review.webp)|
|週回顧|![週回顧 Android before](native/before/week.webp)|![週回顧 Android after](native/after/week.webp)|
|週末|![週末 Android before](native/before/week-end.webp)|![週末 Android after](native/after/week-end.webp)|
|返回週檢視|![返回週檢視 Android before](native/before/week-return.webp)|![返回週檢視 Android after](native/after/week-return.webp)|
|當日焦點|![當日焦點 Android before](native/before/week-latest-return.webp)|![當日焦點 Android after](native/after/week-latest-return.webp)|

</details>

<details>
<summary>Android · 設定與診斷（8）</summary>

|畫面|Android Before|Android After|
|---|---|---|
|設定|![設定 Android before](native/before/settings.webp)|![設定 Android after](native/after/settings.webp)|
|記錄進階|![記錄進階 Android before](native/before/recordingAdvanced.webp)|![記錄進階 Android after](native/after/recordingAdvanced.webp)|
|記錄及排除|![記錄及排除 Android before](native/before/appListsPage.webp)|![記錄及排除 Android after](native/after/appListsPage.webp)|
|同步診斷|![同步診斷 Android before](native/before/syncHealth.webp)|![同步診斷 Android after](native/after/syncHealth.webp)|
|最近記錄|![最近記錄 Android before](native/before/captureDiagnostics.webp)|![最近記錄 Android after](native/after/captureDiagnostics.webp)|
|規則編輯|![規則編輯 Android before](native/before/rules.webp)|![規則編輯 Android after](native/after/rules.webp)|
|規則試算|![規則試算 Android before](native/before/preview.webp)|![規則試算 Android after](native/after/preview.webp)|
|使用說明|![使用說明 Android before](native/before/helpPage.webp)|![使用說明 Android after](native/after/helpPage.webp)|

</details>

<details>
<summary>Android · 空白與失敗復原（5）</summary>

|畫面|Android Before|Android After|
|---|---|---|
|空白日期|![空白日期 Android before](native/before/empty.webp)|![空白日期 Android after](native/after/empty.webp)|
|載入中|![載入中 Android before](native/before/loading.webp)|![載入中 Android after](native/after/loading.webp)|
|讀取失敗|![讀取失敗 Android before](native/before/error.webp)|![讀取失敗 Android after](native/after/error.webp)|
|連線說明|![連線說明 Android before](native/before/connection.webp)|![連線說明 Android after](native/after/connection.webp)|
|重試|![重試 Android before](native/before/retry.webp)|![重試 Android after](native/after/retry.webp)|

</details>
