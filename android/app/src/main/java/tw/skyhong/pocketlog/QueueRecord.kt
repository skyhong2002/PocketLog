package tw.skyhong.pocketlog

import org.json.JSONObject
import java.util.Base64

/** Plaintext inside one authenticated queue file. The upload API still receives JSON. */
internal object QueueRecord {
    private const val PREFIX = "PLQ1:"

    // Build a shallow copy at each level so callers retain their original observation.
    private fun JSONObject.replacing(key: String, value: Any) = JSONObject().also { result ->
        keys().forEach { result.put(it, if (it == key) value else get(it)) }
    }

    fun encode(entry: JSONObject): ByteArray {
        fun json() = entry.toString().toByteArray()
        if (entry.optString("path") != "/v1/observations") return json()
        val body = entry.getJSONObject("body")
        val image = body.optJSONObject("screenshot") ?: return json()
        if (!LocalReplay.hasImage(body) || image.optString("format") !in setOf("jpeg", "webp")) return json()
        val encoded = image.opt("base64") as? String ?: return json()
        if (encoded.length !in 4..RecordingRules.MAX_IMAGE_BASE64) return json()
        val pixels = try { Base64.getDecoder().decode(encoded) } catch (_: IllegalArgumentException) { return json() }
        try {
            // Never normalize an unusual payload on its way through quarantine or a retry.
            if (Base64.getEncoder().encodeToString(pixels) != encoded) return json()
            val header = entry.replacing("body", body.replacing("screenshot", image.replacing("base64", "")))
            val prefix = (PREFIX + header + "\n").toByteArray()
            return try { prefix + pixels } finally { prefix.fill(0) }
        } finally { pixels.fill(0) }
    }

    /** Offset zero denotes a legacy or non-image JSON record. */
    fun read(bytes: ByteArray): Pair<JSONObject, Int> {
        if (bytes.firstOrNull() != PREFIX.first().code.toByte()) return JSONObject(String(bytes, Charsets.UTF_8)) to 0
        val offset = bytes.indexOf(10) + 1
        require(offset > PREFIX.length && bytes.size - offset in 1..RecordingRules.MAX_IMAGE_BYTES)
        val header = String(bytes, 0, offset - 1, Charsets.UTF_8)
        require(header.startsWith(PREFIX))
        val entry = JSONObject(header.substring(PREFIX.length))
        val body = entry.getJSONObject("body")
        require(entry.getString("path") == "/v1/observations" && body.optBoolean("image_consent") && !body.optBoolean("protected_screen"))
        val image = body.getJSONObject("screenshot")
        require(image.getString("base64").isEmpty() && image.getString("format") in setOf("jpeg", "webp"))
        return entry to offset
    }

    fun restoreImage(entry: JSONObject, bytes: ByteArray, offset: Int) {
        if (offset == 0) return
        val pixels = bytes.copyOfRange(offset, bytes.size)
        try {
            entry.getJSONObject("body").getJSONObject("screenshot").put("base64", Base64.getEncoder().encodeToString(pixels))
        } finally { pixels.fill(0) }
    }
}
