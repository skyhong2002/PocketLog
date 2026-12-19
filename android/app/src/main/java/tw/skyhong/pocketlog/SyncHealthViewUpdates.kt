package tw.skyhong.pocketlog

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.FileObserver
import android.os.Handler
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/** The timeline only. No journal reads on callbacks, timers while idle, or retained file names. */
internal class SyncHealthViewUpdates(
    private val context: Context,
    private val handler: Handler,
    private val draw: () -> Unit,
) {
    companion object {
        private val active = CopyOnWriteArraySet<SyncHealthViewUpdates>()
        fun manualProgressChanged() = active.forEach { it.invalidate() }
    }

    private val queued = AtomicBoolean(false)
    private val refresh = Runnable {
        queued.set(false)
        if (this in active) draw()
    }
    private fun invalidate(delay: Long = 350L) {
        if (this in active && queued.compareAndSet(false, true)) handler.postDelayed(refresh, delay)
    }
    private val preferences = context.getSharedPreferences("recording", Context.MODE_PRIVATE)
    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "next" || key == "rejected_destination" || key == "control_refused") invalidate()
    }
    private val deadline = Runnable { invalidate(0L) }

    /** One foreground refresh at the server deadline. No polling and no wakeup alarm. */
    fun refreshAtDeadline(at: Long) {
        handler.removeCallbacks(deadline)
        if (this in active && at > 0L) handler.postDelayed(deadline, (at - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    private val files = object : FileObserver(PrivateFiles(context).directory, FileObserver.MOVED_TO or FileObserver.DELETE) {
        override fun onEvent(event: Int, path: String?) {
            // AtomicFile commits by moving the completed file. Ignore temporary files and all caches.
            if (path != null && path.endsWith(".enc") && (path.startsWith("q_") || path.startsWith("r_")))
                invalidate(if (SyncEngine.manualProgress?.running == true) 350L else 2_000L)
        }
    }
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val network = object : ConnectivityManager.NetworkCallback() {
        private var previous: String? = null
        override fun onLost(network: Network) {
            previous = null
            invalidate()
        }
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            // Ignore signal and bandwidth fluctuations that do not affect upload eligibility.
            val policy = SyncEngine.networkStatus(networkCapabilities, wifiOnly = true).orEmpty()
            if (policy != previous) invalidate()
            previous = policy
        }
    }
    private val charging = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = invalidate()
    }

    fun start() {
        if (!active.add(this)) return
        // Fold the default network's initial callback into the first render.
        invalidate(120L)
        preferences.registerOnSharedPreferenceChangeListener(changed)
        files.startWatching()
        runCatching { manager.registerDefaultNetworkCallback(network) }
        runCatching {
            context.registerReceiver(charging, IntentFilter(BatteryManager.ACTION_CHARGING).apply {
                addAction(BatteryManager.ACTION_DISCHARGING)
            }, Context.RECEIVER_NOT_EXPORTED)
        }
    }

    fun stop() {
        if (!active.remove(this)) return
        preferences.unregisterOnSharedPreferenceChangeListener(changed)
        handler.removeCallbacks(deadline)
        files.stopWatching()
        runCatching { manager.unregisterNetworkCallback(network) }
        runCatching { context.unregisterReceiver(charging) }
        handler.removeCallbacks(refresh)
        queued.set(false)
    }
}
