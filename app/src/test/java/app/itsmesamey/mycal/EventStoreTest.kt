package app.itsmesamey.mycal

import android.app.AlarmManager
import android.app.NotificationManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EventStoreTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val store get() = EventStore(app)
    private val now = System.currentTimeMillis()
    private val event = Event(title = "Concert", start = now + 3600000, end = now + 7200000, notes = "Seat 3")
    private fun Event.name(n: Int) = "${id}_${updated}_00000000-0000-0000-0000-${n.toString().padStart(12, '0')}.mycal"

    @Test fun desktopExchange() {
        val dir=java.io.File("build/qt-exchange")
        val input=dir.listFiles()?.filter { it.extension=="mycal" }.orEmpty()
        org.junit.Assume.assumeTrue(input.isNotEmpty())
        store.importFiles(input.associate { it.name to it.readText() })
        val original=store.events().single()
        assertEquals("日本語",original.notes)
        assertEquals("weekly",original.repeat)
        assertEquals("2031-01-15",original.until)
        assertEquals(1900000000000L,original.start)
        assertEquals(2,original.color)
        assertTrue(original.title=="Café" || original.title=="Brunch")
        store.save(original.copy(title="Brunch",reminder=30))
        store.files().forEach { (name,json) -> dir.resolve(name).writeText(json) }
    }

    @Test fun latestWinsAcrossImportOrderAndTombstonesSurvive() {
        val deleted = event.copy(deleted = true)
        store.importFiles(mapOf(deleted.name(2) to deleted.json(), event.name(1) to event.json()))
        assertTrue(store.events().isEmpty())
        val stale = event.copy(updated = event.updated - 1)
        store.importFiles(mapOf(stale.name(3) to stale.json()))
        assertTrue(store.events().isEmpty())
        assertEquals(3, store.files().size)
        val restored = event.copy(updated = event.updated + 1)
        store.importFiles(mapOf(restored.name(0) to restored.json()))
        assertEquals(listOf(restored), store.events())
        store.delete(restored)
        assertTrue(store.events().isEmpty())
        assertEquals(5, store.files().size)
    }

    @Test fun invalidFilesAreIgnoredAndOldVersionsStayImmutable() {
        val invalid = listOf(event.copy(color = 5), event.copy(end = event.start),
            event.copy(reminder = -2), event.copy(reminder = 10081), event.copy(notes = "X".repeat(4097)),
            event.copy(title = "X".repeat(161)))
        store.importFiles(invalid.mapIndexed { i, e -> e.name(i) to e.json() }.toMap())
        store.importFiles(mapOf("../bad.mycal" to event.json(), event.name(0) to "{}",
            event.name(1) to event.copy(updated = event.updated + 1).json()))
        assertTrue(store.files().isEmpty())
        store.importFiles(mapOf(event.name(1) to event.json()))
        store.importFiles(mapOf(event.name(1) to event.copy(title = "Overwrite").json()))
        assertEquals(event, store.events().single())
    }

    @Test fun providerReturnsOnlyOngoingAndFutureEventsWithoutNotes() {
        val provider = Robolectric.buildContentProvider(CalendarProvider::class.java).create().get()
        store.save(event)
        store.save(Event(title = "Past", start = now - 200000, end = now - 100000))
        store.save(Event(title = "Live", start = now - 10000, end = now + 200000, reminder = -1))
        provider.query(UPCOMING, null, null, null, null).use {
            assertEquals(2, it.count)
            assertEquals(-1, it.getColumnIndex("notes"))
            assertTrue(it.moveToFirst())
            assertEquals("Live", it.getString(it.getColumnIndexOrThrow("title")))
            assertTrue(it.moveToNext())
            assertEquals(event.id, it.getString(it.getColumnIndexOrThrow("id")))
            assertEquals(UPCOMING, it.notificationUri)
        }
        assertThrows(UnsupportedOperationException::class.java) { provider.delete(UPCOMING, null, null) }
        assertThrows(IllegalArgumentException::class.java) { provider.query(UPCOMING, arrayOf("notes"), null, null, null) }
    }

    @Test fun nextReminderReplacesDeletedEventAndRearmsAfterCancellation() {
        val manager = app.getSystemService(AlarmManager::class.java)!!
        val scheduler = shadowOf(manager)
        store.save(event)
        val early = event.copy(id = java.util.UUID.randomUUID().toString(), reminder = 20)
        store.save(early)
        assertEquals(early.due, scheduler.scheduledAlarms.single().triggerAtMs)
        store.delete(early)
        assertEquals(event.due, scheduler.scheduledAlarms.single().triggerAtMs)
        store.reconcile()
        assertEquals(event.due, scheduler.scheduledAlarms.single().triggerAtMs)
    }

    @Test fun dueReminderDeliveredOnlyOnceAndTargetsCorrectEvent() {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        val due = event.copy(start = now + 60000)
        store.save(due)
        val notice = manager.activeNotifications.single { it.tag == due.id }
        assertEquals(due.id, shadowOf(notice.notification.contentIntent).savedIntent.getStringExtra("eventId"))
        manager.cancel(due.id, notice.id)
        store.reconcile()
        assertTrue(manager.activeNotifications.none { it.tag == due.id })
    }
}
