# 第九版：第八版三項條件性阻斷的範圍內修正

UX 雙評門檻已依使用者決定取消；本版只修第八版評審列出的三項條件性阻斷，不含其他意見。固定資料同第八版（hash `e62b69a1…`，2026-12-10 錨定）。

| 問題 | 修正 | 前後證據 |
| --- | --- | --- |
| Web 320／390 寬 200% 字級：頂列「重新整理」圖示被畫面右緣裁切；舊量測只比對整頁寬度，回報 overflow:false | 頂列圖示鈕依圖示大小調整寬度（點擊區仍 ≥44×44），放不下時換行；量測改為逐一檢查可見互動元件是否碰到畫面邊緣或被上層裁切 | [web-blockers.md](web-blockers.md)、[web-blockers.json](web-blockers.json)；26 種狀態中被切控制項 10→0；before/after 的 web-loading-320-large、web-error-320-large、web-error-recovered-large |
| Web 200% 字級：「在新分頁開啟原圖」被底部導覽蓋住 | 回放面板比畫面高時，捲動到「控制列＋連結」整組露出 | 390×844 200% 連結底 788→736（導覽頂 744）；320×700 200% 643→592（導覽頂 600）；before/after web-replay-large，after web-replay-320-large |
| Android accessibility-large：回放控制列下緣被底部導覽切到 | 開啟回放後 5 秒內每次面板版面變動都重算控制列位置（面板在截圖載入時會長高），以導覽列實際上緣為可見下界，只往下補捲 | [android-replay-controls.json](android-replay-controls.json)：控制列 1944–2090，導覽頂 2122，按鈕完整 146px；一般字級 1707–1833 不變；收合後位置不變（1321→1321、2016→2016）；before/after android-replay-large |

檢查：Web `node --check` 與 `scripts/test-web-timeline.cjs` 通過，受影響狀態 axe 16 次 0 違規；Android unit tests、build、lint 見提交前的完整 gradle 執行。這不是 TalkBack 實機語音測試。
