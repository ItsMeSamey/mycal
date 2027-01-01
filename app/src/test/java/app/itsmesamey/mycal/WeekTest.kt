package app.itsmesamey.mycal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.MotionEvent
import android.view.View.MeasureSpec
import android.widget.EditText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],qualifiers="en-rUS-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WeekTest {
    @Test fun nowMarkerIsClippedToCurrentDayAndTracksZoom() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            a.weekly=true
            a.date=LocalDate.now()
            a.render()
            val root=a.window.decorView
            val table=root.findViewWithTag<android.view.ViewGroup>("Week grid")
            assertSame(table,a.nowColumn)
            fun checkMarker() {
                root.measure(MeasureSpec.makeMeasureSpec(780,MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(1688,MeasureSpec.EXACTLY))
                root.layout(0,0,780,1688)
                val now=java.time.LocalTime.now()
                val y=((now.hour*60+now.minute)*table.height)/1440
                val image=Bitmap.createBitmap(table.width,table.height,Bitmap.Config.ARGB_8888)
                table.foreground!!.draw(Canvas(image))
                val gutter=table.getChildAt(0).width
                val day=table.findViewWithTag<View>("Slot ${a.date} 0").parent as View
                assertEquals(a.ui.colors.error,image.getPixel(day.right-1,y))
                val other=if(day.left>gutter) day.left-1 else day.right+1
                assertEquals(0,android.graphics.Color.alpha(image.getPixel(other,y)))
                val dotY=if(y<a.dp(4)) y+a.dp(3) else y-a.dp(3)
                assertEquals(a.ui.colors.error,image.getPixel(day.left+a.dp(5),dotY))
                image.recycle()
            }
            checkMarker()
            a.scaleCalendar(1.5f,700f)
            checkMarker()
            a.move(1)
            assertNull(a.nowColumn)
            assertNull(root.findViewWithTag<View>("Week grid").foreground)
        }
    }

    @Test fun deferredStoreRefreshRetiresOldPagerAndKeepsEventOnReturn() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val date=LocalDate.of(2028,9,13)
            a.date=date
            a.weekly=true
            a.render()
            val decor=a.window.decorView
            val looper=org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            fun layout() {
                decor.measure(MeasureSpec.makeMeasureSpec(780,MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(1688,MeasureSpec.EXACTLY))
                decor.layout(0,0,780,1688)
            }
            looper.idle();layout()
            fun pager()=decor.findViewWithTag<android.view.ViewGroup>("Calendar pager")
            fun host()=a.requireViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
            fun touch(owner:View,input:View,type:Int,part:Float,time:Long) {
                val pos=IntArray(2);val source=IntArray(2)
                owner.getLocationInWindow(pos);input.getLocationInWindow(source)
                val event=MotionEvent.obtain(0,time,type,pos[0]-source[0]+owner.width*part,
                    pos[1]-source[1]+owner.height*.5f,0)
                try { assertTrue(input.dispatchTouchEvent(event)) } finally {event.recycle()}
            }
            val old=pager();val input=host()
            val event=Event(title="Arrived while swiping",start=date.begin()+10*3600000L,end=date.begin()+11*3600000L)
            touch(old,input,MotionEvent.ACTION_DOWN,.85f,0)
            touch(old,input,MotionEvent.ACTION_MOVE,.42f,90)
            a.store.save(event)
            looper.idle()
            assertSame("Store notification is deferred during real pointer motion",old,pager())
            assertEquals(date,a.date)
            touch(old,input,MotionEvent.ACTION_UP,.15f,160)
            looper.idleFor(java.time.Duration.ofMillis(350));layout()
            assertEquals(date.plusWeeks(1),a.date)
            val current=pager()
            assertNotSame("Deferred content refresh retires the pre-refresh owner",old,current)
            assertFalse(old.isAttachedToWindow)
            val stale=MotionEvent.obtain(0,170,MotionEvent.ACTION_DOWN,100f,100f,0)
            try {assertFalse(old.dispatchTouchEvent(stale))}finally{stale.recycle()}
            val newInput=host()
            touch(current,newInput,MotionEvent.ACTION_DOWN,.15f,200)
            touch(current,newInput,MotionEvent.ACTION_MOVE,.58f,290)
            touch(current,newInput,MotionEvent.ACTION_UP,.85f,360)
            looper.idleFor(java.time.Duration.ofMillis(350));layout()
            assertEquals(date,a.date)
            assertTrue(a.store.events().any {it.id==event.id})
            val row=requireNotNull(decor.findViewWithTag<View>(event.id))
            assertTrue(row.performClick())
            assertEquals(event.id,a.draft?.id)
        }
    }

    @Test fun zoomedWeekEntersAdjacentBoundaryWithoutRebuildingVisiblePage() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val date=LocalDate.of(2028,9,13)
            a.date=date
            a.weekly=true
            a.weekWidth=4f
            a.render()
            val decor=a.window.decorView
            decor.measure(MeasureSpec.makeMeasureSpec(780,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(1688,MeasureSpec.EXACTLY))
            decor.layout(0,0,780,1688)
            val pager=decor.findViewWithTag<android.view.ViewGroup>("Calendar pager")
            val timeline=decor.findViewWithTag<android.widget.HorizontalScrollView>("Week horizontal scroll")
            timeline.scrollTo(timeline.getChildAt(0).width,0)
            assertFalse(timeline.canScrollHorizontally(1))
            fun touch(type:Int,x:Float,time:Long) {
                val event=MotionEvent.obtain(0,time,type,x,pager.height*.46f,0)
                try { pager.dispatchTouchEvent(event) } finally {event.recycle()}
            }
            touch(MotionEvent.ACTION_DOWN,pager.width*.85f,0)
            touch(MotionEvent.ACTION_MOVE,pager.width*.35f,90)
            val next=pager.getChildAt(1).findViewWithTag<android.widget.HorizontalScrollView>("Week horizontal scroll")
            assertEquals(0,next.scrollX)
            touch(MotionEvent.ACTION_UP,pager.width*.15f,160)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350))
            assertEquals(date.plusWeeks(1),a.date)
            assertSame(next,decor.findViewWithTag<View>("Week horizontal scroll"))
            assertEquals(0,next.scrollX)
            touch(MotionEvent.ACTION_DOWN,pager.width*.15f,200)
            touch(MotionEvent.ACTION_MOVE,pager.width*.65f,290)
            val previous=pager.getChildAt(1).findViewWithTag<android.widget.HorizontalScrollView>("Week horizontal scroll")
            assertFalse(previous.canScrollHorizontally(1))
            touch(MotionEvent.ACTION_UP,pager.width*.85f,360)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350))
            assertEquals(date,a.date)
            assertSame(previous,decor.findViewWithTag<View>("Week horizontal scroll"))
            assertFalse(previous.canScrollHorizontally(1))
        }
    }

    @Test fun midnightClippingAndShortEvents() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val root=a.window.decorView
            a.date=LocalDate.of(2028,9,13)
            a.weekly=true
            val midnight=a.date.begin()
            a.store.save(Event(title="Overnight",start=midnight-3600000,end=midnight+3600000))
            val end=a.date.plusDays(1).begin()
            val first=Event(title="One",start=end-600000,end=end-300000)
            val second=Event(title="Two",start=end-300000,end=end)
            a.store.save(first)
            a.store.save(second)
            a.render()
            root.measure(MeasureSpec.makeMeasureSpec(780,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(1688,MeasureSpec.EXACTLY))
            root.layout(0,0,780,1688)
            fun find(tag:String)=requireNotNull(root.findViewWithTag<View>(tag))
            assertEquals(0,find("Week scroll").scrollY)
            assertTrue(find(first.id).right<=find(second.id).left)
            a.weekOffset=0
            controller.newIntent(android.content.Intent().putExtra("eventId",second.id))
            assertTrue(a.weekOffset!!>0)
        }
    }
    @Test fun choiceSurvivesRelaunch() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { c ->
            c.get().changeView(true)
        }
        Robolectric.buildActivity(MainActivity::class.java).setup().use { c ->
            assertTrue(c.get().weekly)
            assertNotNull(c.get().nowColumn)
        }
    }
    @Test fun week() = checkWeek("week",780,1688)
    @Test @Config(qualifiers="en-rUS-w320dp-h640dp-night-xhdpi")
    fun smallWeek() = checkWeek("week-compact",640,1280)

    private fun checkWeek(name:String,w:Int,h:Int) {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val root=a.window.decorView
            val day=LocalDate.of(2028,9,13)
            a.date=day
            fun event(offset:Int,hour:Int,minutes:Int,title:String,color:Int): Event {
                val ms=day.plusDays(offset.toLong()).atTime(hour,0).atZone(ZoneId.systemDefault()).millis()
                return Event(title=title,start=ms,end=ms+minutes*60000L,color=color).also(a.store::save)
            }
            val first=event(0,9,90,"Design review",0)
            event(0,12,60,"Lunch",1)
            event(0,15,90,"Studio",3)
            event(-2,10,120,"Lab",2)
            event(-1,14,90,"Call",0)
            event(1,11,60,"Run",4)
            event(2,13,120,"Art",3)
            event(3,10,60,"Gym",2)
            val overlap=event(0,16,60,"Sync",2)
            event(1,23,120,"Flight",3)
            a.render()
            fun find(tag:String)=requireNotNull(root.findViewWithTag<View>(tag)) { tag }
            fun tap(tag:String) { assertTrue(find(tag).performClick()) }
            a.changeView(true)
            root.measure(MeasureSpec.makeMeasureSpec(w,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(h,MeasureSpec.EXACTLY))
            root.layout(0,0,w,h)
            val image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            root.draw(Canvas(image))
            val out=File("build/screens/$name.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
            image.recycle()
            assertTrue(find(first.id).width>find(overlap.id).width)
            fun settle()=org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350))
            fun swipe(delta:Int) {
                val pager=find("Calendar pager") as android.view.ViewGroup
                val host=a.requireViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
                val location=IntArray(2); val hostLocation=IntArray(2)
                pager.getLocationInWindow(location);host.getLocationInWindow(hostLocation)
                val start=if(delta>0) .85f else .15f
                val end=1f-start
                val active=pager.getChildAt(0)
                fun touch(type:Int, x:Float,t:Long) {
                    val e=MotionEvent.obtain(0,t,type,location[0]-hostLocation[0]+pager.width*x,
                        location[1]-hostLocation[1]+pager.height*.46f,0)
                    try { assertTrue(host.dispatchTouchEvent(e)) } finally { e.recycle() }
                }
                val before=a.date
                touch(MotionEvent.ACTION_DOWN,start,0)
                touch(MotionEvent.ACTION_MOVE,(start+end)*.5f,60)
                assertEquals(before,a.date)
                assertTrue(active.translationX*delta<0f)
                assertTrue(pager.childCount>=2)
                touch(MotionEvent.ACTION_UP,end,120)
                settle()
                assertEquals(before.plusWeeks(delta.toLong()),a.date)
                val live=find("Calendar pager")
                if(live!==pager) {
                    assertFalse("Deferred refresh must retire the previous page input owner",pager.isAttachedToWindow)
                    val stale=MotionEvent.obtain(0,130,MotionEvent.ACTION_DOWN,100f,100f,0)
                    try { assertFalse(pager.dispatchTouchEvent(stale)) } finally {stale.recycle()}
                }
            }
            swipe(1)
            swipe(-1)
            tap(first.id)
            assertEquals(first.id,a.draft?.id)
            tap("Cancel")
            val freshPager=find("Calendar pager")
            assertTrue(freshPager.isShown)
            a.move(1)
            assertEquals(day.plusWeeks(1),a.date)
            a.move(-1)
            assertNull(root.findViewWithTag<View>("Previous week"))
            assertNull(root.findViewWithTag<View>("Next week"))
            assertNotNull(root.findViewWithTag<View>("Today"))
            tap("Slot $day 18")
            assertEquals(18,a.draft!!.start.local().hour)
            (find("Title") as EditText).setText("Dinner")
            tap("Save")
            assertTrue(a.store.events().any { it.title=="Dinner" })
            a.changeView(false)
            assertFalse(a.weekly)
            assertEquals(day,a.date)
        }
    }
}
