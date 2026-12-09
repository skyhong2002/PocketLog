VERDICT: CHANGES

基準：25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35（依委派說明，已 fetch 的 origin/main）。審查 HEAD：84d1c3cd1f9c5fdf085f08a6c3bb6887af7fabbb，加工作目錄修改。依指定 git diff 與 git status 審查完整 scoped 行為差異，並讀取 scoped 未追蹤 Kotlin、Java 與腳本。只審查；未修改來源、提交、推送、評論 PR 或開啟子代理。

S1 — blocker — android/app/src/main/java/tw/skyhong/pocketlog/SyncEngine.kt:403
離線活動卡搜尋實際也搜尋尚未整理的本機畫面原文，超出明訂範圍。
證據：cachedCards() 將 LocalTimeline.render() 的所有 cards 納入搜尋。LocalTimeline.recordObservation() 直接把 body.text 寫入本機卡的 summary；TimelineSearch.localPage():32 又搜尋每張卡的 summary，沒有排除 local_record。用目前已編譯的實際類別執行最小案例：只記錄一筆 text="raw-only-needle" 的 observation，完全沒有任何伺服器卡；render → localPage("raw-only-needle") 仍回傳 id=capture-raw、local_record=true、summary="raw-only-needle"。這與搜尋畫面的「原始畫面文字…不會被搜尋」及本次 raw-content search 排除項直接相反，線上同一查詢也不會得到這筆尚未整理的 observation。
最小修正：搜尋使用的資料集只保留保存的伺服器卡（至少排除 local_record），再套用待傳卡片修改；本機原始證據仍可保留在時間軸／回顧既有用途，不需改動擷取。

S2 — should — android/app/src/main/java/tw/skyhong/pocketlog/MainActivity.kt:1059
編輯第二批搜尋結果後，刷新只保留第一批，會丟失正在讀取的卡片與閱讀位置。
證據：每次 startSearch() 都把 searchRefresh 設成沒有 existing、cursor、scanned 的新搜尋；saveCard():1807–1811 儲存後呼叫它。以本次 53 張可命中的保存卡即可確定重現：首次顯示 50 張 → 繼續搜尋顯示 53 張 → 編輯第 53 張且保持查詢仍命中 → 刷新重新從頭只取 50 張。pendingCardFocus 的 id 已不在頁面，原 scrollY 也被較短頁面夾住；使用者得再按繼續搜尋。離線路徑同樣如此，無須網路時序。
最小修正：保留當前搜尋的已載入結果與游標，儲存後在該狀態套用修改；若要重查，至少恢復原本已載入的範圍後再還原位置／焦點，不要固定重設為第一批 50 張。

S3 — should — android/app/src/main/java/tw/skyhong/pocketlog/MainActivity.kt:1083
有網路但修改仍在上傳佇列時，搜尋編輯後會立即顯示舊內容，並可讓下一次編輯覆蓋剛才的修改。
證據：saveCard() 只等待 SyncEngine.enqueue()，隨即呼叫上述 searchRefresh；fetchSearch() 的成功 API 分支直接 cards += cardsOf(data)，沒有 readTimeline()／cachedCards() 的 PendingCardEdits.overlay。這不只是競態：RecordingSettings.wifiOnly 預設 true；在行動網路可成功讀取 API，但上傳受 UNMETERED 限制，修改會持續待傳。搜尋 app 名稱、修改某卡標題後返回，GET 仍回傳舊標題，畫面卻已提示「已儲存修改」；接著改分類會用該舊標題／摘要排入另一筆完整 /v1/cards 寫入，之後會覆蓋前一筆文字修正。
最小修正：讓成功的線上搜尋結果也套用同一目的地的待傳卡片修改，並依修改後的欄位套用查詢／分類條件；保留 pending 狀態直到 ACK。

S4 — should — server/web/app.js:610
Web 週回顧的「主要為」分類忽略時間重疊優先權，會與 Android 和伺服器回顧相反。
證據：新增的 topCategories 使用 metrics().totals，該函式把各卡的時間直接累加，沒有套用 server/src/journal.rs category_totals 或 Android CardCapture.categoryIntervals 的 user／screen／raw 優先權。直接執行目前匯出的 weekActivityRows()：同 app 一張 app_only work 20 分鐘，加一張前 14 分鐘 source=user、screen_derived=true 的 learning 卡，輸出 total=20 分鐘、topCategories=[work]。既有歸屬規則則是 learning=14 分鐘、work=6 分鐘，主要分類應為 learning。這兩張部分覆蓋的卡會同時存在於真實 /v1/timeline；只有完整覆蓋的 app_only 才會被隱藏。
最小修正：主要分類使用與伺服器／Android 相同的時間歸屬優先權後再排名；不需改動 API 或擷取。

S5 — nit（基準已有，非本次新增阻擋項）— android/app/src/main/java/tw/skyhong/pocketlog/MainActivity.kt:1094
稀疏搜尋跨多個 API 回應時，固定 limit=50 配上 take(target) 可漏掉已越過游標的命中卡。
證據：第一個 API 回應掃描 2,000 筆只命中 1 張且有 cursor；下一個回應命中 50 張且 next_cursor=null。迴圈收到 51 張，take(50) 丟掉最後一張，但 cursor 已為 null，畫面宣稱完整搜尋且無法接續。已用這兩個合法回應依現有迴圈核對，得到 received=51、displayed=50、lost=1、cursor=null。比對基準後確認舊版已有相同問題；本次改動保留它。
最小修正：API limit 使用 target-cards.size（Web searchActivities 已採此方式），或不要截斷已接收的命中卡。

驗證／限制：已讀 README.md、docs/SECURITY.md 與相關呼叫者；git diff --check 通過。以既有 Android 編譯類別執行 scratch Java 案例確認 S1 與分類優先權；以目前 Web 模組執行 Node 案例確認 S4；S2、S3 依完整呼叫鏈與明確網路政策核對，未操作使用者裝置。未重跑委派方已提供的完整 Rust／Android 建置與測試。沒有用畫面評分或尚未完成的 UI 證明取代程式行為審查。

ACK／GET 檢查：目的地綁定、ACK 不更新 envelope.at、以 stored_start_ms 排序的離線游標，在已讀到的正常保存副本路徑中未另找到需阻擋的新問題。上述 S5 已明確與基準區分。

用量：未知；目前工具／執行環境未提供本次模型 token 或費用統計。
未提供新 commit ID：本次明確限定唯讀審查，禁止提交；僅寫入本 scratch 報告及外部最小重現檔。
