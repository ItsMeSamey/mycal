package dev.mycal

import android.view.MotionEvent
import android.widget.FrameLayout
import kotlin.math.hypot

internal fun MainActivity.zoomHost(): FrameLayout = object : FrameLayout(this) {
    private var captured = false
    private var span = 0f

    private fun MotionEvent.distance() = hypot(getX(1)-x,getY(1)-y)

    // The grid and scroll view can both disallow interception during a drag.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> captured = false
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (captured) {
                    span = 0f
                    return true
                }
                captured = true
                span = event.distance()
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
                return true
            }
            MotionEvent.ACTION_MOVE -> if (captured && span > 0f && event.pointerCount == 2) {
                val delta = event.distance() - span
                val threshold = maxOf(dp(28).toFloat(),span * .18f)
                val travel = if (weekly) delta else -delta
                if (travel >= threshold) {
                    span = 0f
                    changeView(!weekly)
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> span = 0f
        }
        if (!captured) super.dispatchTouchEvent(event)
        return true
    }
}
