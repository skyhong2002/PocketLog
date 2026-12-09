本輪獨立 UX 唯讀評審｜2026-12-10

評審對象為 brief 指定 SHA `84bc65d38083b994192410389c33a79f2f24e292`。只使用 round4 允許的圖片、fixture、分組、來源矩陣及操作 JSON；未讀程式碼、其他評審、歷次分數、before、根 README 或 PR 說明。未重新操作裝置／瀏覽器，以下「操作通過」指所附紀錄支持，不是本評審親自重跑。報告寫在指定 scratch，未修改 source、commit、push、評論或 watch。

精確總平均為 **1217/150 分（滿分 10）＝8.11 後無限循環 3，即 8.113333…**；不以四捨五入數值宣稱達標。固定任務已有相當完整的成功證據，未確認到會使這三項任務無法完成的產品阻斷。主要扣分在大字體資訊密度、Android 長回放的控制距離、搜尋／週回顧狀態說明的負擔，以及無障礙與來源操作對照的證據完整度。這不是實際使用者研究，也不是所有平台／連線條件的驗收。

**評分方法與完整 60 格**

每組先把組內所有圖片及指定補充操作整體彙整為六項分數。同組圖片不另加權，也不排除不利畫面。各維以十組等權平均，再將六維等權平均。D1 任務完成、D2 資訊層級、D3 可讀性與資訊密度、D4 互動與錯誤恢復、D5 跨螢幕／同資料來源一致性、D6 無障礙。每格 0–10，以下均為原始分數。

| 組別 | D1 | D2 | D3 | D4 | D5 | D6 |
|---|---:|---:|---:|---:|---:|---:|
| S1 桌機時間軸 | 8.7 | 8.1 | 8.1 | 8.4 | 8.4 | 7.0 |
| S2 手機密集／長內容 | 8.8 | 8.2 | 8.0 | 8.4 | 8.5 | 7.1 |
| S3 稀疏日 | 8.8 | 8.6 | 8.4 | 8.2 | 8.8 | 7.2 |
| S4 卡內回放 | 9.0 | 8.2 | 7.9 | 8.8 | 8.2 | 7.5 |
| S5 週比較／日週往返 | 8.6 | 8.4 | 8.1 | 8.5 | 8.3 | 7.2 |
| S6 大字體 | 8.4 | 7.5 | 7.1 | 8.1 | 8.1 | 7.3 |
| S7 空白 | 8.5 | 8.7 | 8.8 | 8.2 | 8.7 | 7.2 |
| S8 載入 | 8.0 | 8.5 | 8.5 | 7.8 | 8.2 | 6.8 |
| S9 失敗／恢復 | 8.2 | 8.1 | 8.0 | 8.3 | 8.0 | 7.0 |
| S10 搜尋與返回 | 8.8 | 7.9 | 7.5 | 8.7 | 8.4 | 7.1 |
| 十組加總（每欄滿分 100） | 85.8 | 82.2 | 80.4 | 83.4 | 83.6 | 71.4 |
| 每維平均（每欄分母 10） | 8.58 | 8.22 | 8.04 | 8.34 | 8.36 | 7.14 |

完整算式：D1＝85.8/10＝8.58；D2＝82.2/10＝8.22；D3＝80.4/10＝8.04；D4＝83.4/10＝8.34；D5＝83.6/10＝8.36；D6＝71.4/10＝7.14。

總平均＝(8.58＋8.22＋8.04＋8.34＋8.36＋7.14)/6＝48.68/6＝1217/150。等價驗算為全部 60 格加總 486.8，除以 10×6＝60。53 張 after、11 張 operations、252 個 Web 查詢、8 個 Android 主搜尋案都不是評分分母；operations 只併入 S4 或 S10。

**逐組評語**

S1：`web-desktop-list.png` 的日期、分類、已記錄總時間、卡片時間與回放按鈕可直接辨認，清單適合尋找指定標題。`web-desktop.png` 保留時間表，短活動分欄後沒有文字互相覆蓋，並明說分欄不代表同時進行、未記錄時段已縮短，資訊誠實。但左右交錯與非線性時間間距仍要靠兩段說明才能正確讀懂；應把清單維持為主要找卡路徑。D1/D4 受 Web 桌機本機／遠端回放、切日、返回紀錄支持；D2/D3 扣在多層總覽與時間表解讀成本。D5 的分類色與時間語意一致；D6 有文字冗餘避免只靠顏色，但只有焦點恢復紀錄，沒有整頁 Tab、時間表卡片順序與螢幕閱讀器實走證據。

S2：`web-phone-long-title.png`、`android-offline-dense.png` 的指定卡標題完整，摘要以省略控制清單高度；兩張 `long-content-detail` 顯示完整長摘要可閱讀，fixture 的 d0-c12 摘要實際為 362 字元。D1 沒有因預覽省略而失去詳情。D2/D3 的不足是 Android 詳情把「手機截圖」與「來源截圖／瀏覽 12 張截圖」列成兩個相近入口，第一次使用不容易判斷該按哪個；編輯分類也位於長段文字之後。Android 密集日初始畫面的總覽與切換區占較多高度，真正活動卡較晚出現。D4 的原位返回由其他指定操作佐證；D5 線上／保存副本保持相同卡片語意。D6 字色、行距及按鈕標籤清楚，但極端長標題並未測試，不能因檔名含 long-title 就給這項覆蓋。

S3：三張稀疏日畫面把 12/8 的 41 分及三種分類交代清楚，沒有把沒有記錄的空白當成休息。桌機的「隔天凌晨」分隔與 03:55–04:00 卡，使 04:00 換日容易核對；Android 四張活動卡與 Web 四段呈現可對上，跨界活動不是額外多出一個實體 ID。D1/D5 證據良好。D2/D3 仍可減少手機前置總覽高度；D4 有日期往返保留，但未見稀疏日每種返回方式的獨立焦點記錄。D6 有文字分類及清楚日期，沒有對比量測或此組完整輔助科技流程。

S4：Android 線上／離線回放與 Web 手機圖都實際顯示 **11:25:00、7/12**；有拖曳條和上一張／下一張，能精確定位而不必只靠連續播放。Android 本機副本及伺服器媒體保留同套回放控制，符合來源一致性。Web 手機把標題、收合、索引與控制放在圖片之前；Android 的 `android-replay.png`、`android-offline-replay.png` 觀看控制時卡片標題／收合已在上方視窗外，連結「改看手機截圖／改看伺服器截圖」又在底部，增加操作距離，D2/D3/D5 因此扣分。建議在回放控制旁提供同樣可見的收合與目前來源標籤。這是摩擦，不是返回功能壞掉：`native-back-fixed.json` 與兩張 operations Back 圖顯示卡片 Y 1192→1192、保持 sandbox、collapsed=true、focusRestored=true；收合後回放按鈕有可見焦點。離線 replay JSON 為 Y 1413→1413。Web 七份操作紀錄都記錄選第七張、12 張 decode、收合後焦點及位置恢復。D6 有 `收合時段回放` 標籤與 126×126 px／density 2.625＝48×48 dp 的單一目標證據，不能外推全部控制都達到或 TalkBack 已通過。

S5：週圖和每日列能回答哪天記錄較多、主要類別為何；Web 列出四類並列，Android 顯示「工作、學習等 4 類並列最多」。後者較精簡，但要到日回顧才能確認另兩類，降低跨端資訊齊全度。部分載入有斜線、文字和「至少 1 小時 36 分」；未記錄與未到來也分開，D1/D2 成立。Web 部分載入桌機圖左側 Dec7 是下限，右側分類合計與 Notes 總數仍是 7 小時 58 分，並有「比例可能改變」說明；畫面未解釋每日下限與彙總可能取自不同完整度資料，讀者仍可能疑惑為何不能直接相加。不能僅憑截圖判定加總程式錯誤，列為語意需釐清。D4：Android server 週→12/8→週 Y 1435→1435，離線為 1578→1578；Web 也保留週位置。D3 大致清楚，但 Web 手機一屏只能看部分日期，與 Android 單張柱狀圖快速比較的效率不同。D6 斜線和文字避免只靠色彩；圖表鍵盤進入、讀值及播報未驗證。

S6：全部八張合併評分，包括 Android 圖片放大與系統大字體、Web 200% CSS 字級的週／前週／部分週／回放。換行保留字句與控制，未看到足以判為內容永久被裁切的證據。Android 圖片放大仍保留 seekbar、索引、上一張／下一張；Web 回放大字體也保留收合。D1/D4 有 Web 320/390 與 Android 大字體操作支持。主要扣 D2/D3：Web 週頁的標題、規則、留白和單日內容占幾乎整個首屏；部分載入說明再將狀態和條圖往下推。Android 大字體搜尋的兩個狀態大框同樣推遠結果，native-large-final 明記等待標題探測先失敗、捲動才找到。應精簡重複說明並降低非必要垂直間距，保留必要狀態文字。這是額外捲動成本，不是結果不存在。D5 可接受原生布局差異；D6 支持重排與可讀字體，但 Web 測的是持續 CSSOM 字級倍增，不是瀏覽器 200% 縮放；沒有真實手機／TalkBack 的新測試。

S7：空白日都明說未收到記錄不等於沒有活動，並引導切日／搜尋；日期、搜尋與底部導覽仍在，D1/D4 有可走的下一步。D2/D3 結構單純、訊息易讀。Android 的「目前：尚未開始記錄」與「這天沒有記錄」同屏，雖有「目前」仍需使用者區分即時狀態與歷史日；Web 沒資料時還保留全部分類與一般操作說明，略有冗餘。D5 語意一致、文案不必逐字相同。D6 以文字而非圖示傳達狀態，但沒有空白狀態自動播報證據。

S8：Android 明說正在載入伺服器記錄，完成後才顯示活動或空白；Web 顯示載入時間軸與骨架，沒有在等待中宣稱零記錄。D2/D3 清楚。D1/D4 的分數保守，因僅有固定四秒注入的畫面，未見同等完整的持續超時、取消／切日競態與成功落地操作資料。Android 兩塊文字重複告知載入，可合併；若等待拉長，缺少可見進度細節，但不能由靜態圖判定動畫不存在。D5 兩端等待語意一致。D6 未見 status/live region 或 TalkBack 播報測試，不能把可見文字等同無障礙通知已完成。

S9：Web 整頁 503 有重試、查看說明與保留資料的安撫；圖片錯誤保留卡片、索引和重新檢查入口。Android 圖片錯誤與恢復圖的同一 12/12、11:25:50，可與 native-final-error-recovery 對上，支持局部重試恢復。D1/D4 因此給實質分數。Web 圖片錯誤把「已到期」與「暫時無法顯示」放在同一句，使用者仍不知道等待是否有用；Android 圖片錯誤時「播放」「放大預覽」仍呈現可操作樣式，可能增加無效操作。這兩點屬可定位產品摩擦，沒有證據顯示造成死路。D2/D3 在大字體錯誤回放中長訊息把部分控制推到下方。D5 對局部失敗與整頁失敗有合理區分；D6 有文字錯誤和重試，不只靠紅色，但錯誤焦點與播報未驗證。Web 圖片／整頁重試後回復沒有與 Android 同級的獨立操作 JSON，不能只由按鈕存在認定恢復全數成功。故障都來自本機隔離 gateway 注入，不是 production 或遠端事故。

S10：表單有關鍵字、範圍、分類與明確送出；結果也交代連續期間、以現在為錨、不受所選時間軸日影響，並說明不搜尋原始畫面文字。跨界結果顯示實際 12/9、03:55–04:05、10 分，與時間軸兩日各 5 分的語意可核對。D1/D4 有真正送出查詢與返回紀錄，並非只在時間軸找到卡。Android server／離線各兩日期×hit/miss＝4 案，合計 8 案；各自前後標籤與 Y 相同。Web 七份 JSON 各 36 案＝252 案，ordered actual IDs 與 expected、起訖長度、返回日與前後位置逐案檢查都相符，7/30 天的「合成」為首批 50、完整 53。

S10 的 D2/D3 扣在過長的規則與結果前置區：Android 離線把來源限制與檢查筆數做成兩個大型色塊；Web 在表單上方保留時間軸日期、分類，表單內另有期間與分類，結果下又重複起訖。即使文字已解釋，雙層控制仍增加選錯作用範圍的風險。Web `web-search-large.png` 顯示目前時間軸 12/7、結果 12/9，雖正確，應更突出「搜尋結果」情境與返回位置。Android `修改搜尋` 與 Web 原頁表單是合理平台差異，不能當成資料來源差異。D5 的待同步修正可被搜尋且 ACK 後離線保留是優點。D6 有可見表單標籤、結果文字，但只保留 input focus 或節點焦點不等於讀屏焦點；完整鍵盤表單、結果、編輯、返回未覆蓋。

**固定任務與來源一致性核對**

fixture hash 為 `811efc91b62fea4d8239719817c647ba6fc926450bd0e01f9e35d7d3408e68ac`，53 個唯一活動。d0-c12 原標題為「核對出貨清單與下週排程」、work、11:24–11:36。12 個 frame 有不同索引／時間，但用同一合成 JPEG；只支持載入、選取、拖移、回復及標示的評價，不能證明不同真實畫面內容的辨識效果。

| 路徑 | 本次可支持的操作 | 精確保留／限制 |
|---|---|---|
| Web 本機真實 API，1280 | 找卡、12 張 decode、第 7 張、收合、切日、週往返、36 次送出搜尋 | 回放／日期位置 1274.5→1274.5；週 91→91；這是連線至本機 dev API |
| Web 本機真實 API，390 CSS 200% | 同上，36 次搜尋含 50→53 分頁 | 回放／日期 4282.5→4282.5；週 779.5→779.5 |
| Web sky-server 隔離 API，1280／320／390／320 大字／390 大字 | 各有 36 案與回放、日期、週操作紀錄 | 回放前後各為 1274.5／2180.5／1616／5727.5／4228.5；皆 focusRestored=true；不代表所有尺寸都有本機成對跑完 |
| Android 隔離 server | 指定卡回放畫面、Back 收合、日期、週與今天／舊日 hit/miss | Back 與切日 1192→1192；週 1435→1435；搜尋今天 672→672、舊日 1443→1443 |
| Android 加密保存副本＋本機媒體 | 斷網找卡、第 7/12、拖移／收合、切日、週、今天／舊日 hit/miss、大字體 | native-offline-final-before 記 Wi-Fi off、mobile off、tunnel stopped／curl refused；回放／切日 1413→1413，週 1578→1578；搜尋今天 935→935、舊日 1696→1696 |
| Android 刻意修改與待同步／ACK | 離線編輯標題／分類；第 53 卡編輯；行動網路下查到未上傳修正；ACK 後無手動 refresh 即停止 API，再離線保留 | 目標卡 1407→1407；第 53 卡 1648→1648；focused=true；ACK 後 pendingEdit=false。這組較早於最後 Back-only 修正 |
| Web 遠端編輯 | d0-c12 標題增加「已核對」、分類 learning，確認與返回搜尋卡 | 1889.5→1889.5，returnFocus 為指定 search-card；沒有對應同級的 Web 本機編輯 JSON |

`final-api-parity.json` 的 14 個 timeline／overview 讀取比較都 equal=true、fullFieldsEqual=true；這補強同資料基礎，不能替代 UI 操作對照，也不能把 overview 的 cards:0 當成沒有活動。跨日 timeline 的 4+25 卡含同一 boundary ID 的分段，不應誤加成 54 個唯一活動。

不同來源操作不是同時的 exact-now。`webFinalLocal390Large.json` 的一天範圍在 04:04 仍和跨界卡尾端重疊，得到 25 張／跨界命中；`webFinalRemote390.json` 在 04:07 已越過 04:05，得到 24 張／跨界未命中。這是可見 rolling bounds 所支持的合理差異，不能當來源資料遺漏。03:xx 畫面把時間軸今天視為 12/9、04:xx 後視為 12/10，也應按實際拍攝／提交時間解讀。

離線保存副本明示只搜尋手機已有的日資料、未下載／後續新增不在結果中；這種限制應保留。已讀畫面沒有顯示必須因資料放在本機就換掉主要找卡／搜尋／回放／回顧流程。Android 底部來源切換有意義，但目前選中來源在控制所在視窗未必一眼可知。Web「本機」只指本機 dev API，沒有瀏覽器日誌快取證據，**不得宣稱 Web 斷網可用**。

**阻斷與證據缺口**

已確認產品阻斷：本證據包內沒有確認固定三任務完全無法完成的阻斷。Back 前後與搜尋往返的成功紀錄不能忽略；大字體需要捲動也不能直接判成裁切或失敗。上述控制距離、冗長狀態、重複入口與錯誤原因混合屬確定可見的可用性問題。

條件性阻斷：若本輪驗收要求「全鍵盤／TalkBack 可完成」、「每個來源×尺寸×字級×編輯×錯誤恢復都實走」或「Web 斷網仍可用」，目前資料不足以允許這些宣稱。這是該項驗收條件未滿足，不是已重現的產品故障。若使用者必須在一屏同時比較多日，大字體目前呈現也無法滿足這項效率需求，但仍可捲動完成一般週任務。

具體證據缺口與應補項目：

1. `source-matrix.json` 的 `native-offline-final-date` row 被標 `source: server-online`、`connection: online`；`native-offline-final-replay` 雖寫 saved cache/local media，connection 仍為 online。與 `native-offline-final-before.json` 的 Wi-Fi/mobile off、tunnel stopped 不一致。應更正矩陣並把環境證據明確連到兩筆操作；現有其他 JSON 足以支持離線方向，但矩陣的 passed=true 不能修補來源標記。
2. 矩陣只有 `webFinalRemote390.json` 的 36 個搜尋 row，漏列該檔自身的 replay/date/week 三項。已直接讀原 JSON，故不判操作未測；矩陣應補齊引用。矩陣共 293 rows、260 個 submitted search rows（252 Web＋8 Android），全標 passed=true；它是摘要索引，不是 293 位使用者或 293 個獨立研究結果。
3. Android 主搜尋僅最近 7 天、今天／舊日各 hit/miss；跨界、分頁、待同步另有補充。沒有 Web 同等 36 案的三範圍／分類全面對照，不能寫成 Android 也 36 案。也缺所有返回情境的無障礙焦點，不可把 Y 相同當成每次 focus 已驗。
4. 同資料來源編輯對照不對稱：Web 遠端編輯有 JSON，Web 本機同級資料未提供；Android 編輯／53 卡／pending／ACK 主要在本機隔離 API 與保存副本，不能外推成 sky-server 完整編輯同步端到端也已重跑。編輯證據較早於最後 Back-only 修正，可作限定回歸證據，不能說所有操作都在最終版本重跑。
5. Web JSON 的 checks 有回放／焦點說明，但無逐鍵 Tab、Shift-Tab、slider 鍵盤調整、對話框陷阱／Esc、圖表及錯誤播報紀錄；Android 無新實體機 TalkBack。單一 48 dp 目標不代表所有觸控尺寸，淺色圖的目視清楚不代表量測過對比。這是 D6 維持較保守分數的主因。
6. Web 全頁／圖片 503 有可見恢復入口，缺對應重試後獨立前後操作 JSON；Android 有圖片恢復，缺同級整頁失敗、長時等待／中途切日的完整證據。不能把本機 4 秒／503 注入說成 remote outage、實際生產韌性或長時間驗收。
7. 長摘要是固定 362 字；沒有極端長標題、不同真實截圖內容、深色、不同實機、不同字型／橫向等覆蓋。UI 摘要／卡片無障礙描述在較早 ACK JSON 有截短，不能把那個節點文字當成完整摘要已丟失；要評讀屏完整內容，應另走詳情。

優先改善順序：先整理來源矩陣與同源編輯／鍵盤證據，避免把通過範圍說大；產品上先縮短大字體的重複狀態區、讓 Android 回放末端也能看見收合及目前來源，再區分 Web 截圖到期與暫時失敗。週部分載入的每日下限與彙總數據應補一句明確的完整度說明，而不是憑視覺逕判計算錯誤。

**實際閱讀清單**

下列圖片皆透過 view_image 逐張開啟閱讀，沒有以縮圖拼貼或檔名代替。53 張 after 的檔案 hash 全部與 screen-groups.json 相符。相同 hash 的今天／舊日圖片也分別開啟；它們只是相同結果的靜態畫面，獨立送出與返回依 JSON 的 selectedDay、submittedAt、before/after 判斷。operations 兩張 Back 併 S4，其餘九張併 S10。

S1（2 張）：[web-desktop-list.png](<repository>/docs/ux/timeline-review/round4/after/web-desktop-list.png)、[web-desktop.png](<repository>/docs/ux/timeline-review/round4/after/web-desktop.png)。

S2（5 張）：[android-dense.png](<repository>/docs/ux/timeline-review/round4/after/android-dense.png)、[android-long-content-detail.png](<repository>/docs/ux/timeline-review/round4/after/android-long-content-detail.png)、[android-offline-dense.png](<repository>/docs/ux/timeline-review/round4/after/android-offline-dense.png)、[web-long-content-detail.png](<repository>/docs/ux/timeline-review/round4/after/web-long-content-detail.png)、[web-phone-long-title.png](<repository>/docs/ux/timeline-review/round4/after/web-phone-long-title.png)。

S3（3 張）：[android-sparse.png](<repository>/docs/ux/timeline-review/round4/after/android-sparse.png)、[web-sparse-desktop.png](<repository>/docs/ux/timeline-review/round4/after/web-sparse-desktop.png)、[web-sparse.png](<repository>/docs/ux/timeline-review/round4/after/web-sparse.png)。

S4（4 張）：[android-offline-replay.png](<repository>/docs/ux/timeline-review/round4/after/android-offline-replay.png)、[android-replay-context.png](<repository>/docs/ux/timeline-review/round4/after/android-replay-context.png)、[android-replay.png](<repository>/docs/ux/timeline-review/round4/after/android-replay.png)、[web-replay-phone.png](<repository>/docs/ux/timeline-review/round4/after/web-replay-phone.png)。

S5（8 張）：[android-offline-week.png](<repository>/docs/ux/timeline-review/round4/after/android-offline-week.png)、[android-review-day.png](<repository>/docs/ux/timeline-review/round4/after/android-review-day.png)、[android-week-partial.png](<repository>/docs/ux/timeline-review/round4/after/android-week-partial.png)、[android-week-to-timeline.png](<repository>/docs/ux/timeline-review/round4/after/android-week-to-timeline.png)、[android-week.png](<repository>/docs/ux/timeline-review/round4/after/android-week.png)、[web-week-desktop.png](<repository>/docs/ux/timeline-review/round4/after/web-week-desktop.png)、[web-week-partial-desktop.png](<repository>/docs/ux/timeline-review/round4/after/web-week-partial-desktop.png)、[web-week-phone.png](<repository>/docs/ux/timeline-review/round4/after/web-week-phone.png)。

S6（8 張）：[android-dense-large.png](<repository>/docs/ux/timeline-review/round4/after/android-dense-large.png)、[android-replay-enlarged.png](<repository>/docs/ux/timeline-review/round4/after/android-replay-enlarged.png)、[android-replay-large.png](<repository>/docs/ux/timeline-review/round4/after/android-replay-large.png)、[android-week-large.png](<repository>/docs/ux/timeline-review/round4/after/android-week-large.png)、[web-previous-week-large.png](<repository>/docs/ux/timeline-review/round4/after/web-previous-week-large.png)、[web-replay-large.png](<repository>/docs/ux/timeline-review/round4/after/web-replay-large.png)、[web-week-large.png](<repository>/docs/ux/timeline-review/round4/after/web-week-large.png)、[web-week-partial-large.png](<repository>/docs/ux/timeline-review/round4/after/web-week-partial-large.png)。

S7（2 張）：[android-empty.png](<repository>/docs/ux/timeline-review/round4/after/android-empty.png)、[web-empty.png](<repository>/docs/ux/timeline-review/round4/after/web-empty.png)。

S8（2 張）：[android-loading.png](<repository>/docs/ux/timeline-review/round4/after/android-loading.png)、[web-loading-large.png](<repository>/docs/ux/timeline-review/round4/after/web-loading-large.png)。

S9（4 張）：[android-image-recovered.png](<repository>/docs/ux/timeline-review/round4/after/android-image-recovered.png)、[android-replay-error.png](<repository>/docs/ux/timeline-review/round4/after/android-replay-error.png)、[web-error-large.png](<repository>/docs/ux/timeline-review/round4/after/web-error-large.png)、[web-replay-error-large.png](<repository>/docs/ux/timeline-review/round4/after/web-replay-error-large.png)。

S10（15 張）：[android-boundary-search.png](<repository>/docs/ux/timeline-review/round4/after/android-boundary-search.png)、[android-offline-search-old-hit.png](<repository>/docs/ux/timeline-review/round4/after/android-offline-search-old-hit.png)、[android-offline-search-old-miss.png](<repository>/docs/ux/timeline-review/round4/after/android-offline-search-old-miss.png)、[android-offline-search-today-hit.png](<repository>/docs/ux/timeline-review/round4/after/android-offline-search-today-hit.png)、[android-offline-search-today-miss.png](<repository>/docs/ux/timeline-review/round4/after/android-offline-search-today-miss.png)、[android-search-form.png](<repository>/docs/ux/timeline-review/round4/after/android-search-form.png)、[android-search-large.png](<repository>/docs/ux/timeline-review/round4/after/android-search-large.png)、[android-search-old-hit.png](<repository>/docs/ux/timeline-review/round4/after/android-search-old-hit.png)、[android-search-old-miss.png](<repository>/docs/ux/timeline-review/round4/after/android-search-old-miss.png)、[android-search-today-hit.png](<repository>/docs/ux/timeline-review/round4/after/android-search-today-hit.png)、[android-search-today-miss.png](<repository>/docs/ux/timeline-review/round4/after/android-search-today-miss.png)、[web-search-empty.png](<repository>/docs/ux/timeline-review/round4/after/web-search-empty.png)、[web-search-form.png](<repository>/docs/ux/timeline-review/round4/after/web-search-form.png)、[web-search-large.png](<repository>/docs/ux/timeline-review/round4/after/web-search-large.png)、[web-search.png](<repository>/docs/ux/timeline-review/round4/after/web-search.png)。

operations（11 張）：[android-back-fixed-after.png](<repository>/docs/ux/timeline-review/round4/operations/android-back-fixed-after.png)、[android-back-fixed-before.png](<repository>/docs/ux/timeline-review/round4/operations/android-back-fixed-before.png)、[android-offline-ack-retained.png](<repository>/docs/ux/timeline-review/round4/operations/android-offline-ack-retained.png)、[android-offline-anchor-fixed.png](<repository>/docs/ux/timeline-review/round4/operations/android-offline-anchor-fixed.png)、[android-offline-page53-edited.png](<repository>/docs/ux/timeline-review/round4/operations/android-offline-page53-edited.png)、[android-offline-page53-retained.png](<repository>/docs/ux/timeline-review/round4/operations/android-offline-page53-retained.png)、[android-online-pending-search.png](<repository>/docs/ux/timeline-review/round4/operations/android-online-pending-search.png)、[android-server-search-old-hit.png](<repository>/docs/ux/timeline-review/round4/operations/android-server-search-old-hit.png)、[android-server-search-old-miss.png](<repository>/docs/ux/timeline-review/round4/operations/android-server-search-old-miss.png)、[android-server-search-today-hit.png](<repository>/docs/ux/timeline-review/round4/operations/android-server-search-today-hit.png)、[android-server-search-today-miss.png](<repository>/docs/ux/timeline-review/round4/operations/android-server-search-today-miss.png)。

已完整閱讀 [operations/README.md](<repository>/docs/ux/timeline-review/round4/operations/README.md)。下列根目錄 JSON 均已讀取；大型 Web 搜尋及來源矩陣以結構化解析遍歷全部 rows，再檢查欄位與異常，不將被截斷的終端輸出當作已讀完。

- [ack-without-refresh.json](<repository>/docs/ux/timeline-review/round4/ack-without-refresh.json)
- [boundary-search-fixed.json](<repository>/docs/ux/timeline-review/round4/boundary-search-fixed.json)
- [final-api-parity.json](<repository>/docs/ux/timeline-review/round4/final-api-parity.json)
- [fixture.json](<repository>/docs/ux/timeline-review/round4/fixture.json)
- [native-accessibility-target.json](<repository>/docs/ux/timeline-review/round4/native-accessibility-target.json)
- [native-back-fixed.json](<repository>/docs/ux/timeline-review/round4/native-back-fixed.json)
- [native-final-date.json](<repository>/docs/ux/timeline-review/round4/native-final-date.json)
- [native-final-error-recovery.json](<repository>/docs/ux/timeline-review/round4/native-final-error-recovery.json)
- [native-final-search.json](<repository>/docs/ux/timeline-review/round4/native-final-search.json)
- [native-final-week.json](<repository>/docs/ux/timeline-review/round4/native-final-week.json)
- [native-large-final.json](<repository>/docs/ux/timeline-review/round4/native-large-final.json)
- [native-offline-final-before.json](<repository>/docs/ux/timeline-review/round4/native-offline-final-before.json)
- [native-offline-final-date.json](<repository>/docs/ux/timeline-review/round4/native-offline-final-date.json)
- [native-offline-final-replay.json](<repository>/docs/ux/timeline-review/round4/native-offline-final-replay.json)
- [native-offline-final-search.json](<repository>/docs/ux/timeline-review/round4/native-offline-final-search.json)
- [native-offline-final-week.json](<repository>/docs/ux/timeline-review/round4/native-offline-final-week.json)
- [native-root-back.json](<repository>/docs/ux/timeline-review/round4/native-root-back.json)
- [offline-after-ack.json](<repository>/docs/ux/timeline-review/round4/offline-after-ack.json)
- [offline-anchor-fixed.json](<repository>/docs/ux/timeline-review/round4/offline-anchor-fixed.json)
- [offline-conditions.json](<repository>/docs/ux/timeline-review/round4/offline-conditions.json)
- [offline-core-operations.json](<repository>/docs/ux/timeline-review/round4/offline-core-operations.json)
- [online-pending-search.json](<repository>/docs/ux/timeline-review/round4/online-pending-search.json)
- [page53-edit.json](<repository>/docs/ux/timeline-review/round4/page53-edit.json)
- [remote-date-recheck.json](<repository>/docs/ux/timeline-review/round4/remote-date-recheck.json)
- [screen-groups.json](<repository>/docs/ux/timeline-review/round4/screen-groups.json)
- [source-matrix.json](<repository>/docs/ux/timeline-review/round4/source-matrix.json)
- [web-remote-edit.json](<repository>/docs/ux/timeline-review/round4/web-remote-edit.json)
- [webFinalLocal390Large.json](<repository>/docs/ux/timeline-review/round4/webFinalLocal390Large.json)
- [webFinalLocalDesktop.json](<repository>/docs/ux/timeline-review/round4/webFinalLocalDesktop.json)
- [webFinalRemote320.json](<repository>/docs/ux/timeline-review/round4/webFinalRemote320.json)
- [webFinalRemote320Large.json](<repository>/docs/ux/timeline-review/round4/webFinalRemote320Large.json)
- [webFinalRemote390.json](<repository>/docs/ux/timeline-review/round4/webFinalRemote390.json)
- [webFinalRemote390Large.json](<repository>/docs/ux/timeline-review/round4/webFinalRemote390Large.json)
- [webFinalRemoteDesktop.json](<repository>/docs/ux/timeline-review/round4/webFinalRemoteDesktop.json)

合計 53 張 after＋11 張 operations＝64 張圖片，34 份允許 JSON，另讀 operations README 與唯一 brief。未建立 commit，因本輪明確要求唯讀評審且不建立 commit；上述 SHA 是評審對象，並非新增提交。
