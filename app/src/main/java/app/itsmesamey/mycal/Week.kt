package app.itsmesamey.mycal

import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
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

// Foreground keeps the marker above event blocks, including during pinch zoom.
private fun MainActivity.showNow(grid:LinearLayout, today:LocalDate, index:Int, full:Boolean) {
    val palette=ui.colors
    val format=DateTimeFormatter.ofPattern(if(full) "HH:mm" else "h:mma",resources.configuration.locales[0])
    val pen=Paint(number("",12,palette.onError).paint).apply {
        textAlign=Paint.Align.CENTER
        textSize=minOf(textSize,dp(12).toFloat())
    }
    val half=dp(10).toFloat()
    val radius=dp(5).toFloat()
    val stroke=maxOf(1f,resources.displayMetrics.density*.6f)
    grid.foreground=object:Drawable() {
        override fun draw(canvas:Canvas) {
            val now=LocalDateTime.now()
            if(now.toLocalDate()!=today || grid.height==0) return
            val hour=grid.height/24f
            val y=(now.hour+now.minute/60f)*hour
            val gutter=grid.getChildAt(0).width.toFloat()
            val dot=grid.getChildAt(index+1).left.toFloat()+radius
            val center=y.coerceIn(half,grid.height-half)
            // Mask the complete hour label when the minute badge overlaps it.
            pen.color=palette.surface
            for(h in now.hour..minOf(23,now.hour+1)) {
                val labelY=maxOf(half,h*hour)
                if(kotlin.math.abs(center-labelY)<2*half)
                    canvas.drawRect(0f,labelY-half,gutter,labelY+half,pen)
            }
            pen.color=palette.error
            canvas.drawRect(gutter,y-stroke,grid.width.toFloat(),y+stroke,pen)
            canvas.drawCircle(dot,y,radius,pen)
            canvas.drawRoundRect(0f,center-half,gutter,center+half,radius,radius,pen)
            pen.color=palette.onError
            val label=now.format(format)
            pen.textScaleX=1f
            pen.textScaleX=minOf(1f,(gutter-4*stroke)/pen.measureText(label))
            canvas.drawText(label,gutter/2f,center-(pen.ascent()+pen.descent())/2f,pen)
        }
        override fun setAlpha(alpha:Int) {}
        override fun setColorFilter(filter:ColorFilter?) {}
        @Deprecated("Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
    }
    nowColumn=grid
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
    val gutter=dp(44)
    val edge=dp(8)
    val palette=ui.colors
    val names=row().apply { setPadding(edge,0,edge,dp(4)) }
    val table=swipeGrid().apply { tag="Week grid"; layoutDirection=View.LAYOUT_DIRECTION_LTR }
    names.layoutDirection=View.LAYOUT_DIRECTION_LTR
    val rail=FrameLayout(this)
    val full=android.text.format.DateFormat.is24HourFormat(this)
    val hourFormat=DateTimeFormatter.ofPattern(if(full) "HH:mm" else "h a",locale)
    for(h in 0..23) {
        val label=LocalTime.of(h,0).format(hourFormat)
        rail.addView(number(label,11,palette.muted).apply {
            if(h>0) translationY=-dp(10).toFloat()
            setAutoSizeTextTypeUniformWithConfiguration(8,11,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        },FrameLayout.LayoutParams(-1,dp(20)).apply { topMargin=h*hour })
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
            val badge=number(day.dayOfMonth.toString(),16,if(chosen) palette.onPrimary else ink).apply {
                if(chosen) background=RoundMark(palette.primary)
            }
            fun sizeBadge() {
                val scale=1f-((weekScale-1f)/1.5f).coerceIn(0f,1f)*.31f
                badge.scaleX=scale
                badge.scaleY=scale
            }
            sizeBadge()
            resize.add { sizeBadge() }
            addView(badge,LinearLayout.LayoutParams(if(chosen) dp(30) else -1,dp(30)).apply { gravity=Gravity.CENTER })
            setOnClickListener {
                if(day==date) return@setOnClickListener
                weekOffset=scroll.scrollY
                date=day
                render()
                window.decorView.findViewWithTag<View>(day.toString())?.apply {
                    scaleX=.86f
                    scaleY=.86f
                    animate().scaleX(1f).scaleY(1f).setDuration(170).start()
                }
            }
        },LinearLayout.LayoutParams(0,-2,weight))
        val items=slices(day,events)
        arrange(items,hour)
        val line=Paint()
        val column=object:FrameLayout(this) {
            init { setWillNotDraw(false) }
            override fun onDraw(c:Canvas) {
                if(chosen) c.drawColor(ColorUtils.setAlphaComponent(palette.primary,14))
                line.color=palette.outlineVariant
                line.alpha=86
                for(h in 0..23) c.drawLine(0f,(h*hour).toFloat(),width.toFloat(),(h*hour).toFloat(),line)
                c.drawLine(0f,0f,0f,height.toFloat(),line)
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
        table.addView(column,LinearLayout.LayoutParams(0,24*hour,weight))
    }
    if(today in days) showNow(table,today,days.indexOf(today),full)
    body.setPadding(edge,0,edge,dp(12))
    body.put(table)
    val first=events.firstOrNull { it.on(date) }?.let { maxOf(it.start,date.begin()) }
        ?: events.firstOrNull()?.let { maxOf(it.start,begin) }
    val preferred=when {
        first==null -> if(today==date) LocalTime.now().hour-2 else 8
        else -> first.local().hour-1
    }
    val offset=weekOffset ?: maxOf(0,preferred*hour-dp(12))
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
