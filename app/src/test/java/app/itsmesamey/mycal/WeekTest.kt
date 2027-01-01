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
    @Test fun nowMarkerSpansCurrentWeekAndTracksZoom() {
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
                assertEquals(a.ui.colors.error,image.getPixel(gutter+1,y))
                assertEquals(a.ui.colors.error,image.getPixel(table.width-1,y))
                val day=table.findViewWithTag<View>("Slot ${a.date} 0").parent as View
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
            val grid=find("Week grid")
            fun touch(type:Int, x:Float) {
                val e=MotionEvent.obtain(0,10,type,grid.width*x,grid.height*.46f,0)
                grid.dispatchTouchEvent(e)
                e.recycle()
            }
            touch(MotionEvent.ACTION_DOWN,.7f)
            touch(MotionEvent.ACTION_MOVE,.5f)
            touch(MotionEvent.ACTION_UP,.2f)
            assertEquals(day.plusWeeks(1),a.date)
            tap("Previous week")
            tap(first.id)
            assertEquals(first.id,a.draft?.id)
            tap("Cancel")
            tap("Next week")
            assertEquals(day.plusWeeks(1),a.date)
            tap("Previous week")
            assertEquals(day,a.date)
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
