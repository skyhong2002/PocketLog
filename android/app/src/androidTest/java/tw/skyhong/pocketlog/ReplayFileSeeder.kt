package tw.skyhong.pocketlog

import android.app.Instrumentation
import org.json.JSONObject

/**
 * Sandbox-only: copies frames pushed to the app's external `files/replay-seed/` (one JSON object per file: `at_ms`, `app`, `format`,
 * `base64`) into the encrypted on-device replay archive, then deletes the plain files. Lets the
 * phone copy and a disposable loopback dev server replay the same moments.
 */
internal class ReplayFileSeeder(private val test: Instrumentation, private val pending: Boolean = false) {
    fun run(): String {
        val context = test.targetContext
        check(context.packageName == "tw.skyhong.pocketlog.sandbox") { "Sandbox installation only" }
        val credentials = checkNotNull(CredentialStore(context).load()) { "Pair the sandbox with the disposable dev server first" }
        val origin = android.net.Uri.parse(credentials.endpoint)
        check(origin.host == "127.0.0.1" || origin.host == "localhost") { "Loopback dev server only" }
        val folder = java.io.File(context.getExternalFilesDir(null), "replay-seed").apply { mkdirs() }
        val files = folder.listFiles()?.filter { it.name.matches(Regex("[0-9]{1,4}\\.json")) }?.sortedBy { it.name }.orEmpty()
        check(files.isNotEmpty()) { "No seed files in $folder (exists=${folder.exists()}, entries=${folder.list()?.size})" }
        val destination = JournalQueue.destination(credentials)
        val replay = LocalReplay(PrivateFiles(context))
        var saved = 0
        try {
            for (file in files) {
                val frame = JSONObject(file.readText())
                val at = frame.getLong("at_ms")
                val body = JSONObject().put("at_ms", at).put("app", frame.getString("app")).put("image_consent", true)
                    .put("screenshot", JSONObject().put("format", frame.getString("format")).put("base64", frame.getString("base64")))
                if (pending) {
                    // A capture still waiting to upload: a full observation in the upload queue.
                    body.put("id", "seed-pending-$at").put("text", "").put("analysis_consent", true)
                    JournalQueue(context).enqueue(credentials, "/v1/observations", body, at, false)
                } else replay.save("q_${at}_seed${saved}_${at}_ctx", JSONObject().put("destination", destination).put("body", body))
                saved++
            }
        } finally {
            files.forEach { it.delete() }
            folder.delete()
        }
        RecordingSettings(context).localReplay = true
        return "Saved $saved frames to the encrypted phone replay archive; plain seed files deleted."
    }
}
