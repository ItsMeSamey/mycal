package dev.mycal

import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.graphics.ColorUtils
import smallthingz.ui.components.NativeText
import smallthingz.ui.components.NativeTextStyle
import smallthingz.ui.icons.MaterialRoundedIcon as Icon
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import kotlin.math.roundToInt

private class Slice(val event:Event,val start:Int,val end:Int) {
    var top=0
    var bottom=0
    var lane=0
    var lanes=1
}

private val MainActivity.hourHeight get() =
    (dp(if(resources.configuration.screenHeightDp<740) 50 else 58)*weekScale).roundToInt()

internal fun MainActivity.focusWeekEvent(start:Long) {
    weekOffset=maxOf(0,start.local().hour-1)*hourHeight
}

// Convert to local seconds only once, even when a pinch spans many frames.
private fun slices(day:LocalDate, events:List<Event>):List<Slice> {
    val from=day.begin()
    val until=day.plusDays(1).begin()
    return events.filter { it.start<until && it.end>from }.map {
        val start=if(it.start<=from) 0 else it.start.local().toLocalTime().toSecondOfDay()
        val end=if(it.end>=until) 86400 else it.end.local().toLocalTime().toSecondOfDay()
        Slice(it,start,end)
    }
}

// Recompute overlap using painted heights, retaining each event's original child index.
private fun MainActivity.arrange(slices:List<Slice>,hour:Int) {
    for(s in slices) {
        val start=(s.start*hour/3600f).roundToInt()
        val end=(s.end*hour/3600f).roundToInt()
        val span=if (end>start) end-start else ((s.event.end-s.event.start)*hour/3600000f).roundToInt()
        val height=maxOf(dp(16),span-dp(2))
        s.top=minOf(start+dp(1),24*hour-height)
        s.bottom=s.top+height
    }
    val items=slices.sortedBy { it.top }
    val occupied=mutableListOf<Int>()
    var group=0
    fun finish(end:Int) {
        for(i in group until end) items[i].lanes=occupied.size
        occupied.clear()
        group=end
    }
    items.forEachIndexed { index,item ->
        if(occupied.all { it<=item.top }) finish(index)
        val free=occupied.indexOfFirst { it<=item.top }
        item.lane=if(free<0) occupied.size else free
        if(free<0) occupied.add(item.bottom) else occupied[free]=item.bottom
    }
    finish(items.size)
}


internal fun MainActivity.week(root:LinearLayout,body:LinearLayout,scroll:ScrollView) {
    val locale=resources.configuration.locales[0]
    val today=LocalDate.now()
    val start=date.with(WeekFields.of(locale).dayOfWeek(),1)
    val days=List(7) { start.plusDays(it.toLong()) }
    val end=start.plusWeeks(1).begin()
    val begin=start.begin()
    val events=store.events().inWindow(begin,end)
    var hour=hourHeight
    val resize=mutableListOf<()->Unit>()
    val gutter=dp(36)
    val edge=dp(8)
    val palette=ui.colors
    val names=row().apply { setPadding(edge,0,edge,dp(4)) }
    val table=swipeGrid().apply { tag="Week grid"; layoutDirection=View.LAYOUT_DIRECTION_LTR }
    names.layoutDirection=View.LAYOUT_DIRECTION_LTR
    val rail=FrameLayout(this)
    val full=android.text.format.DateFormat.is24HourFormat(this)
    for(h in 0..23) {
        val label=if(full) "%02d".format(h) else "${(h+11)%12+1}" + if(h<12) "a" else "p"
        rail.addView(number(label,11,palette.muted),FrameLayout.LayoutParams(-1,dp(20)).apply { topMargin=h*hour })
    }
    names.addView(View(this),gutter,1)
    table.addView(rail,gutter,hour*24)
    val navigation=row().apply {
        setPadding(edge,0,edge,0)
        addView(icon(Icon.ArrowBack,"Previous week") { move(-1) })
        flex(command("Today") { date=LocalDate.now(); weekOffset=null; render() }.apply { tag="Today" })
        addView(icon(Icon.ArrowBack,"Next week") { move(1) }.apply { rotation=180f })
    }
    root.put(navigation)
    root.put(names)
    for(day in days) {
        val chosen=day==date
        val weight=if(chosen) 2.4f else 1f
        val ink=if(day==today || chosen) palette.primary else palette.ink
        names.addView(column().apply {
            tag=day.toString()
            isSelected=chosen
            contentDescription=day.format(DateTimeFormatter.ofPattern("EEEE, MMMM d",locale))
            val weekday=day.dayOfWeek.getDisplayName(if(chosen) TextStyle.SHORT else TextStyle.NARROW,locale)
            addView(number(weekday,12,ink),-1,dp(20))
            addView(number(day.dayOfMonth.toString(),16,if(chosen) palette.onPrimary else ink).apply {
                if(chosen) background=RoundMark(palette.primary)
            },LinearLayout.LayoutParams(if(chosen) dp(34) else -1,dp(30)).apply { gravity=Gravity.CENTER })
            setOnClickListener { date=day; render() }
        },LinearLayout.LayoutParams(0,-2,weight))
        val items=slices(day,events)
        arrange(items,hour)
        val line=Paint()
        val column=object:FrameLayout(this) {
            init { setWillNotDraw(false) }
            override fun onDraw(c:Canvas) {
                if(chosen) c.drawColor(ColorUtils.setAlphaComponent(palette.primary,14))
                line.color=palette.outlineVariant
                line.alpha=120
                for(h in 0..23) c.drawLine(0f,(h*hour).toFloat(),width.toFloat(),(h*hour).toFloat(),line)
                c.drawLine(0f,0f,0f,height.toFloat(),line)
                if(day==today) {
                    val y=LocalTime.now().toSecondOfDay()*hour/3600f
                    line.color=palette.error
                    c.drawRect(0f,y,width.toFloat(),y+dp(2),line)
                }
            }
            override fun onMeasure(w:Int,h:Int) {
                val span=MeasureSpec.getSize(w)
                items.forEachIndexed { i,s ->
                    val params=getChildAt(24+i).layoutParams as LayoutParams
                    params.leftMargin=span*s.lane/s.lanes+dp(1)
                    params.width=maxOf(1,span/s.lanes-dp(2))
                }
                super.onMeasure(w,h)
            }
        }
        for(h in 0..23) {
            val at=day.atTime(h,0).atZone(ZoneId.systemDefault())
            column.addView(View(this).apply {
                tag="Slot $day $h"
                contentDescription="Add event, $day, ${time(at.millis())}"
                isEnabled=at.hour==h
                setOnClickListener {
                    date=day
                    draft=Event(title="",start=at.millis(),end=at.plusHours(1).millis())
                    render()
                }
            },FrameLayout.LayoutParams(-1,hour).apply { topMargin=h*hour })
        }
        for(slice in items) {
            val event=slice.event
            val height=slice.bottom-slice.top
            val compact=resources.configuration.screenWidthDp<360 && (!chosen || slice.lanes>1)
            val label=NativeText(this,ui.colors.pageControls,NativeTextStyle(sizeSp=if(compact) 10f else 12f,weight=600)).apply {
                tag=event.id
                text=event.title
                maxLines=maxOf(1,height/dp(16))
                ellipsize=TextUtils.TruncateAt.END
                gravity=Gravity.TOP or Gravity.START
                setPadding(dp(if(compact) 2 else 3),dp(2),dp(if(compact) 0 else 2),0)
                setTextColor(palette.surface)
                background=ColorDrawable(categoryColors[event.color])
                contentDescription="${event.title}, $day, ${time(event.start)} to ${time(event.end)}"
                setOnClickListener { date=day; editOccurrence(event) }
            }
            column.addView(label,FrameLayout.LayoutParams(-1,height).apply {
                topMargin=slice.top
            })
        }
        resize.add {
            arrange(items,hour)
            for(h in 0..23) {
                val slot=column.getChildAt(h).layoutParams as FrameLayout.LayoutParams
                slot.topMargin=h*hour
                slot.height=hour
            }
            items.forEachIndexed { i,slice ->
                val label=column.getChildAt(24+i) as NativeText
                val params=label.layoutParams as FrameLayout.LayoutParams
                params.topMargin=slice.top
                params.height=slice.bottom-slice.top
                val lines=maxOf(1,params.height/dp(16))
                if(label.maxLines!=lines) label.maxLines=lines
            }
        }
        if(day==today) nowColumn=column
        table.addView(column,LinearLayout.LayoutParams(0,24*hour,weight))
    }
    body.setPadding(edge,0,edge,dp(12))
    body.put(table)
    val first=events.firstOrNull { it.on(date) }?.let { maxOf(it.start,date.begin()) }
        ?: events.firstOrNull()?.let { maxOf(it.start,begin) }
    val preferred=when {
        first==null -> if(today==date) LocalTime.now().hour-2 else 8
        else -> first.local().hour-1
    }
    val offset=weekOffset ?: maxOf(0,preferred)*hour
    scroll.tag="Week scroll"
    // Several pinch samples may arrive before the next layout. Keep their subpixel
    // offset and apply it only once the resized content has its new scroll range.
    var pending:Float?=null
    table.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ ->
        pending?.let {
            pending=null
            scroll.scrollTo(0,it.roundToInt())
            weekOffset=scroll.scrollY
        }
    }
    val position=IntArray(2)
    weekZoom=zoom@{ factor,focusY ->
        if(!factor.isFinite() || factor<=0f) return@zoom
        weekScale=(weekScale*factor).coerceIn(.6f,2.5f)
        val next=hourHeight
        if(next==hour) return@zoom
        (root.parent as View).getLocationInWindow(position)
        val windowY=focusY+position[1]
        scroll.getLocationInWindow(position)
        val y=(windowY-position[1]).coerceIn(0f,scroll.height.toFloat())
        val at=((pending ?: scroll.scrollY.toFloat())+y)/hour
        pending=at*next-y
        hour=next
        for(h in 0..23) (rail.getChildAt(h).layoutParams as FrameLayout.LayoutParams).topMargin=h*hour
        resize.forEach { it() }
        for(i in 0 until table.childCount) {
            val child=table.getChildAt(i)
            child.layoutParams.height=24*hour
            child.requestLayout()
            child.invalidate()
        }
    }
    scroll.addOnLayoutChangeListener(object:View.OnLayoutChangeListener {
        override fun onLayoutChange(v:View,l:Int,t:Int,r:Int,b:Int,ol:Int,ot:Int,or:Int,ob:Int) {
            scroll.removeOnLayoutChangeListener(this)
            scroll.scrollTo(0,offset)
        }
    })
    scroll.setOnScrollChangeListener { _,_,y,_,_ -> weekOffset=y }
}
