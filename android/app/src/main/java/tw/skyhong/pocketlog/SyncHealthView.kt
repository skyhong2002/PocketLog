package tw.skyhong.pocketlog

import android.view.View
import android.widget.LinearLayout
import java.time.ZoneId

/**
 * A single local snapshot. Refresh is explicit, so a large queue never becomes a polling job.
 * Uses the same fixed paper theme as every other page.
 */
internal class SyncHealthView(private val ui: Ui) {
    private fun action(parent: LinearLayout, label: String, onClick: () -> Unit) =
        ui.button(parent, label, Ui.Tone.TONAL) { onClick() }.apply {
            isSingleLine = false
            (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(12)
        }

    fun loading(parent: LinearLayout) {
        ui.spinnerRow(parent, "正在讀取手機上的同步狀態…")
    }

    fun failed(parent: LinearLayout, retry: () -> Unit) {
        ui.card(parent).apply {
            ui.body(this, "暫時讀不到手機上的同步狀態。請稍後再試。")
            action(this, "重新檢查", retry)
        }
    }

    fun render(parent: LinearLayout, state: SyncSnapshot, setup: () -> Unit, settings: () -> Unit,
               advanced: () -> Unit, timeline: () -> Unit, retry: () -> Unit) {
        val text = SyncHealthViewText(state, ZoneId.systemDefault())
        val reasons = state.reasons
        ui.card(parent).apply {
            ui.text(this, text.total, 21f, Palette.ACCENT_DARK, bold = true).isAccessibilityHeading = true
            text.oldest?.let { ui.body(this, it, top = 4) }
            ui.body(this, text.lastAck, top = 4)
            ui.meta(this, "檢查時間　${text.stamp(state.now)}", top = 6)
        }
        // A rejection never clears itself, so it stands apart from the counts.
        if (state.rejected > 0) ui.banner(parent, "另有 ${state.rejected} 筆被伺服器拒絕，已隔離在手機上，不會自動重試。", Ui.Kind.WARN)
        if (state.pending > 0 || state.rejected > 0 || reasons.isNotEmpty()) ui.card(parent).apply {
            ui.heading(this, "接下來會怎麼做？")
            for (reason in reasons) ui.body(this, text.reason(reason), top = 6)
            val connectionProblem = SyncReason.AUTH in reasons || SyncReason.SERVER in reasons
            if (state.pending > 0 && !connectionProblem && SyncReason.UNPAIRED !in reasons) {
                ui.body(this, "條件符合後，手機會自動上傳。手機休眠時可能會晚一點。", top = 6)
            }
            if (text.canRetryRejected) {
                ui.body(this, "先排除被拒絕的原因，再重試隔離的資料。", top = 6)
                action(this, "重試被拒絕的 ${state.rejected} 筆", retry)
            }
            when {
                SyncReason.UNPAIRED in reasons -> action(this, "連接伺服器", setup)
                connectionProblem -> action(this, "檢查連線設定", settings)
                SyncReason.PAUSED in reasons -> action(this, "查看暫停設定", settings)
            }
            if (SyncReason.CHARGING in reasons || SyncReason.METERED in reasons) action(this, "查看自動上傳設定", advanced)
            if (state.pending > 0 && !connectionProblem && SyncReason.UNPAIRED !in reasons) {
                action(this, "回時間軸查看上傳進度", timeline)
            }
        }
        if (state.periods.isNotEmpty()) {
            ui.groupLabel(parent, "待傳與隔離時段")
            ui.text(parent, "依手機時間列出，每天從 04:00 起算。跨時段的資料會重複列出。編輯過或沒有活動時間的資料，以存到手機的時間為準。",
                14f, Palette.MUTED, bottom = 8).setPadding(ui.dp(4), 0, ui.dp(4), 0)
            if (!text.hasToday) ui.body(parent, "今天沒有待傳或隔離的時段。", bottom = 8).setPadding(ui.dp(4), 0, ui.dp(4), 0)
            val days = state.periods.sortedBy { it.start }.groupBy(text::dayLabel)
            for ((label, periods) in days.entries.reversed()) ui.card(parent).apply {
                ui.heading(this, label)
                for (period in periods) {
                    ui.text(this, text.range(period), 17f, bold = true, top = 8)
                    ui.body(this, text.counts(period), top = 2)
                }
            }
        }
        ui.card(parent).apply {
            ui.heading(this, "保留期限")
            ui.point(this, "待傳資料", "畫面擷取最多保留 72 小時，其他 24 小時。隔離與重試不會延長期限。")
            ui.point(this, "已過期", "從這個版本起共 ${state.expired} 筆，不會再上傳。")
            ui.point(this, "離線回放", "另存 ${state.replayCopies} 張已上傳的畫面，最多 24 小時，不算在待傳裡。")
        }
        runStats(parent, state)
    }

    /** Counters for the battery protocol (docs/dev/SYNC_POWER.md). Collapsed: nothing here needs an action. */
    private fun runStats(parent: LinearLayout, state: SyncSnapshot) {
        val stats = SyncMetrics.snapshot(state.bytes)
        val card = ui.card(parent, padding = 8)
        val detail = ui.column().apply {
            setPadding(ui.dp(8), 0, ui.dp(8), ui.dp(8))
            ui.body(this, "背景工作 ${stats.workers} 次 · 上傳 ${stats.batches} 批 · 安排重試 ${stats.retries} 次")
            ui.body(this, "連線 ${stats.requests} 次 · 讀取手機檔案 ${stats.reads} 次、寫入 ${stats.writes} 次", top = 4)
            ui.body(this, "待傳資料最多曾占 ${SyncHealthViewText.size(stats.peakPendingBytes)}", top = 4)
            ui.meta(this, "包含瀏覽等操作，只記在這支手機，重新啟動 app 後歸零。次數不代表耗電量。", top = 6)
        }
        val toggle = ui.button(card, "", Ui.Tone.TEXT) {}
        fun show(open: Boolean) {
            detail.visibility = if (open) View.VISIBLE else View.GONE
            toggle.text = if (open) "本次執行統計 ▴" else "本次執行統計 ▾"
            toggle.contentDescription = "本次執行統計"
            toggle.stateDescription = if (open) "已展開" else "已收合"
        }
        toggle.setOnClickListener { show(detail.visibility != View.VISIBLE) }
        show(false)
        card.addView(detail, ui.lp())
    }
}
