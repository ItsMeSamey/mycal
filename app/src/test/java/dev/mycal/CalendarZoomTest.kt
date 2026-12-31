package dev.mycal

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
    private fun View.touch(action: Int, vararg positions: Int) {
        val properties = Array(positions.size) { i -> MotionEvent.PointerProperties().apply {
            id=i
            toolType=TOOL_TYPE_FINGER
        } }
        val coords = Array(positions.size) { i -> MotionEvent.PointerCoords().apply {
            x=positions[i].toFloat()
            y=200f
        } }
        val index = if (action == ACTION_POINTER_DOWN || action == ACTION_POINTER_UP)
            positions.lastIndex shl ACTION_POINTER_INDEX_SHIFT else 0
        val event = MotionEvent.obtain(0,10,action or index,positions.size,properties,coords,
            0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
        try { assertTrue(dispatchTouchEvent(event)) } finally { event.recycle() }
    }

    @Test fun inwardThenOutwardKeepsDateAndSwitchesOncePerGesture() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val date=LocalDate.of(2028,2,29)
            a.date=date
            a.weekly=false
            a.render()
            fun host() = a.requireViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0)!!
            host().apply {
                touch(ACTION_DOWN,100)
                touch(ACTION_POINTER_DOWN,100,500)
                touch(ACTION_MOVE,115,485)
                assertFalse(a.weekly)
                touch(ACTION_MOVE,200,400)
                assertTrue(a.weekly)
                touch(ACTION_MOVE,50,550)
                touch(ACTION_POINTER_UP,50,550)
                touch(ACTION_UP,50)
            }
            assertTrue(a.weekly)
            assertEquals(date,a.date)
            host().apply {
                touch(ACTION_DOWN,220)
                touch(ACTION_POINTER_DOWN,220,380)
                touch(ACTION_MOVE,100,500)
                touch(ACTION_POINTER_UP,100,500)
                touch(ACTION_UP,100)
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
}
