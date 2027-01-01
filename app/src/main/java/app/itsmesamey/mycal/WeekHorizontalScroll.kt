package app.itsmesamey.mycal

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView

/** HorizontalScrollView normally gives its child an unspecified width. A calendar
 * axis must instead use the exact day widths implied by the retained zoom. */
internal class WeekHorizontalScroll(context:Context,content:View,
    private val desiredWidth:(Int)->Int):HorizontalScrollView(context) {
    private var contentWidth=0
    init {
        isHorizontalScrollBarEnabled=false
        overScrollMode=View.OVER_SCROLL_NEVER
        layoutDirection=View.LAYOUT_DIRECTION_LTR
        addView(content,LayoutParams(-1,-2))
    }
    override fun onMeasure(w:Int,h:Int) {
        contentWidth=desiredWidth(MeasureSpec.getSize(w).takeIf {it>0} ?: resources.displayMetrics.widthPixels)
        super.onMeasure(w,h)
    }
    override fun measureChild(child:View,parentWidthSpec:Int,parentHeightSpec:Int) {
        child.measure(MeasureSpec.makeMeasureSpec(contentWidth,MeasureSpec.EXACTLY),
            getChildMeasureSpec(parentHeightSpec,paddingTop+paddingBottom,child.layoutParams.height))
    }
    override fun measureChildWithMargins(child:View,parentWidthSpec:Int,widthUsed:Int,parentHeightSpec:Int,heightUsed:Int) {
        val margins=child.layoutParams as ViewGroup.MarginLayoutParams
        child.measure(MeasureSpec.makeMeasureSpec(contentWidth,MeasureSpec.EXACTLY),
            getChildMeasureSpec(parentHeightSpec,paddingTop+paddingBottom+margins.topMargin+margins.bottomMargin+heightUsed,
                margins.height))
    }
}

/** Scroll both real axis surfaces and pin their gutter to the viewport. */
internal class WeekScrollLink(private val header:WeekHorizontalScroll,private val timeline:WeekHorizontalScroll,
    private val headerRail:View,private val timeRail:View,private val grid:View,private val changed:(Int)->Unit) {
    private var aligning=false
    init {
        header.setOnScrollChangeListener { _,x,_,_,_ -> position(x) }
        timeline.setOnScrollChangeListener { _,x,_,_,_ -> position(x) }
    }
    fun position(x:Int) {
        if(aligning) return
        aligning=true
        try {
            header.scrollTo(x,0)
            timeline.scrollTo(x,0)
            val actual=timeline.scrollX
            headerRail.translationX=actual.toFloat()
            timeRail.translationX=actual.toFloat()
            grid.invalidate()
            changed(actual)
        } finally { aligning=false }
    }
}
