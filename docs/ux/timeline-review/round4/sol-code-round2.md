VERDICT: APPROVE

基準：25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35。
審查 HEAD：84d1c3cd1f9c5fdf085f08a6c3bb6887af7fabbb，加本次凍結的工作目錄修改。
範圍：依指定 `git diff 25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35 -- android/app server scripts docs/API.md docs/SECURITY.md`、`git status --short` 及 scoped 未追蹤來源核對，僅複查第一輪 S1–S5 和其後修改的行為，沒有重做完整第一輪審查。實際 tracked scoped diff 為 22 檔、1148 additions、295 deletions。未更動來源、提交、推送、評論或監看 PR，亦未啟動子代理。

S1 — resolved（原 blocker）
TimelineSearch.kt:19 的共同 matches 明確排除 local_record，localPage:36 在掃描與分頁前也排除它，故本機原始 capture 的 summary、app 名稱及標題都不能進入搜尋。rawLocalCaptureIsNeverPartOfCardSearch 分別測 raw-only needle、app、標題三種命中；本輪重新執行成功。修正沒有改動擷取或既有本機時間軸證據的顯示。

S2 — resolved（原 should）
MainActivity.kt:1112 的 searchRefresh 現在以完整 result 為基礎，呼叫 applyEdit 後只用 result.copy(cards = entries) 更新卡片。cursor、scanned、offline、savedDays 以及捕獲的 from/to 都保留，沒有重新啟動首批 50 張的搜尋；下一次編輯的 closure 也捕獲更新後的結果。TimelineSearchTest 的 53 張回歸驗證修改第 53 張仍保留全部結果、待傳欄位與原始資料不可變性。本輪重跑通過。另核對既有 parity/page53-edit.json：1648→1648、focused=true，以及 page53-edit-top.json／operations.jsonl 的 53 張完整結果提示；這些為委派方既有裝置證據，並非本輪重新操作裝置。

S3 — resolved（原 should）
fetchSearch:1080 先讀取同目的地待傳 /v1/cards。若讀取前已有修改，TimelineSearch.path 的 serverFilter=false 同時省略 q 與 category，讓修改後才新命中的保存卡也能出現在 bounded derived-card 頁。每次回應合併 pendingBefore 與讀取後仍待傳的項目，再以 PendingCardEdits.overlay 套用修改，最後由相同 matches 套原 literal/category 條件。overlay 的穩定檔名次序保留最後一次修改。已 ACK、從佇列消失的讀取前意圖仍由 pendingBefore 覆蓋當次讀取。搜尋不讀 observations，仍維持每次最多 5 個 API 請求及新增最多 50 張；原有結果原封保留。現有回歸也驗證新標題＋新分類命中以及省略 server filters 的 URL；本輪重跑通過。

S4 — resolved（原 should）
weekActivityRows:614 改用 attributedCategoryTotals，而非重疊累加的 metrics().totals。新函式以 user→screen→ai/local_excerpt→app 的優先權，再以 clipped evidence interval 起點、穩定 id 排序，掃描邊界且每個瞬間只歸屬一張卡；與 Android CardCapture／TimelineMath 及 server journal_activity_evidence／category_totals 的做法一致，包括 capture gaps 分段。已核對真正不重疊的等時長並列案例，以及 raw work 20 分＋user learning 14 分案例；本輪 Web 測試通過，後者主要分類為 learning。

S5 — resolved（原 baseline nit）
fetchSearch:1093 的 limit 現為 target - cards.size。依第一輪 1＋50 的案例，第二個請求最多接收 49 張命中，不會先越過游標再丟棄第 51 張。待傳修改分支只會在收到的上限內刪除不符條件者，不會額外增加卡片；MAX_REQUESTS 與每次新增 50 張的界線仍有效。

第一輪後新增的閱讀位置修正：未發現需新增 ID 的問題。
- Native saveCard 取可見卡片的螢幕位置，restoreReadingPosition 在重新建立卡片後恢復焦點及位置；uploadPanel 的高度補償只針對該容器、當前 generation、已完成閱讀還原且位於捲動上方時生效，並跳過第一次 layout。已核對 offline-anchor-fixed.json 的 1407→1407、focused=true 與上述第 53 張證據。
- Web 的單一 shell-owned ResizeObserver 在重建 shell 時 disconnect，重新觀察當前 header；inline heading 在成功讀圖後與 status/error/retry/range 一起移入 sticky controls。失敗／空圖時仍有可操作的收合與重試，Escape 可收合。collapse 使用原卡片 viewport anchor 還原；僅 header 高度改變時加入可見區補償。已核對 320 normal 2039.5→2039.5、320 大字 5373→5373、390 大字 3956.5→3956.5 的既有成功證據，以及 dynamic reflow 後焦點控制在可見區。未重新執行瀏覽器任務。
- 合成檢查保留明確 fixture opt-in 與 loopback/port guard；任務內失敗回傳 passed=false 和已累積 evidence。未把失敗當成成功，也未解除合成資料限制。

本輪自行執行：git diff --check 通過；node scripts/test-web-timeline.cjs 通過；Android `./gradlew :app:testDebugUnitTest --tests tw.skyhong.pocketlog.TimelineSearchTest` 通過（7 tests，0 failures，0 errors）。核對既有 round4-android-sol-fixes.log 的建置／lint 成功記錄。未重跑委派方已完成的全套 Android、Rust、audit 或 UI 任務；Rust 行為在本次複查修正中未再變動。

結論：S1–S5 全數關閉；這次複查未發現新的 blocker／should，也沒有需要另列的 nit。新增程式與回歸測試均對應已證實的狀態錯誤，符合最小必要修正範圍。

用量：未知；工具未提供本次模型 token 或費用統計。
未提供新 commit ID：本次明確限定唯讀審查且禁止提交，只寫入此指定 scratch 報告；上述 HEAD 是受審版本，並非本輪建立的新 commit。
