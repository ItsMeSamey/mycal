package app.itsmesamey.mycal

import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Month-origin and post-cancellation mounted viewport regressions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],qualifiers="en-rUS-w390dp-h844dp-xhdpi")
class CalendarMonthOriginTest {
    private fun View.touch(action:Int,positions:List<Int>,y:Int=300,time:Long=50) {
        val props=Array(positions.size) { index -> MotionEvent.PointerProperties().apply {
            id=index; toolType=MotionEvent.TOOL_TYPE_FINGER
        } }
        val coords=Array(positions.size) { index -> MotionEvent.PointerCoords().apply {
            x=positions[index].toFloat(); this.y=y.toFloat()
        } }
        val index=if(action==MotionEvent.ACTION_POINTER_DOWN || action==MotionEvent.ACTION_POINTER_UP)
            positions.lastIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT else 0
        val event=MotionEvent.obtain(0,time,action or index,positions.size,props,coords,
            0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
        try { assertTrue(dispatchTouchEvent(event)) } finally {event.recycle()}
    }
    private fun View.layoutPhone() {
        measure(View.MeasureSpec.makeMeasureSpec(780,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1688,View.MeasureSpec.EXACTLY))
        layout(0,0,780,1688)
    }

    @Test fun monthOriginReversalKeepsSelectedDateAndOriginalInputOwner() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val original=LocalDate.of(2028,12,29)
            a.date=original
            a.weekly=false
            a.weekWidth=3f
            a.render()
            val decor=a.window.decorView
            val host=a.requireViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            decor.layoutPhone()
            host.touch(MotionEvent.ACTION_DOWN,listOf(280))
            host.touch(MotionEvent.ACTION_POINTER_DOWN,listOf(280,480))
            host.touch(MotionEvent.ACTION_MOVE,listOf(250,550),time=90)
            decor.layoutPhone()
            assertTrue(a.weekly)
            assertEquals(original,a.date)
            host.touch(MotionEvent.ACTION_MOVE,listOf(110,650),time=130)
            decor.layoutPhone()
            val anchor=requireNotNull(a.horizontalGestureAnchor)
            assertTrue(anchor in 0f..7f)
            host.touch(MotionEvent.ACTION_MOVE,listOf(340,500),time=170)
            decor.layoutPhone()
            assertFalse(a.weekly)
            assertEquals(anchor,requireNotNull(a.horizontalGestureAnchor),.001f)
            host.touch(MotionEvent.ACTION_MOVE,listOf(120,640),time=210)
            decor.layoutPhone()
            assertTrue(a.weekly)
            assertEquals(anchor,requireNotNull(a.horizontalGestureAnchor),.001f)
            host.touch(MotionEvent.ACTION_CANCEL,listOf(380),time=240)
            decor.layoutPhone()
            assertFalse(a.weekly)
            assertEquals(3f,a.weekWidth,.001f)
            assertEquals(original,a.date)
            assertNull(a.horizontalGestureAnchor)
            assertSame(host,a.requireViewById<ViewGroup>(android.R.id.content).getChildAt(0))
        }
    }

    @Test fun aNewVerticalScrollAfterInterruptedPinchIsNotOverwrittenByOldPost() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            a.date=LocalDate.of(2028,9,13)
            a.weekly=true
            a.weekWidth=2f
            a.weekOffset=300
            a.render()
            val decor=a.window.decorView
            val host=a.requireViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            decor.layoutPhone()
            fun vertical()=decor.findViewWithTag<ScrollView>("Week scroll")
            val originalY=vertical().scrollY
            host.touch(MotionEvent.ACTION_DOWN,listOf(100))
            host.touch(MotionEvent.ACTION_POINTER_DOWN,listOf(100,500))
            host.touch(MotionEvent.ACTION_MOVE,listOf(240,360),time=90)
            assertFalse(a.weekly)
            host.touch(MotionEvent.ACTION_CANCEL,listOf(300),time=100)
            decor.layoutPhone()
            val scroll=vertical()
            assertEquals(originalY,scroll.scrollY)
            // This is the subsequent actual mounted viewport action, before any
            // delayed restoration runnable has been drained from the UI looper.
            val wanted=originalY+120
            scroll.scrollTo(0,wanted)
            assertEquals(wanted,scroll.scrollY)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertSame(scroll,vertical())
            assertEquals("An old queued viewport restoration must not override a newer action",wanted,scroll.scrollY)
            assertSame(host,a.requireViewById<ViewGroup>(android.R.id.content).getChildAt(0))
        }
    }
}
