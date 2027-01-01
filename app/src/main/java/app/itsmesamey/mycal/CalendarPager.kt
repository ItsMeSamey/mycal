package app.itsmesamey.mycal

import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.roundToLong

internal class CalendarPage(context:Context,private val release:()->Unit):LinearLayout(context),AutoCloseable {
    private var closed=false
    var active=false
        private set
    var onActivate:(()->Unit)?=null
    fun activate() {
        check(!closed)
        if(active) return
        active=true
        onActivate?.invoke()
    }
    override fun close() {
        if(closed) return
        closed=true
        active=false
        onActivate=null
        release()
    }
    override fun onDetachedFromWindow() {
        close()
        super.onDetachedFromWindow()
    }
}

/** Calendar pages move in the same coordinate space as the finger. The neighbor is
 * live calendar content, not a screenshot, and exists only while paging. */
internal class CalendarPager(context: Context,
    private val neighbor:(Int)->View, private val settled:(Int)->Unit,
    private val interaction:(Boolean)->Unit={}
):FrameLayout(context) {
    private val config=ViewConfiguration.get(context)
    private var active:View?=null
    private var other:View?=null
    private var otherDelta=0
    private var offset=0f
    private var startOffset=0f
    private var x0=0f
    private var y0=0f
    private var dragging=false
    private var rejected=false
    private var motion:VelocityTracker?=null
    init { tag="Calendar pager" }
    private var animation:ValueAnimator?=null
    private var modeAnimation:ValueAnimator?=null
    private var modeSurface:View?=null
    private var modeTarget=false
    private var modeProgress=0f
    private val direction get()=if(layoutDirection==LAYOUT_DIRECTION_RTL) -1 else 1
    private var retired=false
    private var reportedMotion=false
    private fun reportMotion() {
        val next=dragging || animation!=null || modeSurface!=null
        if(next!=reportedMotion) {
            reportedMotion=next
            interaction(next)
        }
    }

    private fun retire(view:View?) {
        if (view==null) return
        removeView(view)
        (view as? CalendarPage)?.close()
    }
    fun setPage(page:View) {
        stopAnimation()
        clearModePreview()
        retire(active)
        retire(other)
        removeAllViews()
        active=page
        other=null
        otherDelta=0
        offset=0f
        addView(page,LayoutParams(-1,-1))
        (page as? CalendarPage)?.activate()
        reportMotion()
    }

    /** The visible destination already owns its measured event rows. Promoting it
     * keeps those rows, scroll state and drawables mounted across the commit. */
    private fun promote(page:View):CalendarPage? {
        val next=page as? CalendarPage ?: return null
        stopAnimation()
        stopModeAnimation()
        if(active!==page) retire(active)
        if(other!==page) retire(other)
        if(modeSurface!==page) retire(modeSurface)
        active=page
        other=null
        modeSurface=null
        otherDelta=0
        offset=0f
        modeProgress=0f
        page.translationX=0f
        page.translationY=0f
        page.importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_AUTO
        reportMotion()
        return next
    }
    fun promoteNeighbor():CalendarPage?=other?.let(::promote)
    fun promoteMode(target:Boolean):CalendarPage? =
        if(modeTarget==target) modeSurface?.let(::promote) else null

    private fun stopAnimation() {
        animation?.removeAllListeners()
        animation?.cancel()
        animation=null
    }

    private fun mountPreview(build:()->View):View=build().apply {
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        // Draw the first drag frame without waiting for another layout pass.
        addView(this,LayoutParams(-1,-1))
        measure(MeasureSpec.makeMeasureSpec(widthOfPager(),MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(heightOfPager(),MeasureSpec.EXACTLY))
        layout(0,0,widthOfPager(),heightOfPager())
    }

    private fun showOffset(value:Float) {
        if(width<=0) return
        offset=value.coerceIn(-width.toFloat(),width.toFloat())
        val delta=when {
            offset < 0f -> direction
            offset > 0f -> -direction
            else -> 0
        }
        if(delta!=otherDelta) {
            retire(other)
            other=null
            otherDelta=delta
            if(delta!=0) {
                other=mountPreview { neighbor(delta) }
            }
        }
        active?.translationX=offset
        other?.translationX=offset+otherDelta*direction*width
    }
    // Beyond the minimum seven-day width, actual month/week surfaces move
    // together proportionally to the pinch. The threshold commits a fully
    // visible page, rather than starting an unrelated animation after release.
    private fun stopModeAnimation() {
        modeAnimation?.removeAllListeners()
        modeAnimation?.cancel()
        modeAnimation=null
    }
    private fun clearModePreview() {
        stopModeAnimation()
        retire(modeSurface)
        modeSurface=null
        modeProgress=0f
        active?.translationY=0f
        reportMotion()
    }
    private fun displayModeProgress(progress:Float) {
        modeProgress=progress.coerceIn(0f,1f)
        val shift=height*modeProgress*(if(modeTarget) -1f else 1f)
        active?.translationY=shift
        modeSurface?.translationY=shift-(if(modeTarget) -height else height)
    }
    fun previewMode(target:Boolean,progress:Float,build:()->View) {
        stopModeAnimation()
        if(progress<=0f) { if(modeSurface!=null) clearModePreview(); return }
        if (height<=0 || width<=0) return
        if(modeSurface==null || target!=modeTarget) {
            clearModePreview()
            modeTarget=target
            modeSurface=mountPreview(build)
        }
        displayModeProgress(progress)
        reportMotion()
    }
    fun cancelModePreview() {
        if(modeSurface==null) return
        stopModeAnimation()
        if(!ValueAnimator.areAnimatorsEnabled()) {clearModePreview(); return}
        modeAnimation=ValueAnimator.ofFloat(modeProgress,0f).apply {
            duration=120
            interpolator=DecelerateInterpolator()
            addUpdateListener { displayModeProgress(it.animatedValue as Float) }
            addListener(object:android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a:android.animation.Animator) {clearModePreview()}
            })
            start()
        }
    }
    // At zoomed-in week widths, panning within the week takes precedence. At
    // either boundary a new gesture starts page navigation naturally.
    private fun canPanWeek(child:View?, direction:Int, x:Float, y:Float):Boolean {
        child ?: return false
        if (child is HorizontalScrollView) return child.canScrollHorizontally(direction)
        if (child is android.view.ViewGroup) {
            for(i in child.childCount-1 downTo 0) {
                val view=child.getChildAt(i)
                val vx=x+child.scrollX-view.left-view.translationX
                val vy=y+child.scrollY-view.top-view.translationY
                if(vx>=0 && vy>=0 && vx<view.width && vy<view.height &&
                    canPanWeek(view,direction,vx,vy)) return true
            }
        }
        return false
    }
    private fun widthOfPager()=width
    private fun heightOfPager()=height

    private fun snap(delta:Int) {
        val target=-delta*direction*width.toFloat()
        fun complete() {
            if(delta!=0) settled(delta) else showOffset(0f)
        }
        if(!ValueAnimator.areAnimatorsEnabled() || abs(target-offset)<1f) {
            showOffset(target)
            complete()
            reportMotion()
            return
        }
        animation=ValueAnimator.ofFloat(offset,target).apply {
            duration=(95+125*abs(target-offset)/width).roundToLong()
            interpolator=DecelerateInterpolator(1.5f)
            addUpdateListener { showOffset(it.animatedValue as Float) }
            addListener(object:android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a:android.animation.Animator) {
                    animation=null
                    complete()
                    reportMotion()
                }
            })
            start()
        }
        reportMotion()
    }

    override fun dispatchTouchEvent(e:MotionEvent):Boolean {
        if(retired)return false
        when(e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if(modeSurface!=null) clearModePreview()
                val interrupted=animation!=null
                stopAnimation()
                motion?.recycle()
                motion=VelocityTracker.obtain()
                x0=e.x
                y0=e.y
                startOffset=offset
                dragging=interrupted && offset!=0f
                rejected=false
                motion?.addMovement(e)
                if(dragging) {reportMotion(); return true}
                // Keep observing even on empty calendar space.
                super.dispatchTouchEvent(e)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                motion?.addMovement(e)
                if(!dragging && !rejected) {
                    val dx=e.x-x0
                    val dy=e.y-y0
                    if(abs(dx)>config.scaledTouchSlop && abs(dx)>abs(dy)*1.2f) {
                        if (canPanWeek(active,if(dx<0) 1 else -1,x0,y0)) {
                            rejected=true
                            return super.dispatchTouchEvent(e) || rejected
                        }
                        dragging=true
                        reportMotion()
                        val cancel=MotionEvent.obtain(e)
                        cancel.action=MotionEvent.ACTION_CANCEL
                        try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
                    } else if(abs(dy)>config.scaledTouchSlop && abs(dy)>abs(dx)*1.2f) rejected=true
                }
                if(dragging) {
                    showOffset(startOffset+e.x-x0)
                    return true
                }
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> {
                if(dragging) {
                    if(e.actionMasked==MotionEvent.ACTION_UP) showOffset(startOffset+e.x-x0)
                    motion?.addMovement(e)
                    motion?.computeCurrentVelocity(1000,config.scaledMaximumFlingVelocity.toFloat())
                    val velocity=motion?.xVelocity ?: 0f
                    val distance=abs(offset)
                    val fling=abs(velocity)>config.scaledMinimumFlingVelocity*4 &&
                        distance>config.scaledTouchSlop*2 && velocity*offset>0
                    val delta=if(e.actionMasked==MotionEvent.ACTION_UP &&
                        (distance>width*.28f || fling)) otherDelta else 0
                    dragging=false
                    motion?.recycle()
                    motion=null
                    if(e.actionMasked==MotionEvent.ACTION_CANCEL) {showOffset(0f); reportMotion()} else snap(delta)
                    return true
                }
                motion?.recycle()
                motion=null
            }
        }
        super.dispatchTouchEvent(e)
        return true
    }

    override fun onDetachedFromWindow() {
        retired=true
        stopAnimation()
        clearModePreview()
        dragging=false
        reportMotion()
        motion?.recycle()
        motion=null
        super.onDetachedFromWindow()
    }
}
