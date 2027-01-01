package app.itsmesamey.mycal

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.LinearLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],manifest=Config.NONE,qualifiers="en-rUS-w390dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WeekNowMarkerTest {
    @Test fun currentTimeLineOnlyPaintsLocalTodayAcrossEveryColumnAndZoom() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val a=c.get()
            val instant=Instant.parse("2027-01-01T11:15:00Z")
            for(zone in listOf("Pacific/Kiritimati","Pacific/Honolulu","Australia/Brisbane")) {
                val now=LocalDateTime.ofInstant(instant,ZoneId.of(zone))
                for(index in 0..6) for(zoom in listOf(1f,1.8f,4f,8f)) {
                    val grid=LinearLayout(a)
                    val rail=View(a)
                    grid.addView(rail,LinearLayout.LayoutParams(72,1440))
                    repeat(7) { i -> grid.addView(View(a),LinearLayout.LayoutParams(0,1440,if(i==index) WeekAxis.weight(zoom) else 1f)) }
                    val viewport=WeekHorizontalScroll(a,grid) { WeekAxis.width(it,72,zoom) }
                    a.setContentView(viewport)
                    viewport.measure(View.MeasureSpec.makeMeasureSpec(780,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1440,View.MeasureSpec.EXACTLY))
                    viewport.layout(0,0,780,1440)
                    val selected=grid.getChildAt(index+1)
                    viewport.scrollTo(selected.left-72,0)
                    rail.translationX=viewport.scrollX.toFloat()
                    val marker=WeekNowMarker(grid,now.toLocalDate(),index,DateTimeFormatter.ofPattern("HH:mm"),
                        Paint().apply {textAlign=Paint.Align.CENTER;textSize=20f},Color.WHITE,Color.RED,Color.BLACK,
                        18f,8f,1f){now}
                    val y=now.hour*60+now.minute
                    val image=Bitmap.createBitmap(grid.width,grid.height,Bitmap.Config.ARGB_8888)
                    try {
                        marker.draw(Canvas(image))
                        val visibleLeft=maxOf(selected.left,viewport.scrollX+72)
                        val visibleRight=minOf(selected.right,viewport.scrollX+viewport.width)
                        assertTrue(visibleRight>visibleLeft)
                        assertEquals(Color.RED,image.getPixel((visibleLeft+visibleRight)/2,y))
                        for(i in 1..7) if(i!=index+1) {
                            val day=grid.getChildAt(i)
                            val x=day.left+day.width/2
                            if(x<viewport.scrollX || x>=viewport.scrollX+72)
                                assertEquals(0,Color.alpha(image.getPixel(x,y)))
                        }
                        // A current day outside the horizontal viewport must not
                        // leave a floating time badge or line on a different day.
                        val away=when {
                            selected.left>=viewport.width -> 0
                            selected.right<=grid.width-viewport.width+72 -> grid.width-viewport.width
                            else -> null
                        }
                        if(away!=null && grid.width>viewport.width) {
                            viewport.scrollTo(away,0)
                            rail.translationX=viewport.scrollX.toFloat()
                            image.eraseColor(Color.TRANSPARENT)
                            marker.draw(Canvas(image))
                            assertEquals(0,Color.alpha(image.getPixel(selected.left+selected.width/2,y)))
                            assertEquals(0,Color.alpha(image.getPixel(viewport.scrollX+36,y)))
                        }
                        // A different local day (including a time-zone date change)
                        // must not leave a stale marker on the previous week.
                        image.eraseColor(Color.TRANSPARENT)
                        val stale=WeekNowMarker(grid,now.toLocalDate().minusDays(1),index,DateTimeFormatter.ofPattern("HH:mm"),
                            Paint(),Color.WHITE,Color.RED,Color.BLACK,18f,8f,1f){now}
                        stale.draw(Canvas(image))
                        assertEquals(0,Color.alpha(image.getPixel((visibleLeft+visibleRight)/2,y)))
                    } finally { image.recycle() }
                }
            }
        }
    }
}
