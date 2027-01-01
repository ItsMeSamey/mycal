package app.itsmesamey.mycal

import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import smallthingz.ui.components.NativeDurationWheelView
import smallthingz.ui.components.NativeSegmentedChoice
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS-w320dp-h640dp-xhdpi")
class TimeControlTest {
    private fun checkTime(format: String, time: String, test: (View, List<ZonedDateTime>) -> Unit) {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a = controller.get()
            Settings.System.putString(a.contentResolver, Settings.System.TIME_12_24, format)
            val saved = mutableListOf<ZonedDateTime>()
            val control = a.timeControl(ZonedDateTime.parse(time)) { saved.add(it) }
            a.ui.install(a.ui.group(control))
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
            test(control, saved)
        }
    }

    @Test fun midnightAndNoonUseTwelve() = checkTime("12", "2028-03-01T00:15Z") { view, saved ->
        val hour = view.findViewWithTag<NativeDurationWheelView>("Hour")
        assertEquals("Hour, 12", hour.contentDescription)
        val period = view.findViewWithTag<NativeSegmentedChoice>("Period")
        val am = period.choiceView("0")!!
        val pm = period.choiceView("1")!!
        assertEquals(am.left, pm.left)
        assertEquals(am.bottom, pm.top)
        assertTrue(am.height > 0 && pm.height > 0)
        assertEquals("0", period.selectedId)
        assertTrue(period.choiceView("1")!!.performClick())
        assertEquals("1", period.selectedId)
        assertTrue(saved.isEmpty())
        assertTrue(view.findViewWithTag<View>("Done").performClick())
        assertEquals(ZonedDateTime.parse("2028-03-01T12:15Z"), saved.single())
    }

    @Test fun autumnOverlapPreservesLaterOffset() =
        checkTime("12", "2026-11-01T01:10-05:00[America/New_York]") { view, saved ->
            val minute = view.findViewWithTag<NativeDurationWheelView>("Minute")
            minute.onDurationChanged!!(40 * 60)
            assertTrue(view.findViewWithTag<View>("Done").performClick())
            assertEquals(ZonedDateTime.parse("2026-11-01T01:40-05:00[America/New_York]"), saved.single())
        }

    @Test fun fullDayNoKeyboardAndOnlyDoneCommits() = checkTime("24", "2028-03-01T00:00Z") { view, saved ->
        assertNull(view.findViewWithTag<View>("Period"))
        val done = view.findViewWithTag<View>("Done")
        val hour = view.findViewWithTag<NativeDurationWheelView>("Hour")
        val minute = view.findViewWithTag<NativeDurationWheelView>("Minute")
        assertFalse(hour.onCheckIsTextEditor())
        assertFalse(minute.onCheckIsTextEditor())
        assertTrue(hour.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null))
        minute.onInteractionStart!!()
        minute.onDurationChanged!!(59 * 60)
        assertFalse(done.isEnabled)
        assertTrue(saved.isEmpty())
        minute.onInteractionEnd!!()
        assertTrue(done.performClick())
        assertEquals(ZonedDateTime.parse("2028-03-01T23:59Z"), saved.single())
    }

    @Test fun skipMissingLocalHour() = checkTime("24", "2026-03-08T01:30-05:00[America/New_York]") { view, saved ->
        val hour = view.findViewWithTag<NativeDurationWheelView>("Hour")
        val done = view.findViewWithTag<View>("Done")
        hour.onDurationChanged!!(2 * 3600)
        assertFalse(done.isEnabled)
        hour.onDurationChanged!!(3 * 3600)
        assertTrue(done.performClick())
        assertEquals(ZonedDateTime.parse("2026-03-08T03:30-04:00[America/New_York]"), saved.single())
    }
}
