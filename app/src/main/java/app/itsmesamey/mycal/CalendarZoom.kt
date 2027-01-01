package app.itsmesamey.mycal

import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs


private enum class Pinch { SINGLE, PENDING, HORIZONTAL, VERTICAL, FINISHED }

internal fun MainActivity.zoomHost(): FrameLayout = object : FrameLayout(this) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val minSpan = dp(32).toFloat()
    private val minHorizontalSpan=dp(8).toFloat()
    private var pinch = Pinch.SINGLE
    private var startX = 0f
    private var lastY = 0f
    private var initialWeek=false
    private var initialWidth=WeekAxis.Default
    private var initialOffset:Int?=null
    private var initialVerticalOffset:Int?=null
    private var horizontal=HorizontalCalendarScale(false,WeekAxis.Default)
    private var lastX=0f

    private fun update(e: MotionEvent) {
        val x=abs(e.getX(1)-e.x).coerceAtLeast(minHorizontalSpan)
        val dx=x-startX
        val y = abs(e.getY(1)-e.y).coerceAtLeast(minSpan)
        val dy = abs(y-lastY)
        if (pinch == Pinch.PENDING) {
            pinch = when {
                maxOf(abs(dx),dy) <= slop -> return
                abs(dx) > dy * 1.2f -> Pinch.HORIZONTAL
                dy > abs(dx) * 1.2f -> Pinch.VERTICAL
                else -> return
            }
        }
        if (pinch == Pinch.VERTICAL && y != lastY) {
            val factor = y / lastY
            lastY = y
            scaleCalendar(factor,(e.y+e.getY(1))*.5f)
        } else if (pinch == Pinch.HORIZONTAL) {
            horizontal.advance(x/lastX)
            lastX=x
            if(weekly || horizontal.weekly || horizontal.progress>0f)
                setWeekWidth(horizontal.weekWidth,(e.x+e.getX(1))*.5f)
            calendarModePreview?.invoke(horizontal.previewWeek,horizontal.progress)
            if(weekly!=horizontal.weekly) previewView(horizontal.weekly)
        }
    }

    private fun finish(cancelled:Boolean=false) {
        val vertical = pinch == Pinch.VERTICAL
        val horizontal=pinch==Pinch.HORIZONTAL
        pinch = Pinch.FINISHED
        if (vertical) finishZoom()
        if (horizontal) finishHorizontalZoom(initialWeek,initialWidth,initialOffset,initialVerticalOffset,cancelled)
        else endHorizontalAnchor()
    }

    // The grid and scroll view can both disallow interception during a drag.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pinch = Pinch.SINGLE; calendarPointer(this,true) }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (pinch != Pinch.SINGLE) {
                    finish(true)
                    return true
                }
                pinch = Pinch.PENDING
                startX = abs(event.getX(1)-event.x).coerceAtLeast(minHorizontalSpan)
                lastX=startX
                initialWeek=weekly
                initialWidth=weekWidth
                initialOffset=weekHorizontalOffset
                initialVerticalOffset=weekOffset
                beginHorizontalAnchor((event.x+event.getX(1))*.5f)
                horizontal=HorizontalCalendarScale(weekly,weekWidth)
                lastY = abs(event.getY(1)-event.y).coerceAtLeast(minSpan)
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
            }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 2 && pinch != Pinch.FINISHED) update(event)
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                if (pinch != Pinch.SINGLE) finish(event.actionMasked==MotionEvent.ACTION_CANCEL)
        }
        if (pinch == Pinch.SINGLE) super.dispatchTouchEvent(event)
        if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL)
            calendarPointer(this,false)
        return true
    }
}
