package app.itsmesamey.mycal

import android.view.MotionEvent
import android.view.MotionEvent.*
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],qualifiers="en-rUS-w390dp-h844dp-xhdpi")
class CalendarZoomTest {
    private fun View.touch(action: Int, vararg positions: Int, y0: Int=200, y1: Int=200) {
        val properties = Array(positions.size) { i -> MotionEvent.PointerProperties().apply {
            id=i
            toolType=TOOL_TYPE_FINGER
        } }
        val coords = Array(positions.size) { i -> MotionEvent.PointerCoords().apply {
            x=positions[i].toFloat()
            y=if(i==0) y0.toFloat() else y1.toFloat()
        } }
        val index = if (action == ACTION_POINTER_DOWN || action == ACTION_POINTER_UP)
            positions.lastIndex shl ACTION_POINTER_INDEX_SHIFT else 0
        val event = MotionEvent.obtain(0,10,action or index,positions.size,properties,coords,
            0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
        try { assertTrue(dispatchTouchEvent(event)) } finally { event.recycle() }
    }

    @Test fun outwardThenInwardKeepsDateAndSwitchesOncePerGesture() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val date=LocalDate.of(2028,2,29)
            a.date=date
            a.weekly=false
            a.render()
            assertNull(a.window.decorView.findViewWithTag<View>("Week"))
            fun host() = a.requireViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0)!!
            host().apply {
                touch(ACTION_DOWN,220)
                touch(ACTION_POINTER_DOWN,220,380)
                touch(ACTION_MOVE,210,390)
                assertFalse(a.weekly)
                touch(ACTION_MOVE,100,500)
                assertTrue(a.weekly)
                touch(ACTION_MOVE,240,360)
                touch(ACTION_POINTER_UP,240,360)
                touch(ACTION_UP,240)
            }
            assertTrue(a.weekly)
            assertEquals(date,a.date)
            assertNull(a.window.decorView.findViewWithTag<View>("Month"))
            host().apply {
                touch(ACTION_DOWN,100)
                touch(ACTION_POINTER_DOWN,100,500)
                touch(ACTION_MOVE,220,380)
                touch(ACTION_POINTER_UP,220,380)
                touch(ACTION_UP,220)
            }
            assertFalse(a.weekly)
            assertEquals(date,a.date)
        }
    }

    @Test fun cancelsDragOnceThenForwardsSingleFingerGestures() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val received=mutableListOf<Int>()
            val host=a.zoomHost()
            host.addView(View(a).apply {
                setOnTouchListener { _, event ->
                    received.add(event.actionMasked)
                    parent.requestDisallowInterceptTouchEvent(true)
                    true
                }
            },-1,-1)
            val exact=View.MeasureSpec.makeMeasureSpec(780,View.MeasureSpec.EXACTLY)
            host.measure(exact,exact)
            host.layout(0,0,780,780)
            host.touch(ACTION_DOWN,100)
            host.touch(ACTION_MOVE,160)
            host.touch(ACTION_POINTER_DOWN,160,360)
            host.touch(ACTION_MOVE,175,375)
            host.touch(ACTION_POINTER_UP,175,375)
            host.touch(ACTION_UP,175)
            assertEquals(listOf(ACTION_DOWN,ACTION_MOVE,ACTION_CANCEL),received)
            assertFalse(a.weekly)
            received.clear()
            host.touch(ACTION_DOWN,110)
            host.touch(ACTION_UP,110)
            host.touch(ACTION_DOWN,110)
            host.touch(ACTION_MOVE,350)
            host.touch(ACTION_UP,360)
            assertEquals(listOf(ACTION_DOWN,ACTION_UP,ACTION_DOWN,ACTION_MOVE,ACTION_UP),received)
        }
    }

    @Test fun verticalPinchesResizeOnlyTheActiveViewAndPersist() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            for (week in listOf(false,true)) {
                if (a.weekly!=week) a.changeView(week)
                val date=a.date
                val host=a.requireViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0)!!
                fun scale() = if (week) a.weekScale else a.monthScale
                val other = if (week) a.monthScale else a.weekScale
                val initial = scale()
                host.touch(ACTION_DOWN,180,y0=400)
                host.touch(ACTION_POINTER_DOWN,180,420,y0=400,y1=800)
                host.touch(ACTION_MOVE,180,420,y0=399,y1=801)
                assertEquals(initial,scale(),.001f)
                host.touch(ACTION_MOVE,180,420,y0=370,y1=830)
                assertTrue(scale()>initial)
                // Horizontal movement during a vertical pinch must not switch views.
                val x = if (week) 260 else 600
                host.touch(ACTION_MOVE,180,x,y0=400,y1=800)
                assertEquals(initial,scale(),.01f)
                host.touch(ACTION_MOVE,180,x,y0=370,y1=830)
                host.touch(ACTION_POINTER_UP,180,x,y0=370,y1=830)
                host.touch(ACTION_UP,180,y0=370)
                assertEquals(week,a.weekly)
                assertEquals(date,a.date)
                assertEquals(other,if (week) a.monthScale else a.weekScale,.001f)
            }
        }
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            assertTrue(controller.get().monthScale>1f)
            assertTrue(controller.get().weekScale>1f)
        }
    }

    @Test fun horizontalPinchIgnoresVerticalDrift() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val host=a.zoomHost()
            val before=a.monthScale
            host.touch(ACTION_DOWN,100)
            host.touch(ACTION_POINTER_DOWN,100,500,y1=500)
            host.touch(ACTION_MOVE,80,520,y1=500)
            host.touch(ACTION_MOVE,80,520,y1=700)
            assertFalse(a.weekly)
            assertEquals(before,a.monthScale,.001f)
            host.touch(ACTION_MOVE,40,560,y1=700)
            assertTrue(a.weekly)
        }
    }
}
