package app.itsmesamey.mycal

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Duration

/** Real Android View dispatch and retained geometry; independent of calendar data and sync. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],manifest=Config.NONE,qualifiers="en-rUS-w390dp-h780dp-xhdpi")
class CalendarPagerTest {
    private fun CalendarPager.layoutPage() {
        measure(View.MeasureSpec.makeMeasureSpec(780,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1000,View.MeasureSpec.EXACTLY))
        layout(0,0,780,1000)
    }
    private fun CalendarPager.touch(action:Int,x:Float,y:Float=200f,t:Long=0) {
        val event=MotionEvent.obtain(0,t,action,x,y,0)
        try { assertTrue(dispatchTouchEvent(event)) } finally {event.recycle()}
    }
    private fun settle()=Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350))

    @Test fun followsFingerReversesAndCommitsExactlyOnce() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val a=c.get()
            val built=mutableListOf<Int>()
            val committed=mutableListOf<Int>()
            lateinit var pager:CalendarPager
            pager=CalendarPager(a,{ delta -> built.add(delta); View(a) },{ delta ->
                committed.add(delta)
                pager.setPage(View(a))
            })
            a.setContentView(pager)
            val current=View(a)
            pager.setPage(current)
            pager.layoutPage()
            pager.touch(MotionEvent.ACTION_DOWN,650f)
            pager.touch(MotionEvent.ACTION_MOVE,450f,t=60)
            assertEquals(-200f,current.translationX,.01f)
            assertEquals(1,built.size)
            assertEquals(580f,pager.getChildAt(1).translationX,.01f)
            assertTrue(committed.isEmpty())
            pager.touch(MotionEvent.ACTION_MOVE,520f,t=90)
            assertEquals(-130f,current.translationX,.01f)
            assertEquals(1,built.size)
            pager.touch(MotionEvent.ACTION_MOVE,170f,t=200)
            pager.touch(MotionEvent.ACTION_UP,170f,t=210)
            settle()
            assertEquals(listOf(1),committed)
            assertEquals(1,pager.childCount)
            assertEquals(0f,pager.getChildAt(0).translationX,.01f)
        }
    }

    @Test fun cancellationAndRtlStayOnActualPage() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val a=c.get()
            a.applicationInfo.flags=a.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            val committed=mutableListOf<Int>()
            val built=mutableListOf<Int>()
            val pager=CalendarPager(a,{ delta -> built.add(delta); View(a) },{ committed.add(it) })
            a.setContentView(pager)
            pager.layoutDirection=View.LAYOUT_DIRECTION_RTL
            val current=View(a)
            pager.setPage(current)
            pager.layoutPage()
            assertEquals(View.LAYOUT_DIRECTION_RTL,pager.layoutDirection)
            pager.touch(MotionEvent.ACTION_DOWN,150f)
            pager.touch(MotionEvent.ACTION_MOVE,600f,t=60)
            assertEquals(listOf(1),built)
            assertEquals(450f,current.translationX,.01f)
            pager.touch(MotionEvent.ACTION_CANCEL,600f,t=70)
            assertEquals(0f,current.translationX,.01f)
            assertEquals(1,pager.childCount)
            assertTrue(committed.isEmpty())
        }
    }

    @Test fun panningZoomedWeekDoesNotStartANeighborUntilBoundary() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val a=c.get()
            val built=mutableListOf<Int>()
            val pager=CalendarPager(a,{ delta -> built.add(delta); View(a) },{})
            val scroll=WeekHorizontalScroll(a,View(a).apply { minimumHeight=1000 }) { 1560 }
            a.setContentView(pager)
            pager.setPage(scroll)
            pager.layoutPage()
            scroll.scrollTo(200,0)
            assertTrue(scroll.canScrollHorizontally(1))
            pager.touch(MotionEvent.ACTION_DOWN,600f)
            pager.touch(MotionEvent.ACTION_MOVE,420f,t=60)
            assertEquals(0f,scroll.translationX,.01f)
            assertTrue(built.isEmpty())
            pager.touch(MotionEvent.ACTION_CANCEL,420f,t=70)
            scroll.scrollTo(1560,0)
            assertFalse(scroll.canScrollHorizontally(1))
            pager.touch(MotionEvent.ACTION_DOWN,600f)
            pager.touch(MotionEvent.ACTION_MOVE,420f,t=80)
            assertEquals(-180f,scroll.translationX,.01f)
            assertEquals(listOf(1),built)
            pager.touch(MotionEvent.ACTION_CANCEL,420f,t=90)
        }
    }

    @Test fun linkedWeekWidthMeasuresExactlyAndKeepsRailPinned() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val a=c.get()
            var zoom=WeekAxis.Default
            val headerRail=View(a)
            val timeRail=View(a)
            fun content(rail:View)=LinearLayout(a).apply {
                addView(rail,LinearLayout.LayoutParams(72,80))
                repeat(7) { addView(View(a),LinearLayout.LayoutParams(0,80,1f)) }
            }
            val names=content(headerRail)
            val grid=content(timeRail)
            val header=WeekHorizontalScroll(a,names) { WeekAxis.width(it,72,zoom) }
            val timeline=WeekHorizontalScroll(a,grid) { WeekAxis.width(it,72,zoom) }
            val host=LinearLayout(a).apply {
                orientation=LinearLayout.VERTICAL
                addView(header,-1,80)
                addView(timeline,-1,80)
            }
            a.setContentView(host)
            val link=WeekScrollLink(header,timeline,headerRail,timeRail,grid){}
            fun layout() {
                host.measure(View.MeasureSpec.makeMeasureSpec(780,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(300,View.MeasureSpec.EXACTLY))
                host.layout(0,0,780,300)
            }
            layout()
            assertEquals(780,names.width)
            assertEquals(780,grid.width)
            assertFalse(timeline.canScrollHorizontally(1))
            zoom=8f
            header.requestLayout()
            timeline.requestLayout()
            layout()
            assertEquals(WeekAxis.width(780,72,8f),grid.width)
            assertEquals(grid.width,names.width)
            link.position(300)
            assertEquals(300,header.scrollX)
            assertEquals(300,timeline.scrollX)
            assertEquals(300f,timeRail.translationX,.01f)
            assertEquals(300f,headerRail.translationX,.01f)
            timeline.scrollTo(650,0)
            assertEquals(650,header.scrollX)
            assertEquals(650f,timeRail.translationX,.01f)
            header.scrollTo(400,0)
            assertEquals(400,timeline.scrollX)
            assertEquals(400f,headerRail.translationX,.01f)
        }
    }

    @Test fun verticalRestoreNeverOverwritesNewerScrollOrInputGeneration() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val a=c.get()
            val content=View(a).apply {minimumHeight=2800}
            val scroll=ScrollView(a).apply {addView(content,-1,-2)}
            a.setContentView(scroll)
            fun layout() {
                scroll.measure(View.MeasureSpec.makeMeasureSpec(780,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1000,View.MeasureSpec.EXACTLY))
                scroll.layout(0,0,780,1000)
            }
            layout()
            var current=true
            restoreWeekVertical(scroll,300){current}
            assertEquals(300,scroll.scrollY)
            scroll.scrollTo(0,420)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(420,scroll.scrollY)
            // An actual short pre-layout viewport clamps the requested position.
            fun shortViewport() {content.minimumHeight=1000;content.requestLayout();layout()}
            fun tallViewport() {content.minimumHeight=2800;content.requestLayout();layout()}
            shortViewport()
            restoreWeekVertical(scroll,500){current}
            assertEquals(0,scroll.scrollY)
            tallViewport()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(500,scroll.scrollY)
            shortViewport()
            restoreWeekVertical(scroll,500){current}
            tallViewport()
            scroll.scrollTo(0,180)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(180,scroll.scrollY)
            shortViewport()
            restoreWeekVertical(scroll,500){current}
            tallViewport()
            current=false // a new input generation invalidates the pending restore
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0,scroll.scrollY)
        }
    }

    @Test fun promotionKeepsTheDestinationMountedAndReportsOneMotion() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val a=c.get()
            var oldReleases=0
            var newReleases=0
            var activates=0
            val changes=mutableListOf<Boolean>()
            val destination=CalendarPage(a){newReleases++}.apply { onActivate={activates++} }
            lateinit var pager:CalendarPager
            pager=CalendarPager(a,{destination},{ _ ->
                assertSame(destination,pager.promoteNeighbor())
                destination.activate()
            },{ active -> changes.add(active) })
            a.setContentView(pager)
            pager.setPage(CalendarPage(a){oldReleases++})
            pager.layoutPage()
            pager.touch(MotionEvent.ACTION_DOWN,680f)
            pager.touch(MotionEvent.ACTION_MOVE,440f,t=80)
            assertSame(destination,pager.getChildAt(1))
            assertFalse(destination.active)
            pager.touch(MotionEvent.ACTION_UP,100f,t=150)
            settle()
            assertSame(destination,pager.getChildAt(0))
            assertTrue(destination.active)
            assertEquals(1,activates)
            assertEquals(1,oldReleases)
            assertEquals(0,newReleases)
            assertEquals(listOf(true,false),changes)
        }
    }

    @Test fun modePreviewUsesActualPageGeometryAndReleasesOnce() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val a=c.get()
            val pager=CalendarPager(a,{View(a)},{})
            a.setContentView(pager)
            var released=0
            val current=CalendarPage(a){}
            pager.setPage(current)
            pager.layoutPage()
            pager.previewMode(false,.4f) { CalendarPage(a){released++} }
            val next=pager.getChildAt(1)
            assertEquals(400f,current.translationY,.01f)
            assertEquals(-600f,next.translationY,.01f)
            assertEquals(1f,current.alpha,.01f)
            assertEquals(1f,next.alpha,.01f)
            pager.previewMode(false,.6f) { error("Should not recreate the same preview") }
            assertSame(next,pager.getChildAt(1))
            pager.cancelModePreview()
            settle()
            assertEquals(1,released)
            assertEquals(0f,current.translationY,.01f)
            assertEquals(1,pager.childCount)
        }
    }
}
