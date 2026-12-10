# 第八版：連線中編輯的條件性阻斷修正（前後證據）

第七版獨立評審指出一個條件性阻斷：Android 在**連線正常**時編輯卡片，存檔後、伺服器確認前，標題列顯示「伺服器沒有回應 · 手機已保存」，同步完成時「{n} 項修改待同步」橫幅消失，使卡片位置漂移（第七版 `native-online-date.json` 記錄的第一次嘗試：Y1257→1058）。

## 修正前（第七版，ffccebe）
- [after/android-edit-return-round7-before.png](after/android-edit-return-round7-before.png)：第七版證據原圖，連線中卻顯示「伺服器沒有回應 · 手機已保存」與「待同步」。
- 第七版 `round7/native-online-date.json`：同步期間日期往返 1257→1058。

## 原因與修正
- 存檔後立即上傳，同時重讀當天；若伺服器在讀取途中確認修改，讀取改回傳手機保存副本，副本帶 `offline: true`，畫面因此被當成「伺服器失敗」。現在已確認的回傳會去掉 offline／cached 標記（`JournalSnapshotCache.kt`）。
- 「待同步」不再是狀態橫幅（避免橫幅消失造成位移）；卡片上的「待同步」標籤保留，伺服器確認後才重讀並移除。
- 背景重繪改以畫面上第一張可見卡片為錨點保留位置，並把鍵盤／TalkBack 焦點還給同一張卡（或卡內同一控制）。

## 修正後（隔離模擬器 Android 16，sky-server 隔離 dev API，連線正常）
| 證據 | 結果 |
| --- | --- |
| [native-edit-sync.json](native-edit-sync.json) | 標題改了再改回，各取 7 個時點（0–13 秒）：卡片 Y 全部 1280；沒有「伺服器沒有回應／手機已保存／無法載入／離線」文字；「待同步」標籤約 2.6 秒後消失；焦點全程在該卡 |
| [native-date-during-sync.json](native-date-during-sync.json) | 原失敗情境：編輯後在待同步期間立即日期往返，Y1280→1280，同步完成後仍 1280，無誤導文字 |
| [native-edit-sync-build1.json](native-edit-sync-build1.json) | 同一修正的前一個建置：位置與狀態文字已正確，但同步後重繪讓卡片失去焦點（focused true→false）；因此加入焦點還原後重測，即上列結果 |
| after/android-edit-sync-{a,b}-{pending,synced}.png | 存檔當下（有「待同步」）與同步後畫面 |

編輯的合成標題已經用同一介面改回；兩套 API 讀回原標題與分類。這不是 TalkBack 實機語音測試。完整第八版固定畫面與獨立評審另行進行。
