package app.itsmesamey.mycal

import kotlin.math.roundToInt

/** Logical days are independent of the viewport and the selected date. At the
 * default scale seven days remain visible; enlargement retains real day widths. */
internal object WeekAxis {
    const val Default=1.8f
    fun weight(zoom:Float)=zoom.coerceIn(1f,Default)
    fun width(viewport:Int,gutter:Int,zoom:Float):Int =
        gutter+(maxOf(0,viewport-gutter)*maxOf(1f,zoom/Default)).roundToInt()

    fun toX(day:Float, selected:Int, viewport:Int,gutter:Int,zoom:Float):Float {
        val choice=weight(zoom)
        val ordinary=(width(viewport,gutter,zoom)-gutter)/(6f+choice)
        val coord=day.coerceIn(0f,7f)
        return gutter+ordinary*(coord+(choice-1f)*(coord-selected).coerceIn(0f,1f))
    }

    fun toDay(x:Float,selected:Int,viewport:Int,gutter:Int,zoom:Float):Float {
        val choice=weight(zoom)
        val ordinary=(width(viewport,gutter,zoom)-gutter)/(6f+choice)
        if(ordinary<=0f) return selected+.5f
        val n=((x-gutter)/ordinary).coerceIn(0f,6f+choice)
        return when {
            n<selected -> n
            n<selected+choice -> selected+(n-selected)/choice
            else -> n-choice+1f
        }
    }
}

/** A single continuous scale coordinate crosses both views. No extra gesture or
 * repeated threshold polling is needed, and reversing stays in the same stream. */
internal class HorizontalCalendarScale(initialWeek:Boolean,initialWidth:Float) {
    private var coordinate=if(initialWeek) kotlin.math.ln(initialWidth.coerceIn(1f,8f)) else -.30f
    var weekly=initialWeek
        private set
    var previewWeek=!initialWeek
        private set
    var progress=0f
        private set
    val weekWidth get()=kotlin.math.exp(coordinate.coerceAtLeast(0f))

    fun advance(factor:Float) {
        if(!factor.isFinite() || factor<=0f) return
        coordinate=(coordinate+kotlin.math.ln(factor)).coerceIn(-.6f,kotlin.math.ln(8f))
        previewWeek=!weekly
        if(weekly) {
            progress=(-coordinate/.30f).coerceIn(0f,1f)
            if(coordinate<=-.30f) weekly=false
        } else {
            progress=((coordinate+.30f)/.35f).coerceIn(0f,1f)
            if(coordinate>=.05f) weekly=true
        }
    }
}
