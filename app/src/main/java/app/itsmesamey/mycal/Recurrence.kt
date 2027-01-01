package app.itsmesamey.mycal

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.PriorityQueue

internal val frequencies = linkedMapOf(
    "daily" to ChronoUnit.DAYS, "weekly" to ChronoUnit.WEEKS,
    "monthly" to ChronoUnit.MONTHS, "yearly" to ChronoUnit.YEARS
)
private const val MAX_MS = 253402300799999L
private val order = compareBy(Event::start, Event::title, Event::id)

// Seek by calendar period. Always calculate from the anchor, never a shifted DST occurrence.
internal fun Event.startsFrom(from: Long, zone: ZoneId = ZoneId.systemDefault()): Sequence<Event> = sequence {
    if (deleted || from > MAX_MS) return@sequence
    val unit = repeat?.let(frequencies::getValue)
    if (unit == null) {
        if (start >= from) yield(this@startsFrom)
        return@sequence
    }
    val first = Instant.ofEpochMilli(start).atZone(zone)
    val anchor = first.toLocalDate()
    val last = until?.let(LocalDate::parse)
    val seek = Instant.ofEpochMilli(maxOf(start, from)).atZone(zone).toLocalDate()
    var step = unit.between(anchor, seek).coerceAtLeast(0)
    val duration = end - start
    while (true) {
        val day = anchor.plus(step++, unit)
        if (day.year > 9999 || last != null && day > last) break
        // Skip invalid dates such as February 30 and non-leap February 29.
        if ((unit == ChronoUnit.MONTHS || unit == ChronoUnit.YEARS) && day.dayOfMonth != anchor.dayOfMonth) continue
        val dateTime = if (day == anchor) first else day.atTime(first.toLocalTime()).atZone(zone)
        if (dateTime.toLocalDate() != day) continue
        val at = dateTime.millis()
        if (at + duration > MAX_MS) break
        if (at >= from) yield(copy(start = at, end = at + duration))
    }
}

internal fun List<Event>.inWindow(from: Long, to: Long): List<Event> = flatMap { series ->
    series.startsFrom(from - (series.end - series.start) + 1).takeWhile { it.start < to }
}.sortedWith(order)

// Merge one pending instance per series, including sparse, distant future events.
internal fun List<Event>.upcoming(from: Long, limit: Int, ongoing: Boolean = true): List<Event> {
    data class Head(val item: Event, val rest: Iterator<Event>)
    val queue = PriorityQueue<Head> { a,b -> order.compare(a.item,b.item) }
    fun push(it: Iterator<Event>) {
        if (it.hasNext()) queue.add(Head(it.next(),it))
    }
    for (series in this) {
        val earliest = if (ongoing) from - (series.end - series.start) + 1 else from
        push(series.startsFrom(earliest).iterator())
    }
    return buildList {
        while (size < limit && queue.isNotEmpty()) {
            val head = queue.remove()
            add(head.item)
            push(head.rest)
        }
    }
}
