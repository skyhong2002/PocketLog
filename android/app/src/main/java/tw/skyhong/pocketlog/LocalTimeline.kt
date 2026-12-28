package tw.skyhong.pocketlog

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** An encrypted, bounded timeline made from app sessions and captured text. It never stores images. */
internal class LocalTimeline(private val files: JournalFiles, private val legacyIndex: LocalReplay.LegacyIndex? = null) {
    constructor(context: Context) : this(PrivateFiles(context))

    fun recordObservation(body: JSONObject) {
        val at = body.getLong("at_ms")
        val text = RecordingRules.cap(body.optString("text"), 1_000)
        append(listOf(card("capture-" + body.getString("id"), body.getString("app"), at, at + 1, text)))
    }

    fun recordActivities(activities: JSONArray) {
        append((0 until activities.length()).map { index ->
            val activity = activities.getJSONObject(index)
            card("usage-" + activity.getString("id"), activity.getString("app"),
                activity.getLong("start_ms"), activity.getLong("end_ms"), "")
        })
    }

    private fun card(id: String, app: String, start: Long, end: Long, text: String) =
        JSONObject().put("id", id).put("app", app).put("start_ms", start).put("end_ms", end)
            .put("category", "unsorted").put("summary", text).put("local_record", true)

    private fun read(name: String): List<JSONObject> {
        val bytes = runCatching { files.read(name) }.getOrNull() ?: return emptyList()
        return try {
            val items = JSONArray(String(bytes, Charsets.UTF_8))
            (0 until items.length()).map(items::getJSONObject)
        } catch (_: Exception) { emptyList() } finally { bytes.fill(0) }
    }

    private fun append(cards: List<JSONObject>) {
        for ((bucket, incoming) in cards.groupBy { it.getLong("start_ms") / BUCKET_MS }) {
            val name = PREFIX + bucket
            val rows = (read(name) + incoming).distinctBy { it.getString("id") }.takeLast(72)
            val bytes = JSONArray(rows).toString().toByteArray()
            try { files.write(name, bytes) } finally { bytes.fill(0) }
        }
    }

    fun render(from: Long, to: Long, cached: JSONObject? = null, offline: Boolean = true, preview: List<Session> = emptyList(),
               destination: String? = null, onChecking: ((JSONObject) -> Unit)? = null,
               onPlayable: ((JSONObject) -> Unit)? = null): JSONObject {
        val existing = cached?.optJSONArray("cards") ?: JSONArray()
        val server = (0 until existing.length()).map(existing::getJSONObject)
        // Include sessions crossing the day boundary. UsageStats does not retain an unbounded open session.
        val local = ((from - RecordingRules.MAX_SESSION) / BUCKET_MS..to / BUCKET_MS).asSequence()
            .flatMap { read(PREFIX + it).asSequence() }
            .filter { it.getLong("end_ms") > from && it.getLong("start_ms") < to }
            .toList()
        val previewCards = preview.filter { it.end > from && it.start < to }
            .map { card("usage-" + it.id, it.app, it.start, it.end, "") }
        val usage = (local.filter { it.getString("id").startsWith("usage-") } + previewCards)
            .distinctBy { it.getString("id") }
        val captures = local.filterNot { it.getString("id").startsWith("usage-") }
            .sortedBy { it.getLong("start_ms") }
        val capturesByApp = captures.groupBy { it.getString("app") }
        val used = mutableSetOf<String>()
        for (session in usage) {
            // Clip before subtracting server coverage so the other day's portion cannot reappear.
            val start = session.getLong("start_ms")
            if (start < from) session.put("stored_start_ms", start).put("start_ms", from)
            if (session.getLong("end_ms") > to) session.put("end_ms", to)
            val matching = capturesByApp[session.getString("app")].orEmpty().filter {
                it.getLong("start_ms") in session.getLong("start_ms") until session.getLong("end_ms")
            }
            matching.forEach { used.add(it.getString("id")) }
            matching.lastOrNull { it.optString("summary").isNotBlank() }?.let { session.put("summary", it.getString("summary")) }
        }
        val coverageByApp = server.groupBy { it.optString("app") }.mapValues { (_, cards) ->
            cards.flatMap(CardCapture::intervals).sortedBy { it.start }
        }
        val grouped = mutableListOf<JSONObject>()
        for (capture in captures.filterNot { it.getString("id") in used }) {
            val previous = grouped.lastOrNull()
            if (previous != null && capture.getString("app") == previous.getString("app") &&
                capture.getLong("start_ms") - previous.getLong("end_ms") <= 2 * RecordingRules.CONTEXT_INTERVAL) {
                previous.put("end_ms", capture.getLong("end_ms"))
                capture.optString("summary").takeIf { it.isNotBlank() }?.let { previous.put("summary", it) }
            } else grouped += capture
        }
        val unmatched = (usage + grouped).flatMap { card ->
            if (card.optString("summary").isBlank()) card.put("source", "app_only")
            val start = card.getLong("start_ms")
            val end = card.getLong("end_ms")
            val covered = coverageByApp[card.getString("app")].orEmpty()
                .filter { it.start < end && it.end > start }
            if (covered.isEmpty()) return@flatMap listOf(card)
            val gaps = mutableListOf<Pair<Long, Long>>()
            var cursor = start
            for (coverage in covered) {
                if (cursor < coverage.start) gaps += cursor to coverage.start
                cursor = maxOf(cursor, coverage.end)
            }
            if (cursor < end) gaps += cursor to end
            gaps.map { (left, right) ->
                JSONObject(card.toString()).put("start_ms", left).put("end_ms", right)
                    .put("id", card.getString("id") + "-" + left)
            }
        }
        val cards = (server + unmatched).sortedBy { it.getLong("start_ms") }
        val result = (cached ?: JSONObject()).put("offline", offline).put("cards", JSONArray(cards))
        // A reused day can carry the previous scan's result. Partial previews
        // can prove presence, but only the final pass can report absence.
        result.put("phone_scan_complete", false)
        if (cards.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val store = LocalReplay(files, legacyIndex)
            val refs = store.candidates(from, to, now)
            val deleted = destination?.let { store.deleted(it, now) }.orEmpty()
            val checked = mutableMapOf<String, ReplayMoment?>()
            var checking = onChecking
            fun emit(snapshot: JSONObject) {
                checking = null
                onPlayable?.invoke(snapshot)
            }
            fun moment(ref: LocalReplay.Ref): ReplayMoment? {
                if (ref.name !in checked) {
                    // After a batch without a published hit, make the cards
                    // searchable. Never copy an earlier pass's phone hints.
                    if (checked.size == PREVIEW_BATCH) checking?.let { publish ->
                        checking = null
                        val snapshot = JSONObject(result.toString())
                        val rows = snapshot.getJSONArray("cards")
                        for (i in 0 until rows.length()) rows.getJSONObject(i).apply {
                            remove("phone_parts")
                            remove("phone_replay")
                            remove("phone_probe_ms")
                            remove("phone_first_ms")
                            remove("phone_last_ms")
                            remove("phone_sparse")
                            remove("phone_gap")
                            remove("phone_time_gap")
                            remove("phone_candidate_limit")
                        }
                        publish(snapshot)
                    }
                    checked[ref.name] = runCatching { store.moment(ref, destination, from, to, null, now) }
                        .getOrNull()?.takeUnless { item -> deleted.any { it.matches(item) } }
                }
                return checked[ref.name]
            }
            // Local observations can identify a promising instant anywhere in
            // an unindexed queue. They only affect read order. Every candidate
            // still needs an authenticated envelope and the usual card checks.
            var previewIndexed = false
            if (onPlayable != null) {
                val (indexed, legacy) = refs.partition(store::hasIndex)
                previewIndexed = legacy.size <= 1
                // A batch of consecutive reads can all belong to one morning
                // period. On longer days try a first candidate per displayed
                // period, including both ends, within the same read budget.
                if (legacy.isEmpty() && indexed.size > PREVIEW_BATCH &&
                    indexed.last().at - indexed.first().at > 30 * 60_000L) {
                    val periods = periodCandidates(cards, indexed)
                    if (periods.size > 1) {
                        // Keep the first result fast even on a busy day. Use a
                        // second bounded pass for other periods and for misses.
                        val sampled = if (periods.size <= PREVIEW_BATCH) periods else
                            List(PREVIEW_BATCH) { periods[it * periods.lastIndex / (PREVIEW_BATCH - 1)] }
                        val probes = sampled.mapTo(linkedSetOf()) { indexed[it.span.first] }
                        fun checkProbes() = checkCards(cards, probes.toList(), ::moment, ranges = false)
                        fun publish() {
                            emit(JSONObject(result.toString()))
                            previewIndexed = false
                        }
                        checkProbes()
                        val initial = periods.count { it.playable(cards) }
                        if (initial > 0) publish()
                        // Share the remaining budget across unresolved periods.
                        // After the edges, check a few more early pictures and
                        // bisect the interior. Batch these checks to avoid
                        // walking every card once per missing picture.
                        val budget = 4 * PREVIEW_BATCH
                        val pending = periods.associateWithTo(linkedMapOf()) { probeOrder(it.span).iterator() }
                        var lastCheck = probes.size
                        var round = 0
                        while (pending.isNotEmpty() && probes.size < budget) {
                            val windows = pending.iterator()
                            while (windows.hasNext() && probes.size < budget) {
                                val (period, order) = windows.next()
                                if (period.playable(cards) || !order.hasNext()) windows.remove()
                                else probes.add(indexed[order.next()])
                            }
                            round++
                            if (probes.size > lastCheck && (round <= 4 || probes.size - lastCheck >= PREVIEW_BATCH)) {
                                checkProbes()
                                lastCheck = probes.size
                            }
                        }
                        if (probes.size > lastCheck) checkProbes()
                        if (periods.count { it.playable(cards) } > initial) publish()
                    }
                }
                val timesWithFiles = legacy.mapTo(hashSetOf()) { it.at }
                val observations = capturesByApp.mapValues { (_, rows) ->
                    rows.map { it.getLong("start_ms") }.filter { it in timesWithFiles }
                }
                val suggested = hashSetOf<Long>()
                for (card in cards) {
                    val times = observations[card.optString("app")] ?: continue
                    val start = card.getLong("start_ms")
                    val end = card.getLong("end_ms")
                    val first = times.binarySearch(start).let { if (it < 0) it.inv() else it }
                    times.getOrNull(first)?.takeIf { it < end }?.let(suggested::add)
                }
                val probes = indexed.toMutableSet()
                legacy.filterTo(probes) { it.at in suggested }
                // Visit both edges, then bisect the remaining intervals in
                // breadth-first order. Cache verified results for the full scan.
                var divisions = 1
                while (divisions < legacy.size) {
                    if (divisions == 1) {
                        probes.add(legacy.first())
                        probes.addAll(legacy.takeLast(2))
                    } else {
                        if (divisions == 2) probes.addAll(legacy.take(3))
                        for (i in 1 until divisions step 2) {
                            val start = (legacy.lastIndex.toLong() * i / divisions).toInt()
                            probes.addAll(legacy.subList(start, minOf(start + 2, legacy.size)))
                        }
                    }
                    checkCards(cards, probes.toList(), ::moment, ranges = false)
                    if (cards.any { it.optBoolean("phone_replay") }) {
                        emit(JSONObject(result.toString()))
                        // One early match elsewhere on the day should not hide
                        // a sparse visit until the full scan. Probe a bounded
                        // set of additional centers and edges, then publish at
                        // most one more preview if a new card became playable.
                        val missing = cards.filterNot { it.optBoolean("phone_replay") }
                        val before = probes.size
                        val budget = before + PREVIEW_BATCH
                        fun insertion(at: Long) = legacy.binarySearchBy(at) { it.at }.let { if (it < 0) it.inv() else it }
                        for (visit in missing) {
                            if (probes.size >= budget) break
                            val start = insertion(visit.getLong("start_ms"))
                            val end = insertion(visit.getLong("end_ms"))
                            if (start >= end) continue
                            for (index in listOf((start + end) / 2, start, end - 1)) {
                                if (probes.size < budget) probes.add(legacy[index])
                            }
                        }
                        if (probes.size > before) {
                            checkCards(missing, probes.toList(), ::moment, ranges = false)
                            if (missing.any { it.optBoolean("phone_replay") }) emit(JSONObject(result.toString()))
                        }
                        break
                    }
                    divisions *= 2
                }
            }
            // Keep short passes to a single render. If the first batch is all
            // out of scope, publish after the first real match instead. Never
            // infer availability from a sidecar or a stale card flag alone.
            var matched = false
            // After a dozen misses, pair each forward read with one from
            // the recent end. Limit extra work to two batches, even if the
            // day has a large queue outside the displayed card ranges.
            var recent = refs.lastIndex
            fun rangeMoment(ref: LocalReplay.Ref): ReplayMoment? {
                if (previewIndexed && checked.size >= PREVIEW_BATCH && ref.name !in checked &&
                    (matched || recent >= maxOf(0, refs.size - 2 * PREVIEW_BATCH))) {
                    if (!matched) {
                        val next = moment(ref)
                        val tail = moment(refs[recent--])
                        if (next == null && tail == null) return null
                        // Only try an early snapshot once. If this candidate
                        // fails the card checks, wait for a confirmed match.
                        recent = -1
                    }
                    val snapshot = JSONObject(result.toString())
                    val rows = snapshot.getJSONArray("cards")
                    val partial = List(rows.length(), rows::getJSONObject)
                    checkCards(partial, refs.filter { it.name in checked }, { checked[it.name] }, ranges = false)
                    if (partial.any { it.optBoolean("phone_replay") }) {
                        previewIndexed = false
                        emit(snapshot)
                    }
                }
                return moment(ref)
            }
            fun sidecar(ref: LocalReplay.Ref): ReplayMoment? {
                if (ref.name in checked) return checked[ref.name]
                return runCatching { store.moment(ref, destination, from, to, null, now, indexOnly = true) }.getOrNull()
            }
            checkCards(cards, refs, ::rangeMoment, ranges = true,
                densityProbe = if (offline) ::sidecar else null, observations = capturesByApp) { matched = true }
        }
        return result.put("phone_scan_complete", true)
    }

    private fun probeOrder(span: IntRange): Sequence<Int> = sequence {
        for (i in span.first..minOf(span.first + 2, span.last)) yield(i)
        if (span.last - span.first < 3) return@sequence
        yield(span.last)
        for (i in span.first + 3..minOf(span.first + 4, span.last - 1)) yield(i)
        val count = span.last - span.first + 1
        var divisions = 2
        while (divisions < 2 * count) {
            for (i in 1 until divisions step 2) {
                val offset = (i.toLong() * count / divisions).toInt()
                if (offset in 5 until count - 1) yield(span.first + offset)
            }
            divisions *= 2
        }
    }.distinct()

    // Overlapping cards can have identical candidate spans but different
    // eligible apps, gaps or capture IDs. Only a match on this card counts.
    private data class Period(val span: IntRange, val members: List<Int>, val part: Int?) {
        fun playable(cards: List<JSONObject>): Boolean {
            if (part == null) return members.any { cards[it].optBoolean("phone_replay") }
            val matches = cards[members.single()].optJSONArray("phone_parts") ?: return false
            return (0 until matches.length()).any { matches.getInt(it) == part }
        }
    }

    private fun periodCandidates(cards: List<JSONObject>, refs: List<LocalReplay.Ref>): List<Period> {
        val entries = cards.map(CardCapture::timelineEntry)
        fun lowerBound(at: Long): Int {
            var low = 0
            var high = refs.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (refs[mid].at < at) low = mid + 1 else high = mid
            }
            return low
        }
        return TimelineMath.displayGroups(entries).flatMap { group ->
            val parts = if (group.size == 1) CardCapture.replayParts(cards[group.first()]) else emptyList()
            val windows = parts.ifEmpty {
                listOf(TimelineMath.Interval(entries[group.first()].interval.start, group.maxOf { entries[it].interval.end }))
            }
            windows.mapIndexedNotNull { i, span ->
                val start = lowerBound(span.start)
                val end = lowerBound(span.end)
                if (start >= end) null else Period(start until end, group, i.takeIf { parts.isNotEmpty() })
            }
        }
    }

    private fun checkCards(cards: List<JSONObject>, refs: List<LocalReplay.Ref>,
                           moment: (LocalReplay.Ref) -> ReplayMoment?, ranges: Boolean,
                           densityProbe: ((LocalReplay.Ref) -> ReplayMoment?)? = null,
                           observations: Map<String, List<JSONObject>> = emptyMap(), onMatch: ((Long) -> Unit)? = null) {
        var remaining = PREVIEW_BATCH
        val candidates = refs.mapNotNull { ref ->
            (if (ref.exactTime) ref.at else moment(ref)?.at)?.let { it to ref }
        }.sortedBy { it.first }
        fun lowerBound(at: Long): Int {
            var low = 0
            var high = candidates.size
            while (low < high) {
                val mid = (low + high) / 2
                if (candidates[mid].first < at) low = mid + 1 else high = mid
            }
            return low
        }
        // An empty interval in the whole phone index is also empty for
        // every app in a group. Find it once, without opening any files.
        val breaks = if (ranges && densityProbe != null) (1 until candidates.size).filter { i ->
            candidates[i].first - candidates[i - 1].first >= ReplayTimeline.GAP_MS
        } else emptyList()
        for (card in cards) {
            var first: Long? = null
            var last: Long? = null
            var possiblePictures = 0
            val crossApp = card.optBoolean("screen_derived")
            val app = card.optString("app")
            val parts = CardCapture.replayParts(card)
            val available = mutableSetOf<Int>()
            for (span in CardCapture.intervals(card)) {
                fun checkSpan(start: Long, end: Long, index: Int?) {
                    if (start >= end) return
                    val begin = lowerBound(start)
                    val limit = lowerBound(end)
                    possiblePictures += limit - begin
                    val range = begin until limit
                    fun matching(i: Int) = moment(candidates[i].second)?.takeIf {
                        (crossApp || it.app == app) && it.at in start until end && !CardCapture.excludes(card, it.captureId)
                    }?.at
                    val at = range.firstNotNullOfOrNull(::matching) ?: return
                    if (first == null) first = at
                    onMatch?.invoke(at)
                    if (ranges) last = range.reversed().firstNotNullOfOrNull(::matching)
                    if (index != null) available.add(index)
                }
                if (parts.isEmpty()) checkSpan(span.start, span.end, null)
                else parts.forEachIndexed { i, part ->
                    checkSpan(maxOf(span.start, part.start), minOf(span.end, part.end), i)
                }
            }
            if (parts.isNotEmpty()) card.put("phone_parts", JSONArray(available))
            card.put("phone_replay", first != null)
            // A provisional start is a scheduling hint only. Do not present it
            // as the beginning of the available range or save it in the day.
            card.put("phone_probe_ms", first.takeUnless { ranges })
            card.put("phone_first_ms", first.takeIf { ranges })
            card.put("phone_last_ms", last)
            // Grouped playback spans apps. Keep the original upper bound
            // for groups even if this individual visit excludes other apps.
            card.put("phone_candidate_limit", possiblePictures.takeIf { ranges && it <= 31 })
            val spanMs = (last ?: 0L) - (first ?: 0L)
            val limit = spanMs / 60_000L + 1
            // Only refine a borderline result. Share one batch across the
            // entire day, stop at a match or an unknown, and never read pixels.
            if (densityProbe != null && !crossApp && spanMs >= 60_000 && parts.isEmpty() &&
                possiblePictures - limit in 1L..remaining.toLong()) {
                val start = checkNotNull(first)
                val end = checkNotNull(last)
                val gaps = CardCapture.gaps(card)
                for (i in lowerBound(start + 1) until lowerBound(end)) {
                    if (possiblePictures <= limit || remaining == 0) break
                    val (at, ref) = candidates[i]
                    if (!ref.exactTime || gaps.any { at in it.start until it.end }) continue
                    remaining--
                    val interior = densityProbe(ref) ?: break
                    if (interior.at != at || interior.app == app) break
                    possiblePictures--
                }
            }
            // Both sides must fall between verified captures. A leading
            // or trailing absence already has a clipped range on the card.
            val timeGap = if (breaks.isNotEmpty() && spanMs >= ReplayTimeline.GAP_MS && parts.isEmpty()) {
                val startIndex = lowerBound(checkNotNull(first))
                val i = breaks.binarySearch(startIndex + 1).let { if (it < 0) -it - 1 else it }
                i < breaks.size && candidates[breaks[i]].first <= checkNotNull(last)
            } else false
            if (timeGap) card.put("phone_time_gap", true) else card.remove("phone_time_gap")
            // Observations can suggest where to look, but never establish
            // a gap. Rule out every candidate within a full minute using
            // authenticated metadata. An unknown candidate stops the check.
            val gap = if (!timeGap && densityProbe != null && !crossApp && spanMs >= 180_000 &&
                parts.isEmpty() && remaining > 0 && possiblePictures - limit > PREVIEW_BATCH) {
                val start = checkNotNull(first)
                val end = checkNotNull(last)
                val middle = start + spanMs / 2
                fun emptyMinute(center: Long): Boolean {
                    val begin = lowerBound(center - ReplayTimeline.GAP_MS / 2)
                    val limitIndex = lowerBound(center + ReplayTimeline.GAP_MS / 2)
                    return limitIndex > begin && limitIndex - begin <= remaining && (begin until limitIndex).all { i ->
                        val (at, ref) = candidates[i]
                        remaining--
                        val item = densityProbe(ref)
                        item != null && item.at == at && item.app != app
                    }
                }
                val suggested = quietMinute(observations[app].orEmpty(), start, end)
                (suggested != null && suggested != middle && emptyMinute(suggested)) || emptyMinute(middle)
            } else false
            if (gap) card.put("phone_gap", true) else card.remove("phone_gap")
            val sparse = ranges && possiblePictures >= 2 && possiblePictures <= limit
            if (sparse) card.put("phone_sparse", true) else card.remove("phone_sparse")
        }
    }

    // The day already has these local observations in time order. Search
    // only inside this visit, bounded by its two verified phone pictures.
    private fun quietMinute(rows: List<JSONObject>, start: Long, end: Long): Long? {
        if (rows.isEmpty()) return null
        val first = rows.binarySearchBy(start) { it.getLong("start_ms") }.let { if (it < 0) it.inv() else it }
        var previous = start
        var longest = ReplayTimeline.GAP_MS
        var center: Long? = null
        for (i in first..rows.size) {
            val at = minOf(end, rows.getOrNull(i)?.getLong("start_ms") ?: end)
            val span = at - previous
            if (span > longest) {
                center = previous + span / 2
                longest = span
            }
            if (at == end) break
            previous = at
        }
        return center
    }

    fun prune(now: Long = System.currentTimeMillis()) {
        val limit = now - 30 * RecordingRules.RAW_TTL
        var retained = 0L
        for (name in files.names(PREFIX).sortedByDescending { bucketTime(it) }) {
            retained += files.size(name)
            if (bucketTime(name) + BUCKET_MS <= limit || retained > MAX_BYTES) files.remove(name)
        }
    }

    fun clear() = files.names(PREFIX).forEach(files::remove)

    private fun bucketTime(name: String) = (name.removePrefix(PREFIX).toLongOrNull() ?: 0) * BUCKET_MS

    private companion object {
        const val PREVIEW_BATCH = 12
        const val PREFIX = "local_timeline_"
        const val BUCKET_MS = 5 * 60_000L
        const val MAX_BYTES = 48 * 1024 * 1024L
    }
}
