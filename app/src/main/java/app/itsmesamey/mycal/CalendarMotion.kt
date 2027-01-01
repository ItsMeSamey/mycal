package app.itsmesamey.mycal

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.transition.TransitionManager
import android.transition.TransitionValues
import android.transition.Visibility
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import smallthingz.ui.components.NativePageTransition
import smallthingz.ui.components.NativePageTransition.Direction
import java.time.LocalDate
import java.time.temporal.WeekFields

private data class Page(val editor: Boolean, val week: Boolean, val date: LocalDate, val first: LocalDate, val draft: Event?, val undo: String?)

// Only transform the outgoing root. The new grid keeps its final touch coordinates
// and can accept a second gesture before the first transition finishes.
private class Dissolve(private val scale: Float) : Visibility() {
    init {
        mode = MODE_OUT
        setDuration(if (scale == 1f) 135L else 230L)
        setInterpolator(PathInterpolator(.4f,0f,.2f,1f))
    }

    override fun onDisappear(sceneRoot: ViewGroup, view: View, startValues: TransitionValues?,
                             endValues: TransitionValues?) = ObjectAnimator.ofPropertyValuesHolder(view,
        PropertyValuesHolder.ofFloat(View.ALPHA,1f,0f),
        PropertyValuesHolder.ofFloat(View.SCALE_X,1f,scale),
        PropertyValuesHolder.ofFloat(View.SCALE_Y,1f,scale))
}

internal fun MainActivity.transitionTo(next: View, direction: Int) {
    val first = if (weekly) date.with(WeekFields.of(resources.configuration.locales[0]).dayOfWeek(),1)
        else date.withDayOfMonth(1)
    val page = Page(draft!=null,weekly,date,first,draft,undo?.id)
    next.tag = page
    val host = requireViewById<ViewGroup>(android.R.id.content)
    val old = host.getChildAt(0) ?: return
    val previous = old.tag as? Page ?: return
    if (previous == page || !host.isLaidOut || !host.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) return
    when {
        previous.editor != page.editor ->
            NativePageTransition.beginVertical(host,if (page.editor) Direction.FORWARD else Direction.BACK)
        previous.week == weekly && previous.first != first -> {
            val forward = if (direction == 0) date > previous.date else direction > 0
            NativePageTransition.beginHorizontal(host,if (forward) Direction.FORWARD else Direction.BACK)
        }
        else -> {
            val scale = if (previous.week == weekly) 1f else if (weekly) 1.12f else .9f
            TransitionManager.endTransitions(host)
            TransitionManager.beginDelayedTransition(host,Dissolve(scale).addTarget(old))
        }
    }
}
