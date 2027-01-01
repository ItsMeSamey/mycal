package app.itsmesamey.mycal

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.LinearLayout
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Paints today's clock marker above event blocks, clipped to exactly today's
 * column and the visible week viewport. The translated time rail stays pinned. */
internal class WeekNowMarker(private val grid:LinearLayout,private val today:LocalDate,
    private val dayIndex:Int,private val format:DateTimeFormatter,private val pen:Paint,
    private val surface:Int,private val error:Int,private val onError:Int,
    private val half:Float,private val radius:Float,private val stroke:Float,
    private val clock:()->LocalDateTime={LocalDateTime.now()}):Drawable() {

    override fun draw(canvas:Canvas) {
        val now=clock()
        if(now.toLocalDate()!=today || grid.height==0 || grid.childCount<=dayIndex+1) return
        val hour=grid.height/24f
        val y=(now.hour+now.minute/60f)*hour
        val rail=grid.getChildAt(0)
        val railLeft=rail.translationX
        val gutter=rail.width.toFloat()
        val railRight=railLeft+gutter
        val current=grid.getChildAt(dayIndex+1)
        val visibleRight=railLeft+((grid.parent as? View)?.width ?: grid.width)
        if(current.right<=railRight || current.left>=visibleRight) return
        val dot=current.left.toFloat()+radius
        val center=y.coerceIn(half,grid.height-half)
        // Mask any hour label occluded by the pinned minute badge.
        pen.color=surface
        for(h in maxOf(0,now.hour-1)..minOf(23,now.hour+1)) {
            val labelY=maxOf(half,h*hour)
            if(abs(center-labelY)<2*half) canvas.drawRect(railLeft,labelY-half,railRight,labelY+half,pen)
        }
        pen.color=error
        canvas.save()
        canvas.clipRect(maxOf(current.left.toFloat(),railRight),0f,
            minOf(current.right.toFloat(),visibleRight),grid.height.toFloat())
        canvas.drawRect(current.left.toFloat(),y-stroke,current.right.toFloat(),y+stroke,pen)
        canvas.drawCircle(dot,y,radius,pen)
        canvas.restore()
        canvas.drawRoundRect(railLeft,center-half,railRight,center+half,radius,radius,pen)
        pen.color=onError
        val label=now.format(format)
        pen.textScaleX=1f
        pen.textScaleX=minOf(1f,(gutter-4*stroke).coerceAtLeast(1f)/pen.measureText(label).coerceAtLeast(1f))
        canvas.drawText(label,railLeft+gutter/2f,center-(pen.ascent()+pen.descent())/2f,pen)
    }
    override fun setAlpha(alpha:Int) {}
    override fun setColorFilter(filter:ColorFilter?) {}
    @Deprecated("Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
}
