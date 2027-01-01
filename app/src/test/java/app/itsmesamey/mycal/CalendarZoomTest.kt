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
import java.time.temporal.WeekFields
import kotlin.math.roundToInt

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

    @Test fun sameGestureZoomsFromDayToWeekToMonthAndReverses() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val date=LocalDate.of(2028,2,29)
            a.date=date
            a.weekly=true
            a.weekWidth=4f
            a.render()
            val root=a.window.decorView
            val host=a.requireViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0)!!
            fun layout() {
                root.measure(View.MeasureSpec.makeMeasureSpec(780,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1688,View.MeasureSpec.EXACTLY))
                root.layout(0,0,780,1688)
            }
            layout()
            val grid=root.findViewWithTag<View>("Week grid")
            val viewport=root.findViewWithTag<View>("Week horizontal scroll")
            assertTrue(grid.width>viewport.width)
            host.touch(ACTION_DOWN,100)
            host.touch(ACTION_POINTER_DOWN,100,580)
            host.touch(ACTION_MOVE,280,400) // 4x wider -> exactly seven visible
            layout()
            assertTrue(a.weekly)
            assertSame(grid,root.findViewWithTag<View>("Week grid"))
            assertEquals(viewport.width,grid.width)
            host.touch(ACTION_MOVE,290,390)
            assertTrue(a.weekly)
            val pager=root.findViewWithTag<android.view.ViewGroup>("Calendar pager")
            val active=pager.getChildAt(0)
            assertTrue(active.translationY>0f) // the next actual page arrives under the fingers
            host.touch(ACTION_MOVE,305,375)
            layout()
            assertFalse(a.weekly)
            assertSame(host,a.requireViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0))
            host.touch(ACTION_MOVE,270,410)
            layout()
            assertTrue(a.weekly)
            host.touch(ACTION_POINTER_UP,270,410)
            host.touch(ACTION_UP,270)
            assertEquals(date,a.date)
            assertTrue(a.weekly)
        }
    }

    @Test fun movingOffCenterPinchKeepsLogicalDayAcrossModesAndCancelRestoresBothAxes() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val date=LocalDate.of(2028,9,13)
            a.date=date
            a.weekly=true
            a.weekWidth=4f
            a.weekOffset=300
            a.render()
            val decor=a.window.decorView
            val host=a.requireViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0)!!
            fun layout() {
                decor.measure(View.MeasureSpec.makeMeasureSpec(780,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1688,View.MeasureSpec.EXACTLY))
                decor.layout(0,0,780,1688)
            }
            layout()
            fun timeline()=decor.findViewWithTag<android.widget.HorizontalScrollView>("Week horizontal scroll")
            fun vertical()=decor.findViewWithTag<android.widget.ScrollView>("Week scroll")
            fun left(v:View)=IntArray(2).apply {v.getLocationInWindow(this)}[0]
            val selected=date.dayOfWeek.value.let {
                Math.floorMod(it-WeekFields.of(a.resources.configuration.locales[0]).firstDayOfWeek.value,7)
            }
            val logical=selected+1.25f // intentionally not the selected/current date
            val gutter=(timeline().getChildAt(0) as android.view.ViewGroup).getChildAt(0).width
            val viewport=timeline().width
            val local=viewport*.48f
            val initialFocus=(left(timeline())-left(host)+local).roundToInt()
            timeline().scrollTo((WeekAxis.toX(logical,selected,viewport,gutter,4f)-local).roundToInt(),0)
            val initialX=timeline().scrollX
            val initialY=vertical().scrollY
            fun span(action:Int,focus:Int,width:Int) {
                host.touch(action,focus-width/2,focus+width/2)
            }
            fun logicalAt(focus:Int):Float {
                val view=timeline()
                val x=focus+left(host)-left(view)
                return WeekAxis.toDay(view.scrollX+x.toFloat(),selected,view.width,gutter,a.weekWidth)
            }
            host.touch(ACTION_DOWN,initialFocus-200)
            span(ACTION_POINTER_DOWN,initialFocus,400)
            span(ACTION_MOVE,initialFocus+25,300)
            layout()
            assertEquals(logical,requireNotNull(a.horizontalGestureAnchor),.02f)
            assertEquals(logical,logicalAt(initialFocus+25),.02f)
            span(ACTION_MOVE,initialFocus+40,100)
            layout()
            assertEquals(1f,a.weekWidth,.001f)
            assertTrue(a.weekly)
            assertEquals(logical,requireNotNull(a.horizontalGestureAnchor),.02f)
            span(ACTION_MOVE,initialFocus+40,65)
            layout()
            assertFalse(a.weekly)
            assertSame(host,a.requireViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0))
            span(ACTION_MOVE,initialFocus-20,350)
            layout()
            assertTrue(a.weekly)
            assertEquals(logical,requireNotNull(a.horizontalGestureAnchor),.02f)
            assertEquals(logical,logicalAt(initialFocus-20),.02f)
            host.touch(ACTION_CANCEL,initialFocus)
            layout()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(a.weekly)
            assertEquals(date,a.date)
            assertEquals(4f,a.weekWidth,.001f)
            assertEquals(initialX,timeline().scrollX)
            assertEquals(initialY,vertical().scrollY)
            assertNull(a.horizontalGestureAnchor)
            assertSame(host,a.requireViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0))
        }
    }

    @Test fun cancellingHorizontalPinchRestoresDateZoomAndMode() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            a.weekly=true
            a.weekWidth=2f
            val date=a.date
            a.render()
            val host=a.requireViewById<android.widget.FrameLayout>(android.R.id.content).getChildAt(0)!!
            host.touch(ACTION_DOWN,100)
            host.touch(ACTION_POINTER_DOWN,100,500)
            host.touch(ACTION_MOVE,240,360)
            assertFalse(a.weekly)
            host.touch(ACTION_CANCEL,240)
            assertTrue(a.weekly)
            assertEquals(2f,a.weekWidth,.001f)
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
            host.touch(ACTION_MOVE,20,620,y1=700)
            assertTrue(a.weekly)
        }
    }
}
