package tw.skyhong.pocketlog

import java.net.URLEncoder
import java.util.Locale
import java.time.Instant
import java.time.ZoneId
import org.json.JSONObject

/** Pure bounds and URL rules for the native activity-card search. */
object TimelineSearch {
    const val MAX_QUERY_CHARS = 100
    const val MAX_RESULTS = 50
    const val MAX_REQUESTS = 5
    internal const val LOCAL_EPOCH = -1L

    data class Cursor(val startMs: Long, val id: String, val epoch: Long)
    data class Request(val query: String, val category: String?, val cursor: Cursor? = null)
    internal data class LocalPage(val cards: List<JSONObject>, val scanned: Int, val cursor: Cursor?)
    fun resultDate(at: Long, zone: ZoneId) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    private fun storedStart(card: JSONObject) = card.optLong("stored_start_ms", card.getLong("start_ms"))

    internal fun matches(card: JSONObject, request: Request): Boolean = !card.optBoolean("local_record") &&
        (request.category == null || card.optString("category") == request.category) &&
        listOf("app", "title", "summary").any { card.optString(it).lowercase(Locale.ROOT).contains(request.query.lowercase(Locale.ROOT)) }

    internal fun applyEdit(cards: List<JSONObject>, edit: JSONObject, request: Request): List<JSONObject> = cards.map { old ->
        JSONObject(old.toString()).apply {
            if (optString("id") == edit.getString("id")) {
                for (field in listOf("title", "summary", "category")) put(field, edit.getString(field))
                put("source", "user").put("pending_edit", true)
            }
        }
    }.filter { matches(it, request) }

    /** Same literal Unicode-insensitive fields, overlap window and key order as /v1/activities. */
    internal fun localPage(cards: List<JSONObject>, from: Long, to: Long, request: Request, limit: Int = MAX_RESULTS): LocalPage {
        require(limit in 1..MAX_RESULTS)
        requireNotNull(normalizeQuery(request.query))
        val ordered = cards.asSequence().filterNot { it.optBoolean("local_record") }
            .filter { it.getLong("end_ms") > from && it.getLong("start_ms") < to }
            .filter { card -> request.cursor?.let { storedStart(card) > it.startMs || (storedStart(card) == it.startMs && card.getString("id") > it.id) } ?: true }
            .sortedWith(compareBy<JSONObject> { storedStart(it) }.thenBy { it.getString("id") }).toList()
        val found = mutableListOf<JSONObject>()
        var scanned = 0
        for (card in ordered) {
            if (scanned == 2_000 || found.size == limit) break
            scanned++
            if (!matches(card, request)) continue
            found += JSONObject(card.toString()).put("start_ms", maxOf(from, card.getLong("start_ms")))
                .put("end_ms", minOf(to, card.getLong("end_ms")))
        }
        val cursor = ordered.getOrNull(scanned - 1)?.takeIf { scanned < ordered.size }
            ?.let { Cursor(storedStart(it), it.getString("id"), LOCAL_EPOCH) }
        return LocalPage(found, scanned, cursor)
    }

    fun normalizeQuery(value: String): String? = value.trim().takeIf { it.isNotEmpty() }
        ?.also { require(it.codePointCount(0, it.length) <= MAX_QUERY_CHARS) { "搜尋文字太長" } }

    fun path(fromMs: Long, toMs: Long, request: Request, limit: Int = MAX_RESULTS, serverFilter: Boolean = true): String = buildString {
        require(limit in 1..MAX_RESULTS)
        append("/v1/activities?from_ms=").append(fromMs)
            .append("&to_ms=").append(toMs).append("&limit=").append(limit)
        if (serverFilter) {
            append("&q=").append(encode(request.query))
            request.category?.let { append("&category=").append(encode(it)) }
        }
        request.cursor?.let {
            append("&after_start_ms=").append(it.startMs)
                .append("&after_id=").append(encode(it.id))
                .append("&epoch=").append(it.epoch)
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
        .replace("+", "%20")
}
