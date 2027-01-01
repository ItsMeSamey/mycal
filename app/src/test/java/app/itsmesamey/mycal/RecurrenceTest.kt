package app.itsmesamey.mycal

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.view.View
import android.widget.EditText
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],qualifiers="en-rUS-w390dp-h844dp-xhdpi")
class RecurrenceTest {
    private val zone=ZoneId.of("America/New_York")
    private fun series(day:String,frequency:String,hour:Int=9):Event {
        val ms=LocalDate.parse(day).atTime(hour,30).atZone(zone).millis()
        return Event(title="Standup",start=ms,end=ms+3600000,repeat=frequency)
    }
    private fun Event.days(n:Int)=startsFrom(start,zone).take(n).map {
        Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate().toString()
    }.toList()

    @Test fun skipsInvalidDatesAndRespectsInclusiveEnd() {
        val monthly=series("2028-01-31","monthly").copy(until="2028-05-31")
        assertEquals(listOf("2028-01-31","2028-03-31","2028-05-31"),monthly.days(10))
        val leap=series("2096-02-29","yearly")
        assertEquals(listOf("2096-02-29","2104-02-29","2108-02-29"),leap.days(3))
        val weekly=series("2028-01-31","weekly").copy(until="2028-02-07")
        assertEquals(listOf("2028-01-31","2028-02-07"),weekly.days(3))
    }

    @Test fun localTimeRecoversAfterSpringGapAndPreservesDuration() {
        val daily=series("2026-03-07","daily",2)
        val dates=daily.startsFrom(daily.start,zone).take(3).toList()
        assertEquals(listOf(2,3,2),dates.map { Instant.ofEpochMilli(it.start).atZone(zone).hour })
        assertTrue(dates.all { it.end-it.start==3600000L })
        val weekly=series("2026-10-25","weekly")
        val next=weekly.startsFrom(weekly.start+1,zone).first()
        assertEquals(169L*3600000,next.start-weekly.start)
    }

    @Test fun oldAndNewFilesRoundTripAndMalformedRulesAreRejected() {
        val event=series("2028-01-31","monthly")
        val name="${event.id}_${event.updated}_${event.id}.mycal"
        val old=event.copy(repeat=null)
        assertEquals(9,JSONObject(old.json()).length())
        for (e in listOf(old,event,event.copy(until="2028-05-31")))
            assertEquals(e,parseVersion(name,e.json())?.event)
        for (e in listOf(event.copy(repeat="hourly"),event.copy(until="2028-02-31"),old.copy(until="2029-01-01")))
            assertNull(parseVersion(name,e.json()))
        assertNull(parseVersion(name,JSONObject(old.json()).put("unknown",1).toString()))
    }

    @Test fun distantWindowIncludesOvernightAndExcludesBoundary() {
        val first=LocalDate.of(1900,1,1).begin()
        val event=Event(title="Night",start=first,end=first+7200000,repeat="daily")
        val day=LocalDate.of(9000,1,1)
        val entries=listOf(event).inWindow(day.begin()+3600000,day.plusDays(1).begin())
        assertEquals(1,entries.size)
        assertEquals(day,entries.single().start.local().toLocalDate())
        assertTrue(listOf(event).inWindow(day.begin()+7200000,day.plusDays(1).begin()).isEmpty())
    }

    @Test fun upcomingAndRemindersAdvanceAnOldSeries() {
        val app=RuntimeEnvironment.getApplication()
        val now=ZonedDateTime.now()
        val first=now.minusWeeks(8).plusMinutes(3).millis()
        val event=Event(title="Meeting",start=first,end=first+3600000,repeat="weekly")
        val store=EventStore(app)
        store.save(event)
        val occurrence=event.startsFrom(now.millis()).first()
        val future=event.startsFrom(occurrence.start+1).first()
        val alarms=shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        assertEquals(future.due,alarms.scheduledAlarms.single().triggerAtMs)
        val notices=app.getSystemService(NotificationManager::class.java)!!
        val notice=notices.activeNotifications.single { it.tag==event.id }
        assertEquals(occurrence.start,shadowOf(notice.notification.contentIntent).savedIntent.getLongExtra("occurrenceStart",0))
        notices.cancel(event.id,notice.id)
        store.reconcile()
        assertTrue(notices.activeNotifications.none { it.tag==event.id })
        val provider=Robolectric.buildContentProvider(CalendarProvider::class.java).create().get()
        provider.query(UPCOMING,null,null,null,null).use {
            assertTrue(it.moveToFirst())
            assertEquals(occurrence.start,it.getLong(it.getColumnIndexOrThrow("start")))
            assertTrue(it.moveToNext())
            assertEquals(future.start,it.getLong(it.getColumnIndexOrThrow("start")))
        }
        store.delete(event)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun editAndDeleteFromLaterOccurrenceKeepAnchor() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val day=LocalDate.of(2028,9,13)
            val first=day.minusWeeks(12).begin()+3600000
            val event=Event(title="Meeting",start=first,end=first+3600000,repeat="weekly")
            a.store.save(event)
            a.date=day
            a.render()
            fun tap(tag:String) { assertTrue(a.window.decorView.findViewWithTag<View>(tag).performClick()) }
            tap(event.id)
            assertEquals(first,a.draft!!.start)
            (a.window.decorView.findViewWithTag<View>("Title") as EditText).setText("Updated")
            tap("Save")
            assertEquals(day,a.date)
            assertEquals(first,a.store.events().single().start)
            a.changeView(true)
            tap(event.id)
            assertEquals(first,a.draft!!.start)
            tap("Cancel")
            controller.newIntent(Intent().putExtra("eventId",event.id).putExtra("occurrenceStart",day.begin()+3600000))
            assertEquals(day,a.date)
            assertEquals(first,a.draft!!.start)
            tap("Delete")
            assertTrue(a.store.events().isEmpty())
            tap("Undo")
            assertEquals("weekly",a.store.events().single().repeat)
        }
    }
}
