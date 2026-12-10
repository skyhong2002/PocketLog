# 最終 code review 第 1 輪的 minor 修正與裝置複驗

最終 code review 第 1 輪（claudeAgent 帳號 Opus 5.5 High，VERDICT: APPROVE）列出 4 個已確認的 minor 與 1 個推測問題，全部在 Android 修正：

1. 時間軸讀取期間有編輯被接受時，保留伺服器的新回應並套上已接受的編輯（不再退回舊副本）；overview 才退回保存副本，仍不標離線；真正讀取失敗仍為 offline。
2. 舊版（無 scope 欄位）保存副本也會收到已接受的編輯並升級欄位。
3. 「待同步」輪詢加上限與退避（斷網 30 秒、失敗重試退避、最多 60 次），重讀失敗不再靜默停止。
4. 回顧頁只在需要時才解密保存副本；合併失敗退回伺服器回應。
5. 回放開啟後的自動捲動在使用者自行捲動時立即停止。

裝置複驗（隔離模擬器，sky-server 隔離 dev API）：
- [native-edit-sync.json](native-edit-sync.json)：連線中編輯再改回，各 6 個時點卡片 Y 全為 1326、無誤導狀態文字、「待同步」消失、焦點全程在卡；兩套 API 讀回原標題與分類。
- [native-review-fixes.json](native-review-fixes.json)：大字體回放控制列 1944–2090（導覽頂 2122，按鈕完整 146px）、收合 Y1329→1329；開啟後 0.6 秒手動上捲、等 4 秒，未被拉回；回顧週頁正常載入 5 列。

這不是 TalkBack 實機語音測試。
