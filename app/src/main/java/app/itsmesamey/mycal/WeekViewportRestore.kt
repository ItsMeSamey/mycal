package app.itsmesamey.mycal

import android.widget.ScrollView

/** Apply the cancelled pinch's vertical position immediately if possible. A
 * clamped pre-layout retry belongs only to that exact owner/input generation,
 * and must never overwrite a newer viewport action. */
internal fun restoreWeekVertical(scroll:ScrollView,offset:Int,stillCurrent:()->Boolean) {
    scroll.scrollTo(0,offset)
    val observed=scroll.scrollY
    if(observed==offset) return
    scroll.post {
        if(stillCurrent() && scroll.scrollY==observed) scroll.scrollTo(0,offset)
    }
}
