package app.itsmesamey.mycal

import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

data class Event(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val start: Long,
    val end: Long,
    val reminder: Int = 10,
    val color: Int = 0,
    val notes: String = "",
    val updated: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
    val repeat: String? = null,
    val until: String? = null
) : java.io.Serializable {
    internal val due get() = start - reminder * 60_000L

    internal fun json() = JSONObject().put("id", id).put("title", title)
        .put("start", start).put("end", end).put("reminder", reminder)
        .put("color", color).put("notes", notes).put("updated", updated)
        .put("deleted", deleted).apply {
            if (repeat != null) put("repeat", repeat)
            if (until != null) put("until", until)
        }.toString()
}

internal data class Version(val name: String, val event: Event) : Comparable<Version> {
    override fun compareTo(other: Version) =
        compareValuesBy(this, other, { it.event.updated }, { it.name })
}

private const val UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
internal val filename = Regex("($UUID_PATTERN)_([0-9]{1,15})_${UUID_PATTERN}\\.mycal")

internal fun parseVersion(name: String, raw: String): Version? {
    val match = filename.matchEntire(name) ?: return null
    if (raw.length > 32768) return null
    return runCatching {
        val json = JSONObject(raw)
        fun number(key: String): Long = when (val n = json.get(key)) {
            is Int -> n.toLong()
            is Long -> n
            else -> error(key)
        }
        val repeat = if (json.has("repeat")) json.get("repeat") as String else null
        val until = if (json.has("until")) json.get("until") as String else null
        require(json.length() == 9 + listOfNotNull(repeat, until).size)
        require(repeat == null || repeat in frequencies)
        if (until != null) {
            require(repeat != null && until.length == 10)
            require(LocalDate.parse(until).year in 1..9999)
        }
        val event = Event(json.get("id") as String, json.get("title") as String,
            number("start"), number("end"), Math.toIntExact(number("reminder")),
            Math.toIntExact(number("color")), json.get("notes") as String,
            number("updated"), json.get("deleted") as Boolean, repeat, until)
        with(event) {
            require(id == match.groupValues[1] && updated.toString() == match.groupValues[2])
            require(start in -62135596800000L until end && end <= 253402300799999L)
            require(updated in 0..253402300799999L && reminder in -1..10080 && color in 0..4)
            require((deleted || title.isNotBlank()) && title.codePointCount(0, title.length) <= 160)
            require(notes.codePointCount(0, notes.length) <= 4096)
        }
        Version(name, event)
    }.getOrNull()
}

internal fun currentVersions(snapshot: Map<String, *>): Map<String, String> = buildMap {
    for ((key, value) in snapshot) {
        if (!key.startsWith("head:")) continue
        val name = value as String
        val raw = snapshot.getValue(name) as String
        check(parseVersion(name, raw)?.event?.id == key.removePrefix("head:"))
        put(name, raw)
    }
}
