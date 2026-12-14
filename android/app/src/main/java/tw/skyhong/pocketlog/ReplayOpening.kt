package tw.skyhong.pocketlog

/** Main-thread state. A card and its dialog share a deadline, but can seek independently. */
internal class ReplayOpening {
    // Identity distinguishes two attempts at the same bookmark, even in the same millisecond.
    class Target(val key: String, val deadline: Long) {
        // The card owns the reads. A dialog opened before or after the
        // search finishes can offer the same untried picture by identity.
        var jumpKey: String? = null
        var previewEarlier = false

        // A fast run of missing files can leave the next readable picture
        // just outside the initial search. Share one extra time budget
        // across the card and full screen, including repeated pump calls.
        private var extendedUntil: Long? = null
        private var attempts = 0

        // A new index can insert pictures before the old candidates. Count
        // actual speculative reads across those changes, not list offsets.
        fun takeSlot(early: Boolean, extend: Boolean, now: Long): Boolean {
            if (attempts >= LIMIT) return false
            if ((!early || attempts >= INITIAL) && (!extend || !canExtend(now))) return false
            attempts++
            return true
        }

        fun canExtend(now: Long): Boolean {
            val until = extendedUntil ?: (now + 400L).also { extendedUntil = it }
            return now < until
        }
    }

    companion object {
        const val INITIAL = 24
        // One half hour at the regular ten-second cadence. App switches
        // can add more captures, so keep the manual jump available.
        const val LIMIT = 180

        // First try nearby pictures plus two samples beyond the gap.
        // Additional positions are always local and in capture order.
        fun alternatives(first: Int, last: Int, onPhone: (Int) -> Boolean): List<Int> {
            val count = last - first
            if (count <= 12) return (first + 1..last).toList()
            val middle = first + 10 + (count - 10) / 2
            val initial = (first + 1..first + 10).toList() + listOf(middle, last)
            val skipped = (first + 11 until last).asSequence().filter { it != middle && onPhone(it) }
            return initial + skipped.take(LIMIT - initial.size)
        }
    }

    var target: Target? = null
        private set
    var cardRead: String? = null
        private set
    val active get() = target != null
    val followingCard get() = cardRead != null && target?.key == cardRead

    fun begin(key: String, deadline: Long): Target =
        Target(key, deadline).also { target = it }

    fun follow(start: Target, reading: Boolean) {
        target = start
        cardRead = start.key.takeIf { reading }
    }

    fun resolve() {
        target = null
    }

    fun seek(key: String?) {
        resolve()
        // Suppress speculative duplicates while away, but let the viewer
        // explicitly request a fresh read even if the card is still blocked.
        if (cardRead == key) cardRead = null
    }

    fun finishCardRead(key: String): Boolean {
        if (cardRead != key) return false
        cardRead = null
        return true
    }
}
