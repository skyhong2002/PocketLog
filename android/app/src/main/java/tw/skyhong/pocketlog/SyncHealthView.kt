package tw.skyhong.pocketlog

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.view.View
import android.view.Window
import android.view.WindowInsetsController
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import java.time.ZoneId

/** A single local snapshot. Refresh is explicit, so a large queue never becomes a polling job. */
internal class SyncHealthView(private val ui: Ui) {
    private val night = ui.context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val canvas = if (night) 0xFF101B17.toInt() else Palette.CANVAS
    private val paper = if (night) 0xFF1B2B24.toInt() else Palette.PAPER
    private val ink = if (night) 0xFFF0F6F1.toInt() else Palette.INK
    private val secondary = if (night) 0xFFC1D1C8.toInt() else Palette.MUTED
    private val accent = if (night) 0xFFAAE5C3.toInt() else Palette.ACCENT_DARK
    private val border = if (night) 0xFF395047.toInt() else Palette.BORDER

    /** The rest of the app uses a fixed paper theme. Only change shared surfaces while this page owns them. */
    fun theme(window: Window, shell: LinearLayout, header: LinearLayout, divider: View): (() -> Unit)? {
        if (!night) return null
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        val controller = window.insetsController
        val before = controller?.systemBarsAppearance ?: mask
        controller?.setSystemBarsAppearance(0, mask)
        shell.setBackgroundColor(canvas)
        header.setBackgroundColor(canvas)
        divider.setBackgroundColor(border)
        header.findViewWithTag<TextView>("screen-title")?.setTextColor(ink)
        for (index in 0 until header.childCount) (header.getChildAt(index) as? ImageButton)?.imageTintList = ColorStateList.valueOf(ink)
        return {
            controller?.setSystemBarsAppearance(before, mask)
            shell.setBackgroundColor(Palette.CANVAS)
            header.setBackgroundColor(Palette.CANVAS)
            divider.setBackgroundColor(Palette.BORDER)
        }
    }

    private fun card(parent: LinearLayout) = ui.card(parent, paper).apply { background = ui.shape(paper, 18f, border) }

    private fun action(parent: LinearLayout, label: String, onClick: () -> Unit) =
        ui.button(parent, label, Ui.Tone.TONAL) { onClick() }.apply {
            isSingleLine = false
            if (night) {
                background = ui.ripple(ui.shape(border, 24f), 24f)
                setTextColor(accent)
            }
        }

    fun loading(parent: LinearLayout) {
        ui.text(parent, "正在讀取手機上的同步狀態…", 15f, secondary, top = 12)
    }

    fun failed(parent: LinearLayout, retry: () -> Unit) {
        ui.text(parent, "暫時讀不到手機上的同步狀態。請稍後再試。", 15f, ink, bottom = 8)
        action(parent, "重新檢查", retry)
    }

    fun render(parent: LinearLayout, state: SyncSnapshot, setup: () -> Unit, settings: () -> Unit,
               advanced: () -> Unit, timeline: () -> Unit, retry: () -> Unit) {
        val text = SyncHealthViewText(state, ZoneId.systemDefault())
        val reasons = state.reasons
        card(parent).apply {
            ui.text(this, text.total, 21f, accent, bold = true).isAccessibilityHeading = true
            text.oldest?.let { ui.text(this, it, 15f, ink, top = 4) }
            ui.text(this, text.lastAck, 15f, ink, top = 4)
            ui.text(this, "檢查時間　${text.stamp(state.now)}", 13f, secondary, top = 6)
            if (state.rejected > 0) {
                ui.text(this, "另有 ${state.rejected} 筆遭拒，已隔離。這些資料不會自動重試。", 15f, ink, top = 10, bold = true)
            }
        }
        if (state.pending > 0 || state.rejected > 0 || reasons.isNotEmpty()) card(parent).apply {
            ui.text(this, "接下來會怎麼做？", 17f, ink, bold = true).isAccessibilityHeading = true
            for (reason in reasons) ui.text(this, text.reason(reason), 15f, ink, top = 8)
            val connectionProblem = SyncReason.AUTH in reasons || SyncReason.SERVER in reasons
            if (state.pending > 0 && !connectionProblem && SyncReason.UNPAIRED !in reasons) {
                ui.text(this, "符合條件後由 Android 自動排程。休眠期間可能延後，喚醒後再查看進度。", 15f, ink, top = 8)
            }
            if (text.canRetryRejected) {
                ui.text(this, "確認拒絕原因已排除後，再將隔離資料放回待傳佇列。", 15f, ink, top = 8)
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
            ui.text(parent, "待傳與隔離時段", 18f, ink, bold = true).isAccessibilityHeading = true
            ui.text(parent, "依手機時間分組，04:00 換日。跨時段的批次會重複列出。編輯或缺少時間時以入列時間為準。", 14f, secondary, top = 4, bottom = 8)
            if (!text.hasToday) ui.text(parent, "今天沒有待傳或隔離的時段。", 15f, ink, bottom = 8)
            val days = state.periods.sortedBy { it.start }.groupBy(text::dayLabel)
            for ((label, periods) in days.entries.reversed()) card(parent).apply {
                ui.text(this, label, 16f, accent, bold = true).isAccessibilityHeading = true
                for (period in periods) {
                    ui.text(this, text.range(period), 16f, ink, bold = true, top = 10)
                    ui.text(this, text.counts(period), 14f, secondary, top = 2)
                }
            }
        }
        card(parent).apply {
            ui.text(this, "保留期限", 17f, ink, bold = true).isAccessibilityHeading = true
            ui.text(this, "畫面擷取最多保留 72 小時，其他待傳資料 24 小時。隔離與重試不會延長期限。", 15f, ink, top = 8)
            ui.text(this, "本版起累計過期 ${state.expired} 筆，不再上傳。", 15f, ink, top = 6)
            ui.text(this, "已上傳的離線回放副本 ${state.replayCopies} 張，不計入待傳，最多保留 24 小時。", 15f, ink, top = 6)
        }
        val stats = SyncMetrics.snapshot(state.bytes)
        card(parent).apply {
            ui.text(this, "本次執行統計", 17f, ink, bold = true).isAccessibilityHeading = true
            ui.text(this, "背景工作 ${stats.workers} 次 · 上傳 ${stats.batches} 批 · 排程重試 ${stats.retries} 次", 14f, ink, top = 8)
            ui.text(this, "網路請求 ${stats.requests} 次 · 私有檔案讀取 ${stats.reads} 次、寫入 ${stats.writes} 次", 14f, ink, top = 6)
            ui.text(this, "待傳容量峰值 ${SyncHealthViewText.size(stats.peakPendingBytes)}", 14f, ink, top = 6)
            ui.text(this, "包含瀏覽等操作，只在本機統計，程式重啟後歸零。次數不代表實際耗電量。", 13f, secondary, top = 8)
        }
    }
}
