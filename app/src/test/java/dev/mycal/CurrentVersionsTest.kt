package dev.mycal

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class CurrentVersionsTest {
    @Test fun winningTombstoneSurvivesAndMismatchedHeadsFail() {
        val snapshot = mutableMapOf<String, String>()
        val event = Event(title = "Review", start = 10, end = 20)
        repeat(100) { i ->
            val name = "${event.id}_${i}_${UUID.randomUUID()}.mycal"
            snapshot[name] = event.copy(updated = i.toLong(), deleted = i == 99).json()
            snapshot["head:${event.id}"] = name
        }
        val head = snapshot.getValue("head:${event.id}")
        assertEquals(mapOf(head to snapshot.getValue(head)), currentVersions(snapshot))
        snapshot["head:${UUID.randomUUID()}"] = head
        assertThrows(IllegalStateException::class.java) { currentVersions(snapshot) }
    }
}
