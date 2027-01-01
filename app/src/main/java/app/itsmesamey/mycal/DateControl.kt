package app.itsmesamey.mycal

import android.view.View
import android.widget.LinearLayout
import smallthingz.ui.components.*
import smallthingz.ui.icons.MaterialRoundedIcon as Icon
import java.time.*
import java.time.format.*
import java.time.temporal.WeekFields

private enum class Level { DAYS, MONTHS, YEARS }

internal fun MainActivity.dateControl(selected: LocalDate, jump: Boolean, pick: (LocalDate) -> Unit): View {
    val locale = resources.configuration.locales[0]
    val firstDay = WeekFields.of(locale).firstDayOfWeek
    val root = column()
    var month = YearMonth.from(selected)
    var level = if (jump) Level.MONTHS else Level.DAYS
    val style = NativeChoiceStyle(horizontalPaddingDp=0f,outlined=false,animateSelection=false)
    val items = mutableListOf<NativeChip>()
    fun release() {
        items.forEach { it.close() }
        items.clear()
    }
    ownPicker(AutoCloseable { release() })
    fun build(direction:Int=0) {
        val animate=root.isLaidOut
        release()
        root.removeAllViews()
        val base = Math.floorDiv(month.year,12)*12
        val title = when(level) {
            Level.DAYS -> month.format(DateTimeFormatter.ofPattern("MMMM yyyy",locale))
            Level.MONTHS -> month.year.toString()
            Level.YEARS -> "$base to ${base+11}"
        }
        fun step(by: Long) {
            month = when(level) {
                Level.DAYS -> month.plusMonths(by)
                Level.MONTHS -> month.plusYears(by)
                Level.YEARS -> month.plusYears(by*12)
            }
            build(by.toInt())
        }
        val unit = when(level) { Level.DAYS -> "month"; Level.MONTHS -> "year"; Level.YEARS -> "12 years" }
        root.put(row().apply {
            addView(icon(Icon.ArrowBack,"Previous $unit") { step(-1) })
            flex(command(title) {
                level=if(level==Level.MONTHS) Level.YEARS else Level.MONTHS
                build()
            }.apply { tag="Date level" },dp(52))
            addView(icon(Icon.ArrowBack,"Next $unit") { step(1) }.apply { rotation=180f })
        })
        fun LinearLayout.cell(text:String, label:String, checked:Boolean, click:()->Unit) {
            val chip=NativeChip(context,ui.colors.settingsControls,style).apply {
                bind(text,checked)
                contentDescription=label
                tag=label
                maxLines=1
                setAutoSizeTextTypeUniformWithConfiguration(11,16,1,android.util.TypedValue.COMPLEX_UNIT_SP)
                onActivationRequest={ click(); true }
            }
            items.add(chip)
            flex(chip,dp(if(level==Level.DAYS) 44 else 54))
        }
        if(level==Level.DAYS) {
            val start=month.atDay(1)
            val offset=Math.floorMod(start.dayOfWeek.value-firstDay.value,7)
            root.put(row().apply {
                repeat(7) { i -> flex(number(firstDay.plus(i.toLong()).getDisplayName(TextStyle.SHORT,locale),12,ui.colors.muted),dp(32)) }
            })
            repeat((offset+month.lengthOfMonth()+6)/7) { week ->
                root.put(row().apply {
                    repeat(7) { column ->
                        val day=week*7+column-offset+1
                        if(day !in 1..month.lengthOfMonth()) flex(android.widget.Space(context)) else {
                            val date=month.atDay(day)
                            cell(day.toString(),date.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy",locale)),date==selected) { pick(date) }
                        }
                    }
                })
            }
        } else repeat(4) { r ->
            root.put(row().apply {
                repeat(3) { c ->
                    val i=r*3+c
                    if(level==Level.YEARS) {
                        val year=base+i
                        cell(year.toString(),year.toString(),year==month.year) {
                            month=month.withYear(year)
                            level=Level.MONTHS
                            build()
                        }
                    } else {
                        val target=month.withMonth(i+1)
                        val name=target.month.getDisplayName(TextStyle.FULL_STANDALONE,locale)
                        cell(target.month.getDisplayName(TextStyle.SHORT_STANDALONE,locale),"$name ${target.year}",target==YearMonth.from(selected)) {
                            if(jump) pick(target.atDay(selected.dayOfMonth.coerceAtMost(target.lengthOfMonth())))
                            else {
                                month=target
                                level=Level.DAYS
                                build()
                            }
                        }
                    }
                }
            },4)
        }
        root.put(command("Today") { pick(LocalDate.now()) },4)
        if(animate) {
            for(i in 1 until root.childCount-1) {
                val child=root.getChildAt(i)
                child.translationX=(direction*dp(24)).toFloat()
                if(direction==0) child.translationY=dp(8).toFloat()
                child.alpha=.45f
                child.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(160).start()
            }
        }
    }
    build()
    return root
}
