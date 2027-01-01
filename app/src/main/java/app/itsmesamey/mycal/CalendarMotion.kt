package app.itsmesamey.mycal

import android.animation.ValueAnimator
import android.transition.TransitionManager
import android.view.View
import android.view.ViewGroup
import smallthingz.ui.components.NativePageTransition
import smallthingz.ui.components.NativePageTransition.Direction
import java.time.LocalDate
import java.time.temporal.WeekFields

private data class Page(val editor: Boolean, val week: Boolean, val date: LocalDate, val first: LocalDate, val draft: Event?, val undo: String?)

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
        else -> TransitionManager.endTransitions(host)
    }
}
