package app.itsmesamey.mycal

import org.junit.Assert.*
import org.junit.Test

class WeekAxisTest {
    @Test fun allSevenDaysFitAtMinimumAndDefault() {
        for(viewport in listOf(288,390,780,1080)) {
            for(selected in 0..6) {
                assertEquals(viewport,WeekAxis.width(viewport,36,1f))
                assertEquals(viewport,WeekAxis.width(viewport,36,WeekAxis.Default))
                assertEquals(viewport.toFloat(),WeekAxis.toX(7f,selected,viewport,36,1f),.01f)
                assertTrue(WeekAxis.width(viewport,36,8f)>viewport*3)
                val day=WeekAxis.toX(selected+1f,selected,viewport,36,8f)-
                    WeekAxis.toX(selected.toFloat(),selected,viewport,36,8f)
                assertTrue(day>(viewport-36)*.95f)
                for(zoom in listOf(1f,1.8f,2.5f,4f,8f)) for(i in 0..70) {
                    val x=i*.1f
                    val px=WeekAxis.toX(x,selected,viewport,36,zoom)
                    assertEquals(x,WeekAxis.toDay(px,selected,viewport,36,zoom),.001f)
                }
            }
        }
    }

    @Test fun continuousPinchReachesWeekThenMonthAndCanReverse() {
        val pinch=HorizontalCalendarScale(true,8f)
        pinch.advance(.5f)
        assertEquals(4f,pinch.weekWidth,.001f)
        assertTrue(pinch.weekly)
        pinch.advance(.25f)
        assertEquals(1f,pinch.weekWidth,.001f)
        assertTrue(pinch.weekly)
        assertEquals(0f,pinch.progress,.001f)
        pinch.advance(.85f)
        assertTrue(pinch.weekly)
        assertTrue(pinch.progress in .3f.. .7f)
        pinch.advance(.8f)
        assertFalse(pinch.weekly)
        assertEquals(1f,pinch.progress,.001f)
        pinch.advance(1.1f)
        assertFalse(pinch.weekly)
        pinch.advance(1.45f)
        assertTrue(pinch.weekly)
        assertTrue(pinch.weekWidth>1f)
        pinch.advance(2f)
        assertTrue(pinch.weekWidth>2f)
    }
}
