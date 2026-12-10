# 時間軸與回顧：第五版操作證據

固定畫面證據已補齊，等待本版本的獨立 UX 評分；最終 correctness 審查保留到行為變更收斂後。基準 `origin/main` 為 `25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35`；[原始碼指紋](source-fingerprint.json) 綁定本輪實測內容。前輪圖、原始分數與分母均保留於既有目錄。

## 固定資料及來源

[fixture.json](fixture.json) 沿用 53 張合成活動卡，hash `811efc91b62fea4d8239719817c647ba6fc926450bd0e01f9e35d7d3408e68ac`。目標 `d0-c12` 是 2026-12-09 11:24–11:36 的「核對出貨清單與下週排程」，含 362 字摘要與 12 張有獨立索引／時間的合成截圖。固定圖片像素相同，不能用它們證明不同實景內容。`boundary-0400` 延續既有跨日界樣本，沒有為評分更換資料。

Web 分別對本機 Rust API 與 sky-server 隔離 dev API 執行完整介面操作；本機來源是實際 API，不是瀏覽器離線快取。Android 使用隔離套件的已保存加密活動卡及本機媒體，以及已同步的隔離伺服器資料。正式安裝、私人資料與 production 沒有變動，也沒有新增 AI 推論或提高擷取頻率。

[api-parity.json](api-parity.json) 比對同樣七天的 14 筆 timeline／overview 回應，全部欄位相同。[source-matrix.json](source-matrix.json) 每列保留 fixture、來源、連線、操作、預期／實際、位置／焦點及原始 JSON 位置。多列來自同一次測試，並非獨立受試者。

### 日期重新錨定

產品截圖回放只保留 24 小時（未改規格）。目標卡原在 2026-12-09 11:24–11:36，12/10 11:37 後 Android 依規格不再顯示「回放」。因此第五版起改用同內容、日期整體 +1 天的 fixture（hash `e62b69a1…`），`--day auto` 規則見 [fixture-diff.json](fixture-diff.json)。本機 API、sky-server 隔離容器與 Android 隔離套件均重新灌入，[17 筆讀取相同](api-parity-anchor-20261210.json)。六張 Android 圖（回放上下文、放大、截圖錯誤、重試恢復、部分週、載入）用新日期；其餘證據仍是 12/9 錨定。兩者是「同內容、不同日期」，星期與「今天」標示不可跨錨定直接比較。

載入（延遲 4 秒）、部分週（12/8 只回 8 張卡）與截圖錯誤（`/v1/replay/*` 回 503）由 loopback fault gateway 注入，放在 App 原本的 18794 端點前；App 連線設定未改。拍完即恢復直接連線並確認 App 重新上線。

## 已觀察的操作

| 路徑 | 實際結果 |
| --- | --- |
| Web 本機／隔離伺服器 | 各自測 1280px、390px、390px 大字體、320px 大字體。每組 36 次真正送出搜尋，包含今天與舊日期、24 小時／7／30 天、同關鍵字有／無結果、分類、53 卡游標分頁及跨 04:00。每組亦操作回放 12 張解碼、定位第 7 張、收合、日期往返及週→日期→回顧。 |
| Web 閱讀位置 | 兩套來源同尺寸回放前後均一致：1280px 為 1274.5，390px 為 1636，390px 大字體為 4171.5，320px 大字體為 5632。收合後焦點回原回放按鈕。 |
| Android 伺服器／真正離線 | 各 14 次實際開表單、輸入、選範圍／分類、送出、讀結果及返回。今天測 24 小時／7／30 天各四條件，舊日期另測 7 天命中及未命中；[對照](search-source-comparison.json) 保留實際範圍，沒有宣稱請求同時發生。 |
| Android 回放／日期／週 | 伺服器回放選 7／12 並收合 Y1095→1095、焦點恢復。離線回放及日期 Y1338→1338；大字體離線回放 Y1269→1269。週往返伺服器 Y1435→1435、離線 Y1578→1578。伺服器日期往返 12/9→12/8→12/9 目標卡 Y946→946（[紀錄](native-online-date.json)）。 |
| 編輯 | Android 離線修改標題、分類皆 Y1381→1381、focus=true，畫面明示待同步，新標題可真正送出搜尋；恢復連線後隔離 API 收到修改。Android 連線後兩種修改皆 Y985→985、focus=true。Web 兩來源亦以實際表單修改並保存相同新標題，原捲動位置保留。 |
| Web 失敗恢復 | [503 重試](webErrorRecovery.json) 後回到 12/8 的四卡時間軸；[圖片失敗重試](webImageRecovery.json) 後仍是第 8／12 張、放大狀態保留，420px 圖片解碼成功。兩者由 loopback gateway 注入，並非 production 故障。 |

搜尋兩端同名範圍均為以現在為準的 N×24 小時，畫面顯示實際起訖，不隨所選時間軸日期改變。搜尋按實際曆日分組；日記日界仍是 04:00。每請求至多 30 天、既有掃描與游標界限保留，不搜尋原始畫面內容。相同資料與條件的命中、排序及週統計相符；未記錄沒有當成零活動。

編輯證據明列測試變更：M1 標題加「來源一致核對」、M2 改為學習、M3 兩套 Web API 保存「來源一致核對（二）」、M4 Android 連線編輯「連線編輯核對」。原始 JSON 及 pending/ACK 證據保留；最後經相同介面將合成標題／分類改回原值，[兩 API 欄位再次一致](fixture-restored-api.json)，沒有替換資料庫或刪除測試紀錄。

重新連線後，明確按「重新整理」移除離線／待同步區塊，使可見卡 Y1381→985；[實際差異](ack-ui-refreshed.json) 保留，不能與上述儲存返回不移位混為一談。

## 無障礙及畫面方法

[keyboard.json](keyboard.json) 記錄 76 次真實 Tab／Shift+Tab／Enter／方向鍵／Escape 後的焦點與狀態，包括送出搜尋、回放 range 定位、放大與返回原卡。沒有用合成 KeyboardEvent 取代實際按鍵。

Web 大字體以 CSSOM 倍增所有 authored font-size，包含動態節點，body 15→30px；它不是瀏覽器 zoom。Android 使用系統 accessibility-large。[文字對比檢查](contrast-desktop.json)、[手機畫面](contrast-phone.json)與[週回顧](contrast-week.json) 合計 167 個可見文字節點未低於各自門檻；只計算 solid sRGB/rgb 與透明背景合成，不代表完整 WCAG。裝置沒有安裝 TalkBack，本輪沒有新增實機 TalkBack 結論，也不宣稱全天耗電／Doze 通過。

固定十組畫面由 [screen-groups.json](screen-groups.json) 逐檔雜湊。[pending-evidence.json](pending-evidence.json) 記錄補證：空日、四張離線搜尋（[紀錄](native-offline-search-r5b.json)）、伺服器日期往返，以及新錨定下的回放 Y1061→1061（[紀錄](native-online-replay-r5c.json)）與截圖 503 重試恢復（[紀錄](native-image-recovery-r5c.json)）。固定畫面已無缺圖；先前拍到但狀態不符的兩張圖已刪除，沒有誤標。裝置腳本誤把「收合時段回放」當作可見文字；它其實是 contentDescription，可見文字是「收合」。兩次捲動失敗後依工具規範停止裝置輸入，修正 helper 僅驗語法，未越過停機要求。缺圖未拿舊圖補成新版本，亦未請評審為不完整版本打分。

## 檢查狀態

Android 134 unit tests、assembleDebug、lintDebug、assembleSandbox、lintSandbox 通過；Web timeline／search 測試、JS syntax 與 diff whitespace 檢查通過。Rust 來源未變，沿用同來源的上一輪 fmt、clippy（warnings denied）、locked tests、cargo audit 結果；既有六項 audit 允許警告沒有新增豁免。最終 head 的 correctness／CI／UX 門檻尚未完成，不以目前遠端綠燈代替本輪驗收。
