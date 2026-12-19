package tw.skyhong.pocketlog

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Localized, content-free copy. A snapshot describes this phone and may include several journal days. */
internal class SyncHealthViewText(private val state: SyncSnapshot, private val zone: ZoneId) {
    companion object {
        fun size(bytes: Long): String = when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
            else -> String.format(Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024))
        }
    }

    private fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone)
    private val timestamp = DateTimeFormatter.ofPattern("yyyy/M/d HH:mm:ss")
    private val clock = DateTimeFormatter.ofPattern("HH:mm")
    fun stamp(ms: Long): String = timestamp.format(at(ms))

    val total: String get() = if (state.pending == 0) "目前沒有待傳資料"
        else "待傳 ${state.pending} 筆 · ${size(state.bytes)}"
    val lastAck: String get() = when {
        state.lastAck <= 0 -> "尚無成功上傳的紀錄"
        state.lastAck > state.now -> "上次成功時間晚於現在，請檢查手機時間"
        else -> "上次成功上傳　${stamp(state.lastAck)}"
    }
    val oldest: String? get() {
        if (state.pending == 0 || state.oldest <= 0) return null
        if (state.oldest > state.now) return "待傳時間晚於現在，請檢查手機時間"
        val minutes = (state.now - state.oldest) / 60_000
        val age = when {
            minutes == 0L -> "不到 1 分鐘"
            minutes < 60 -> "$minutes 分鐘"
            else -> "${minutes / 60} 小時 ${minutes % 60} 分鐘"
        }
        return "最久等候　$age"
    }

    val canRetryRejected: Boolean get() = state.rejected > 0 && state.reasons.none {
        it == SyncReason.AUTH || it == SyncReason.UNPAIRED || it == SyncReason.RUNNING ||
            it == SyncReason.PAUSED || it == SyncReason.SERVER
    }

    fun reason(reason: SyncReason): String = when (reason) {
        SyncReason.UNPAIRED -> "尚未連接伺服器。驗證連線後，保留期限內的資料才會自動補傳。"
        SyncReason.AUTH -> "伺服器拒絕金鑰，已停止記錄並清除待傳擷取。手機會定期重驗。若同一把金鑰恢復有效，期限內的編輯會自動補傳，記錄仍需重新同意。更換連線會清除待傳資料。"
        SyncReason.SERVER -> "伺服器拒絕讀取記錄設定，無法上傳。請檢查連線與金鑰權限。"
        SyncReason.PAUSED -> "所有裝置已暫停記錄。尚未上傳的擷取已清除，恢復後也不會補回。手動編輯仍可同步。"
        SyncReason.OFFLINE -> "目前離線。請恢復網路連線，如使用 VPN 也請確認已連線。"
        SyncReason.METERED -> "目前網路按流量計費。自動上傳要等到連上不計流量的網路。"
        SyncReason.BACKOFF -> "連線或伺服器暫時異常。最早可在 ${stamp(state.nextAttempt)} 重試，實際時間由 Android 排程。"
        SyncReason.CHARGING -> "畫面擷取等待充電。待傳擷取超過 256 MiB 時，也可在不計流量的網路自動上傳。其他資料不用等充電。"
        SyncReason.DOZE -> "手機正在休眠，Android 可能等到維護時段或喚醒後才允許背景工作。"
        SyncReason.POWER_SAVE -> "省電模式已開啟，Android 可能延後背景工作。"
        SyncReason.LOW_BATTERY -> "手機電量偏低。接上電源可避免電力不足中斷上傳。"
        SyncReason.RUNNING -> "正在處理手動上傳。回時間軸查看已送達的筆數。"
    }

    /** Label the actual calendar dates, preserving the timeline’s 04:00 boundary and DST folds. */
    private val today = TimelineMath.journalDay(at(state.now))
    val hasToday: Boolean get() = state.periods.any { TimelineMath.journalDay(at(it.start)) == today }

    fun dayLabel(period: SyncPeriod): String {
        val date = TimelineMath.journalDay(at(period.start))
        return (if (date == today) "今天 · " else "") + "${date.monthValue}月${date.dayOfMonth}日"
    }
    fun range(period: SyncPeriod): String {
        val start = at(period.start)
        val end = at(period.end)
        fun label(t: java.time.ZonedDateTime): String {
            val offset = if (start.offset != end.offset || zone.rules.getValidOffsets(t.toLocalDateTime()).size > 1) " ${t.offset}" else ""
            return clock.format(t) + offset
        }
        val first = if (start.toLocalDate() > TimelineMath.journalDay(start)) "次日 " else ""
        val crossing = if (end.toLocalDate() > start.toLocalDate()) "次日 " else ""
        return "$first${label(start)}–$crossing${label(end)}"
    }
    fun counts(period: SyncPeriod): String = buildList {
        if (period.pending > 0) add("待傳 ${period.pending} 筆")
        if (period.captures > 0) add("其中 ${period.captures} 筆擷取" + if (SyncReason.CHARGING in state.reasons) "等充電" else "")
        if (period.rejected > 0) add("隔離 ${period.rejected} 筆")
    }.joinToString(" · ")
}
