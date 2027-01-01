package app.itsmesamey.mycal

import android.view.View
import android.widget.EditText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[36],qualifiers="en-rUS-w320dp-h640dp-xhdpi")
class EditorTest {
    @Test fun swatchesKeepInputAndCustomReminders() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val start=a.date.begin()+3600000
            a.draft=Event(title="Lunch",start=start,end=start+3600000,reminder=47)
            a.render()
            fun find(tag:String)=a.window.decorView.findViewWithTag<View>(tag)
            val notes=find("Notes") as EditText
            notes.setText("Bring lunch")
            notes.setSelection(3)
            val picker=find("Reminder")
            assertTrue(find("Rose").performClick())
            assertTrue(find("Rose").isSelected)
            assertSame(notes,find("Notes"))
            assertEquals(3,notes.selectionStart)
            assertSame(picker,find("Reminder"))
            assertTrue(find("Save").performClick())
            val saved=a.store.events().single()
            assertEquals(47,saved.reminder)
            assertEquals(3,saved.color)
            assertEquals("Bring lunch",saved.notes)
        }
    }

    @Test fun endMustFollowStart() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val a=controller.get()
            val start=a.date.begin()
            a.draft=Event(title="Test",start=start,end=start)
            a.render()
            val save=a.window.decorView.findViewWithTag<View>("Save")
            assertFalse(save.isEnabled)
            save.performClick()
            assertTrue(a.store.events().isEmpty())
            assertNotNull(a.draft)
        }
    }
}
