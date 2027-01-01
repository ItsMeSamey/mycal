package app.itsmesamey.mycal

import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],qualifiers="en-rUS-w390dp-h844dp-xhdpi")
class WeekZoomTest {
    @Test fun zoomKeepsFocusAndReflowsShortEventsWithSlots() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val root=a.window.decorView
            a.date=LocalDate.of(2028,9,13)
            a.weekly=true
            a.weekScale=1f
            val start=a.date.begin()+9*3600000L
            val first=Event(title="One",start=start,end=start+600000)
            val next=Event(title="Two",start=first.end,end=first.end+600000)
            a.store.save(first)
            a.store.save(next)
            a.render()
            fun layout() {
                root.measure(MeasureSpec.makeMeasureSpec(780,MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(1688,MeasureSpec.EXACTLY))
                root.layout(0,0,780,1688)
            }
            layout()
            fun find(tag:String)=requireNotNull(root.findViewWithTag<View>(tag))
            val scroll=find("Week scroll")
            val grid=find("Week grid") as ViewGroup
            val rail=grid.getChildAt(0) as ViewGroup
            val slot=find("Slot ${a.date} 9")
            val original=slot.height
            val label=find(first.id)
            assertTrue(label.right<=find(next.id).left)
            val host=a.requireViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            fun top(view:View)=IntArray(2).apply { view.getLocationInWindow(this) }[1]
            val focus=scroll.height*.37f
            val y=top(scroll)-top(host)+focus
            fun focusHour()=(scroll.scrollY+focus)/slot.height
            val before=focusHour()
            // Two samples can land in a single frame.
            a.scaleCalendar(1.25f,y)
            a.scaleCalendar(1.6f,y)
            layout()
            assertSame(grid,find("Week grid"))
            assertEquals(2*original,slot.height)
            assertEquals(24*slot.height,grid.height)
            assertEquals(before,focusHour(),.01f)
            assertEquals(9*slot.height,slot.top)
            assertEquals(slot.top,rail.getChildAt(9).top)
            assertEquals(slot.top+a.dp(1),label.top)
            assertEquals(slot.width-2*a.dp(1),label.width)
            assertTrue(label.bottom<=find(next.id).top)
            assertEquals(scroll.scrollY,a.weekOffset)
            a.scaleCalendar(.5f,y)
            layout()
            assertEquals(original,slot.height)
            assertEquals(before,focusHour(),.01f)
            assertTrue(label.right<=find(next.id).left)
            assertTrue(slot.performClick())
            assertEquals(start,a.draft!!.start)
        }
    }
}
