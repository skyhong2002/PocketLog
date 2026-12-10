# 時間軸／回顧：同資料、同操作的驗收證據

歷史資料更正：下文 API 讀取數誤寫為 16，原始 JSON 實際為 14 筆 timeline／overview 讀取。來源矩陣另有七列連線／來源欄位誤標，已依原始搜尋 source 及離線畫面列出[更正表](../round5/round4-metadata-errata.json)；原始 JSON、圖及評分保留，不當作新版重跑結果。

基準 main：`25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35`。原始碼經四輪 GPT-6.1 Sol High priority 審查；前三輪核對完整變更及修正，第四輪針對實際重現的 Android 卡內回放 Back 問題複查，結論 APPROVE。報告及 stable finding ledger 均在此目錄，沒有以 UX 分數替代 correctness 審查。

## 固定資料與來源

`fixture.json` 列出 53 張合成活動卡、穩定 ID、來源及時間，hash 為 `811efc91b62fea4d8239719817c647ba6fc926450bd0e01f9e35d7d3408e68ac`。核心卡 `d0-c12` 是 2026-12-09 11:24–11:36 的「核對出貨清單與下週排程」，含 362 字摘要、12 張有獨立時間／索引的合成截圖。12 張使用同一張公開合成 JPEG，不代表 12 張不同實景。

延續原 52 卡固定流程，這輪另加 `boundary-0400`（03:55–04:05），以驗證日記日界與搜尋結果日期；將舊 mock 的 social 分類對應到正式 API 支援的 communication。原圖、舊分數及分母保留，沒有拿舊分數評新資料。

資料分別存於本機 Rust API 隔離資料庫、sky-server 的獨立 dev container，及 Android `tw.skyhong.pocketlog.sandbox` 的已保存加密副本／本機媒體。`final-api-parity.json` 的 16 筆 timeline／overview／workspace 讀取相同。沒有變動 production、正式 Android 安裝或私人資料；沒有執行 AI 推論、提高擷取頻率。

Web 對本機與遠端兩套真實 API 都經完整 UI 操作；Android 伺服器與本機副本也經相同 UI。離線測試關閉 Wi-Fi、行動網路，並停止自有 API tunnel；curl 確實 Connection refused。不是只檢查快取檔。缺少的日期／圖像、離線及待同步狀態明示，沒有編造活動或 AI 欄位。

## 操作契約與對照

`source-matrix.json` 是逐操作對照矩陣，保留 fixture hash、穩定 ID、日期、來源、client／連線、預期與實際結果、位置／焦點及原始 JSON 引用。多列來自同一次 UI 測試，不是互相獨立的受試者或使用者研究。

| 操作 | 真實結果與證據 |
| --- | --- |
| Web 找卡→回放→逐張解碼／拖曳第 7 張→收合 | 12/12 解碼；本機與遠端 1280px 都回到 scrollY 1274.5；focus 回到原卡回放按鈕。390px 目前版本 1616→1616；320px、200% 文字亦有獨立數值。 |
| Android 伺服器日期往返 | 卡 Y1192→1192，`native-final-date.json`。 |
| Android 伺服器卡內回放 system Back | 原本單次 Back 退出 app；修正後收合、卡 Y1192→1192、focus=true。無回放的 root Back 仍正常退出，另有 `native-root-back.json`。 |
| Android 真正離線回放／日期 | 已保存 12 張，拖曳第7張11:25:00；回放與日期皆 Y1413→1413。 |
| 兩端真正送出搜尋 | Web 每組 36 次：兩個所選日期、1／7／30 日、命中／未命中／53卡分頁／分類／跨04:00。Android 當天12/10及舊日期12/7，以同關鍵字送出命中及未命中，server/offline 各4案；全部保留返回日期與可見卡位置。 |
| 週→指定日→返回 | Android server Y1435→1435，offline Y1578→1578；Web 各尺寸有 scrollY 比較。兩端都顯示12/7記錄2時24分、12/8記錄41分、12/9記錄4時53分；未記錄不當零活動。 |
| 編輯、分頁及同步 | offline 編輯後 Y1407→1407/focus=true；第53張編輯 Y1648→1648/focus=true且保留53筆及游標；行動網路下 Wi-Fi-only 待同步修改仍可用新標題搜尋；自動 ACK 後不先刷新、再次離線冷啟動仍保留修正。Web隔離server編輯及返回1889.5→1889.5。詳見個別 JSON 與 operations 圖。 |

搜尋兩端同名範圍均為「最近24小時／7天／30天」，`from=now−N×86400000`，不受所選時間軸日期影響；表單與結果都明示實際起訖。API 每請求至多30日、50筆及既有掃描／游標界限保留。搜尋結果用實際曆日；時間軸一天從04:00開始。跨界樣本兩邊的搜尋都列12/9，時間軸03:55段屬12/8。離線只查已保存活動卡，不納入原始畫面文字／截圖內容。

編輯回歸在初始 fixture 的隔離分支上刻意修改 title/category；JSON 明列修改值。之後用保留的原始快照另建新 dev fixture 進行固定畫面，沒有抹掉舊測試資料，也沒有宣稱產品新增備份還原。編輯證據先於最後 Back-only 修正，搜尋／快取／同步來源與最後核准內容相同；舊 UX 分數不適用新版本。

## 固定畫面與方法

`after/` 是目前版本的桌機、390／320px Web、Android、長摘要、系統大字體、空／載入／失敗／部分載入。`operations/` 是導航、編輯及 pending/ACK 回歸；`iteration-before/` 保留本輪 Back 與跨日界失敗前圖。前幾輪完整圖與原始評分另存於既有 round1–3 及 reviews 目錄，不因本輪改善移除。

Web 200% 是 CSSOM 將所有 authored font-size 倍增（body15→30px），動態建立節點亦套用，不是瀏覽器 zoom。Android 使用系統 accessibility-large；正常字級觸控目標有126px÷2.625=48dp實測。Web 使用實際 range ArrowRight（7→8）、Escape 收合並回原按鈕焦點。未宣稱完整 WCAG、全套色彩對比、實機 TalkBack、全天耗電或 Doze 通過。

故障狀態由 loopback 測試 gateway 在真實本機 API 外注入4秒延遲、503、Dec7只回8卡及圖片503；DB仍完整。部分日兩端都顯示至少1時36分、斜線與說明，平均排除部分日。圖片重試恢復12張，API恢復後時間軸資料可讀。測試 gateway 的故障注入不是產品服務變更；來源標為 local mirror，不冒稱遠端 outage。

## 必要檢查

- Android 134 unit tests，0 failure/error；assembleDebug、lintDebug、assembleSandbox、lintSandbox 通過；合成資料 provisioner 的 sandbox AndroidTest APK 編譯通過。
- Rust fmt、clippy（warnings denied）、locked tests、cargo audit 通過；audit 保留既有6項允許警告（chrono/chrono-tz維護狀態及4項已撤版本），沒有新增豁免。
- Web timeline 測試、JS syntax、diff whitespace 檢查通過。
- 自有隔離 dev server/container 僅用於資料路徑對照，沒有 deployment source 變更或正式部署。
