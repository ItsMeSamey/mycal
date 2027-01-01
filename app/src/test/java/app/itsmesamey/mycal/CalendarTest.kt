package app.itsmesamey.mycal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.View.MeasureSpec
import android.widget.EditText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import smallthingz.ui.common.ControlTheme
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],qualifiers="en-rUS-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarTest {
    @Test fun monthJumpClampsTheDayAndEventPickerIncludesLeapDay() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { c ->
            val a=c.get()
            var date=LocalDate.of(2027,1,31)
            val jump=a.dateControl(date,true) { date=it }
            a.ui.install(a.ui.group(jump))
            fun settle() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            settle()
            fun View.tap(tag:String) { settle(); assertTrue(requireNotNull(findViewWithTag<View>(tag)) { tag }.performClick()) }
            jump.tap("Date level")
            jump.tap("Next 12 years")
            jump.tap("2028")
            jump.tap("February 2028")
            assertEquals(LocalDate.of(2028,2,29),date)
            val day=a.dateControl(date,false) { date=it }
            a.ui.install(a.ui.group(day))
            day.tap("Date level")
            day.tap("March 2028")
            day.tap("Wednesday 1 March 2028")
            assertEquals(LocalDate.of(2028,3,1),date)
            val next=a.dateControl(date,false) { date=it }
            a.ui.install(a.ui.group(next))
            next.tap("Previous month")
            next.tap("Tuesday 29 February 2028")
            assertEquals(LocalDate.of(2028,2,29),date)
        }
    }
    @Test fun light() = checkCalendar("light",780,1688)
    @Test @Config(qualifiers="en-rUS-w320dp-h640dp-night-xhdpi")
    fun compact() = checkCalendar("compact",640,1280)
    private fun checkCalendar(name:String,w:Int,h:Int) {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { c ->
            val a=c.get()
            assertEquals(ControlTheme.resolve(a).palette,a.ui.colors)
            a.categoryColors.forEach { color ->
                assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(a.ui.colors.surface,color)>=4.5)
            }
            fun capture(id:Int) {
                val v=a.window.decorView
                v.measure(MeasureSpec.makeMeasureSpec(w,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(h,MeasureSpec.EXACTLY))
                v.layout(0,0,w,h)
                val image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                v.draw(Canvas(image))
                val out=File("build/screens/$name$id.png")
                out.parentFile!!.mkdirs()
                out.outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
                image.recycle()
            }
            fun tap(tag:String) { assertTrue(a.window.decorView.findViewWithTag<View>(tag).performClick()) }
            val date=LocalDate.of(2028,9,13)
            a.date=date
            fun event(day:Int,hour:Int,text:String,color:Int):Event {
                val ms=date.withDayOfMonth(day).begin()+hour*3600000L
                return Event(title=text,start=ms,end=ms+3600000,reminder=if(color==1) 30 else 10,color=color)
            }
            val first=event(13,9,"Team check-in",0)
            a.store.save(first)
            a.store.save(event(13,12,"Lunch with Nina",1))
            a.store.save(event(13,16,"Yoga class",2))
            listOf(2,4,6,10,11,15,17,18,23,26,27).forEach { a.store.save(event(it,10,listOf("Gym","Studio","Run","Coffee","Lab")[it%5],it%5)) }
            a.render()
            capture(0)
            fun badgeSize()=(a.window.decorView.findViewWithTag<android.view.ViewGroup>(date.toString()).getChildAt(0) as android.widget.TextView).textSize
            val compactSize=badgeSize()
            a.scaleCalendar(4f,h/2f)
            capture(3)
            assertTrue(badgeSize()<compactSize*.75f)
            val cell=a.window.decorView.findViewWithTag<android.view.ViewGroup>(date.toString())
            assertTrue(cell.childCount>=2)
            assertEquals(first.title,(cell.getChildAt(1) as android.widget.TextView).text.toString())
            assertEquals(3f,a.monthScale)
            a.scaleCalendar(.1f,h/2f)
            assertEquals(1f,a.monthScale)
            tap(first.id)
            capture(1)
            assertEquals(first.id,a.draft?.id)
            tap("Delete")
            assertFalse(a.store.events().any { it.id==first.id })
            tap("Add event")
            a.window.decorView.findViewWithTag<EditText>("Title").setText("Museum")
            tap("Save")
            assertTrue(a.store.events().any { it.title=="Museum" })
            a.move(1)
            assertEquals(10,a.date.monthValue)
            a.move(-1)
            assertNull(a.window.decorView.findViewWithTag<View>("Previous month"))
            assertNull(a.window.decorView.findViewWithTag<View>("Next month"))
            assertEquals(date,a.date)
            for (removed in listOf("Settings","Month","Week","Choose folder"))
                assertNull(a.window.decorView.findViewWithTag<View>(removed))
        }
    }
}
