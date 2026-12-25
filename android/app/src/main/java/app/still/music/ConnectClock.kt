package app.still.music

/**
 * Home epoch minus the local clock, in milliseconds. Use the quickest recent
 * round trip. Slower trips include queuing on one side or the other. A live
 * event alone is a lower bound, never a measurement of one-way transit.
 */
internal class ConnectClock {
    var offset = 0L
        private set
    private data class Trip(val at: Long, val rtt: Long, val offset: Long)
    private val trips = ArrayDeque<Trip>()
    private var eventAt = -1L
    val calibrated get() = trips.isNotEmpty()
    val roundTripMs get() = trips.firstOrNull()?.rtt ?: 0L

    private fun fresh(at: Long, now: Long) = at >= 0 && now - at in 0..60_000L

    private fun expire(now: Long) {
        while (trips.isNotEmpty() && !fresh(trips.first().at, now)) trips.removeFirst()
        if (trips.isNotEmpty()) offset = trips.first().offset
    }

    fun roundTrip(home: Long, sent: Long, got: Long) {
        val rtt = got - sent
        if (rtt !in 0..5_000L || got < (trips.lastOrNull()?.at ?: 0L)) return
        expire(got)
        // Older, slower samples can never be the best again. Keep faster
        // samples until they age out, then use the next fastest directly.
        while (trips.isNotEmpty() && trips.last().rtt >= rtt) trips.removeLast()
        trips.addLast(Trip(got, rtt, home - (sent + rtt / 2)))
        offset = trips.first().offset
    }

    fun event(home: Long, got: Long) {
        expire(got)
        if (trips.isNotEmpty()) return
        val lower = home - got
        if (!fresh(eventAt, got) || lower > offset) {
            offset = lower
            eventAt = got
        }
    }
}
