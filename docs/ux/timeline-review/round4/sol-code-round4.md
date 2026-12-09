VERDICT: APPROVE

S8 — resolved。

基準：25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35。
受審 HEAD：84d1c3cd1f9c5fdf085f08a6c3bb6887af7fabbb，加本輪凍結 working sources。
本輪 MainActivity.kt SHA-256：65a9e93acbc723eb1d3fde37a24e3514b275a31b84163d89500cb3b0a433f889。

範圍與來源核對：已閱讀 sol-code-round3.md、sol-ledger.md、approved-source.json，執行指定 git diff 25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35 -- android/app server scripts docs/API.md docs/SECURITY.md，並核對核准清單中的 scoped 未追蹤來源。approved-source.json 的全部 30 個來源只有 MainActivity.kt 雜湊不同；在記憶體中逆向移除本輪 inlineReplay／updateBackHandler／handleBack／開關註冊修改後，MainActivity.kt SHA-256 精確回到已核准的 f48e350a71f6763f864ef15a2b7cf0a16ad01546ba532366f8bfe9b51e2e0a88。據此確認本輪增量只有指定 S8（淨增 16 行），未重新進行 S1–S7 全案審查，既有關閉狀態維持。沒有將 round3 的 APPROVE 當作本輪行為的核准。

S8 的返回與清理路徑：
- MainActivity.kt:393–406：setBack 仍設定同一個頁面 back action，由 updateBackHandler 以 back != null || inlineReplay != null 決定註冊原本的 backCallback。backRegistered 防止重複註冊；busy 分支保留原行為，非 busy 時先 dismiss inline，再執行 underlying back。
- MainActivity.kt:1633–1649：開啟前先同步 dismiss 舊 replayDialog，再將 active、replayDialog、inlineReplay 指向新 browser 並更新註冊。明確收合與 system Back 都走 ScreenshotBrowser.dismiss 的同一個 onClose，還原按鈕文字、閱讀位置及焦點。inlineReplay === browser 的 identity guard 確保舊 browser 不會清掉新 browser 的註冊狀態。
- 多次展開／同卡切換手機與伺服器／改開另一張卡：舊 onClose 先完成，新 browser 才寫入欄位。舊的 scroll.post 受 generation、host attachment 與 active == null 保護；同 host 新 browser 已 active 時不會執行舊焦點還原。沒有發現新增呼叫失配。
- 頁面切換：screen 的 page.removeAllViews 會觸發 ScreenshotBrowser.kt:181–185 的既有 detach listener，主執行緒稍後 dismiss 已 detach 的 browser。onClose 清掉 inlineReplay 後依新頁的 back 重新判定註冊；舊位置還原受 generation／host.isAttachedToWindow 保護，不會捲動新頁。媒體的 usable 也要求 inline root 仍 attached，因此 detach 到清理之間不會更新離頁播放器。
- 生命週期：onStop 與 onDestroy 原本都 dismiss replayDialog；inline open 同時設定該欄位，因此同樣會經過 onClose 清除 inlineReplay／註冊。onDestroy 亦保留既有 callback unregister。未新增可跨 Activity 留存的 inline 狀態。
- Modal：openScreenshotBrowser 先 dismiss 舊 replayDialog，因此從 inline 改開 modal 時先清除 inline 狀態。ScreenshotBrowser 的 modal window 仍於 onAttachedToWindow 註冊自己的 navigateBack，onDetachedFromWindow 解除，leavePage 的「單張→總覽→關閉」流程未改。一般 sheet 仍是自己的 Dialog；本輪沒有將 modal 的返回接到 Activity inline 分支。
- Root 無 inline：back 與 inlineReplay 都為 null 時解除 Activity callback，讓 system Back 使用系統預設退出。收合 inline 後同樣立即解除；有 underlying back 的頁面則保留 callback，下次返回才導覽。沒有發現根頁返回被永久攔截的路徑。

驗證與界線：
- 本輪自行執行 git diff --check，通過；自行核對來源雜湊及以上完整呼叫／生命週期路徑。
- 已讀委派方 round4-android-back.log：testDebugUnitTest、assembleDebug、lintDebug、assembleSandbox、lintSandbox，BUILD SUCCESSFUL。現存 testDebugUnitTest 的 26 個 XML suites 加總 134 tests、0 failures、0 errors、0 skipped。這是委派方先前執行的結果，本輪沒有重跑 Android build/tests。
- 已核對 parity/native-back-fixed.json：before/after 都在 tw.skyhong.pocketlog.sandbox、collapsed=true、focusRestored=true、targetY 1192→1192、passed=true。亦直接讀 native-back-fixed-expanded-before.json 與 native-back-fixed-after.json 原始 snapshot：前者有「收合／收合時段回放」，後者對應按鈕為「回放 11:24 至 11:36 的截圖」且 focused=true。舊 native-back-reproduction.json 保留 passed=false 的失敗證據。本輪未自行操作裝置，重複展開／頁面切換／modal／生命週期為程式碼路徑審查，未聲稱都有新的裝置實測。
- 本輪沒有 Rust／Web 行為增量，未重跑其既有檢查；沒有涉及 capture、inference 或部署。

本輪沒有新 blocker／should／nit，無須新增 S9。最小修正建議：無。
用量：未知；工具未提供本輪模型 token／費用統計。
未建立新 commit：本輪明確限定唯讀複查並禁止提交；僅寫入指定 scratch 報告，沒有編輯來源、commit、push、PR 評論／watch 或啟動子代理。上述 HEAD 為受審提交，並非本輪建立的 commit。
