package dev.mycal

import android.app.*
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.*
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.widget.doAfterTextChanged
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import smallthingz.ui.common.*
import smallthingz.ui.components.*
import smallthingz.ui.icons.MaterialRoundedIcon as Icon
import smallthingz.ui.text.NativeTypographyRole.*
import java.time.*
import java.time.format.*
import java.time.temporal.WeekFields
import java.util.*
import kotlin.math.*

fun Long.local() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())
fun ZonedDateTime.millis() = toInstant().toEpochMilli()
fun LocalDate.begin() = atStartOfDay(ZoneId.systemDefault()).millis()
fun Event.on(d: LocalDate) = start < d.plusDays(1).begin() && end > d.begin()
fun reminderText(n: Int) = when {
    n<0 -> "None"
    n==0 -> "At start"
    n%1440==0 -> "${n/1440} d before"
    n%60==0 -> "${n/60} h before"
    else -> "$n min before"
}

class MainActivity : ComponentActivity() {
    val store by lazy { EventStore(this) }
    val folder by lazy { Folder(applicationContext) }
    lateinit var ui: ScreenControls
    var date = LocalDate.now()
    var draft: Event? = null
    var settings = false
    var syncFailed = false
    var undo: Event? = null
    private val back by lazy { onBackPressedDispatcher.addCallback(this,false) { closePanel() } }
    private val tasks = Handler(Looper.getMainLooper())
    private var visible = false
    private val refresh = object : Runnable {
        override fun run() { sync(); tasks.postDelayed(this,60000) }
    }
    fun dp(n: Int) = (resources.displayMetrics.density*n).roundToInt()
    fun time(ms: Long) = android.text.format.DateFormat.getTimeFormat(this).format(Date(ms))
    private val categoryNames = listOf("Blue","Lavender","Mint","Rose","Amber")
    private val categoryColors by lazy {
        val dark=NativeThemeMode.SYSTEM.isDark(resources.configuration)
        listOf(220f,264f,165f,343f,34f).map {
            androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf(it,.62f,if(dark) .74f else .42f))
        }
    }
    fun column() = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    fun row() = LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
    fun LinearLayout.put(v: View, gap: Int=0) = addView(v,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(gap) })
    fun LinearLayout.flex(v: View, h: Int=-2) = addView(v,LinearLayout.LayoutParams(0,h,1f))
    fun command(label: String, filled: Boolean=false, action: ()->Unit) = with(ui) { (::button)(label,filled,true,action) }
    fun icon(g: Icon, label: String, action: ()->Unit) = ui.action(g,label,click=action).apply {
        accessibilityAction.tag=label
        bindStyle(ui.appearance.toolbars.action.copy(sizeDp=48f,glyphDp=if (g==Icon.Add) 34f else 24f))
    }
    fun closePanel() {
        currentFocus?.let { getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken,0) }
        settings=false
        draft=null
        render()
    }
    fun sync() {
        if (folder.uri==null) return
        val before=store.events()
        folder.sync { ok -> runOnUiThread {
            val changed=syncFailed == ok || before!=store.events()
            syncFailed=!ok
            if (visible && changed && draft==null) render()
        } }
    }
    val chooseFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree!=null) {
            syncFailed=runCatching { folder.link(tree) }.isFailure
            render()
            if (!syncFailed) sync()
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state!=null) {
            date=LocalDate.ofEpochDay(state.getLong("date"))
            settings=state.getBoolean("settings")
            @Suppress("DEPRECATION")
            draft=state.getSerializable("draft") as? Event
        } else open(intent)
        render()
    }
    private fun open(i: Intent) {
        val id=i.getStringExtra("eventId") ?: return
        val event=store.events().find { it.id==id } ?: return
        date=event.start.local().toLocalDate()
        draft=event
        settings=false
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); open(i); render() }
    override fun onSaveInstanceState(out: Bundle) {
        out.putLong("date",date.toEpochDay())
        out.putSerializable("draft",draft)
        out.putBoolean("settings",settings)
        super.onSaveInstanceState(out)
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<String>,grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        store.reconcile()
    }
    override fun onResume() {
        super.onResume()
        visible=true
        store.reconcile()
        if (draft==null) render()
        refresh.run()
    }
    override fun onPause() { visible=false; tasks.removeCallbacks(refresh); super.onPause() }
    override fun onDestroy() { ui.close(); super.onDestroy() }
    fun render(direction: Int=0) {
        if (::ui.isInitialized) ui.close()
        val mode=NativeThemeMode.SYSTEM
        val appearance=NativeUiAppearance(colorScheme=NativeColorScheme)
        ui=ScreenControls(this,mode,ControlTheme.resolve(this,mode,appearance))
        back.isEnabled=settings || draft!=null
        val root=column()
        val body=column().apply { setPadding(dp(16),dp(4),dp(16),dp(32)) }
        val toolbar=row().apply { setPaddingRelative(dp(12),dp(8),dp(10),dp(8)) }
        root.put(toolbar)
        undo?.takeIf { !settings && draft==null }?.let { event ->
            root.put(ui.row("Event deleted",accessory=command("Undo") {
                store.save(event); undo=null; render(); sync()
            }))
        }
        root.addView(ScrollView(this).apply { addView(body,-1,-2); isVerticalScrollBarEnabled=false },LinearLayout.LayoutParams(-1,0,1f))
        when {
            settings -> preferences(toolbar,body)
            draft!=null -> edit(toolbar,body,draft!!)
            else -> month(toolbar,body)
        }
        val outer=FrameLayout(this)
        outer.addView(root,FrameLayout.LayoutParams(if(resources.configuration.screenWidthDp>720) dp(720) else -1,-1,Gravity.CENTER_HORIZONTAL))
        ui.install(outer)
        if (direction!=0) {
            body.translationX=dp(44)*direction.toFloat()
            body.alpha=.45f
            body.animate().translationX(0f).alpha(1f).setDuration(180).start()
        }
    }
    private fun move(delta: Int) { date=date.plusMonths(delta.toLong()); render(delta) }
    private fun create() {
        val now=ZonedDateTime.now()
        val start=if (date==now.toLocalDate()) now.plusHours(1).withMinute(0).withSecond(0).withNano(0)
            else date.atTime(9,0).atZone(ZoneId.systemDefault())
        draft=Event(title="",start=start.millis(),end=start.plusHours(1).millis())
        render()
    }
    private fun month(bar: LinearLayout, body: LinearLayout) {
        val today=LocalDate.now()
        val events=store.events()
        val locale=resources.configuration.locales[0]
        val first=date.withDayOfMonth(1)
        val week=WeekFields.of(locale).firstDayOfWeek
        val start=first.minusDays(Math.floorMod(first.dayOfWeek.value-week.value,7).toLong())
        bar.flex(column().apply {
            setPadding(dp(8),0,0,0)
            put(ui.text(date.year.toString(),LABEL_LARGE,muted=true))
            put(ui.text(date.format(DateTimeFormatter.ofPattern("MMMM",locale)),HEADLINE_MEDIUM))
            contentDescription="Choose date"
            setOnClickListener { pickDate(date) { date=it; render() } }
        })
        bar.addView(icon(Icon.Settings,"Settings") { settings=true; render() })
        bar.addView(icon(Icon.Add,"Add event",::create))
        val grid=object : LinearLayout(this) {
            var x0=0f
            var y0=0f
            var swipe=false
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked==MotionEvent.ACTION_DOWN) { x0=e.x; y0=e.y; swipe=false }
                if (e.actionMasked==MotionEvent.ACTION_MOVE && abs(e.x-x0)>dp(18) && abs(e.x-x0)>abs(e.y-y0)) {
                    swipe=true
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                return swipe
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (!swipe) return super.onTouchEvent(e)
                if (e.actionMasked==MotionEvent.ACTION_UP && abs(e.x-x0)>dp(44)) move(if(e.x<x0) 1 else -1)
                return true
            }
        }.apply { orientation=LinearLayout.VERTICAL; setPadding(dp(4),dp(6),dp(4),dp(8)) }
        grid.put(row().apply {
            addView(icon(Icon.ArrowBack,"Previous month") { move(-1) })
            flex(command("Today") { date=today; render() })
            addView(icon(Icon.ArrowBack,"Next month") { move(1) }.apply { rotation=180f })
        })
        grid.put(row().apply {
            repeat(7) { i -> flex(number(week.plus(i.toLong()).getDisplayName(TextStyle.SHORT,locale),12,ui.colors.muted),dp(28)) }
        })
        val monthEnd=first.plusMonths(1).plusDays(7).begin()
        val monthStart=start.begin()
        val visibleEvents=events.filter { it.start<monthEnd && it.end>monthStart }
        val weeks=((first.toEpochDay()-start.toEpochDay()+date.lengthOfMonth()+6)/7).toInt()
        repeat(weeks) { w -> grid.put(row().apply {
            repeat(7) { i ->
                val d=start.plusDays((w*7+i).toLong())
                val from=d.begin()
                val to=d.plusDays(1).begin()
                val entries=visibleEvents.filter { it.start<to && it.end>from }
                val selected=d==date
                val ink=when {
                    selected -> ui.colors.onPrimary
                    d==today -> ui.colors.primary
                    d.month!=date.month -> ui.colors.outline
                    else -> ui.colors.ink
                }
                val cell=number(d.dayOfMonth.toString(),16,ink).apply {
                    tag=d.toString()
                    isSelected=selected
                    contentDescription=d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)) + if(entries.isEmpty()) "" else ", ${entries.size} events"
                    background=DayMark(if(selected || d==today) ui.colors.primary else null,selected,entries.take(3).map { categoryColors[it.color] })
                    setOnClickListener { date=d; render() }
                    setOnLongClickListener { date=d; create(); true }
                }
                flex(cell,dp(if(resources.configuration.screenHeightDp<740) 44 else 50))
            }
        }) }
        body.put(ui.group(grid))
        val active=visibleEvents.filter { it.on(date) }
        val tomorrow=date.plusDays(1).begin()
        val upcoming=events.asSequence().filter { it.start>=tomorrow }.take(12).toList()
        body.put(ui.text(date.format(DateTimeFormatter.ofPattern("EEE, MMM d",locale)),TITLE_LARGE),22)
        if (active.isEmpty()) body.put(command("Add event",true,::create),12)
        active.forEach { body.put(eventCard(it),10) }
        if (upcoming.isNotEmpty()) {
            body.put(ui.text("Upcoming",TITLE_MEDIUM,muted=true),22)
            upcoming.forEach { body.put(eventCard(it,true),10) }
        }
    }
    fun number(s:String,size:Int,ink:Int) = NativeText(this,ui.colors.pageControls,NativeTextStyle(sizeSp=size.toFloat(),weight=550)).apply {
        text=s; gravity=Gravity.CENTER; setTextColor(ink); maxLines=1
    }
    private fun eventCard(event: Event, future: Boolean=false): View {
        val end=event.end.local()
        val dates=if(future || event.start<date.begin()) event.start.local().format(DateTimeFormatter.ofPattern("MMM d · ")) else ""
        val until=if(end.toLocalDate()==event.start.local().toLocalDate()) "" else end.format(DateTimeFormatter.ofPattern("MMM d "))
        val range=dates+time(event.start)+" – "+until+time(event.end)
        val reminder=if(event.reminder<0) null else ui.text(reminderText(event.reminder),LABEL_MEDIUM,muted=true)
        val content=row().apply {
            setPadding(dp(14),dp(6),dp(12),dp(6))
            addView(View(context).apply { background=RoundMark(categoryColors[event.color]) },dp(5),dp(44))
            flex(ui.row(event.title,range,reminder) { draft=event; render() }.apply { tag=event.id })
        }
        return ui.group(content)
    }
    private inner class DayMark(val ink:Int?,val filled:Boolean,val dots:List<Int>): Drawable() {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(c: Canvas) {
            val x=bounds.exactCenterX()
            val y=bounds.exactCenterY()
            val radius=minOf(x,y,dp(22).toFloat())-dp(1)
            ink?.let {
                paint.color=it
                paint.style=if(filled) Paint.Style.FILL else Paint.Style.STROKE
                paint.strokeWidth=dp(1).toFloat()
                c.drawCircle(x,y,radius,paint)
            }
            paint.style=Paint.Style.FILL
            dots.forEachIndexed { i,color ->
                paint.color=if(filled) ui.colors.onPrimary else color
                c.drawCircle(x+(i-(dots.size-1)*.5f)*dp(6),y+radius*.68f,dp(2).toFloat(),paint)
            }
        }
        override fun setAlpha(a:Int) { paint.alpha=a }
        override fun setColorFilter(f:ColorFilter?) { paint.colorFilter=f }
        @Deprecated("Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
    }
    fun pickDate(day:LocalDate, change:(LocalDate)->Unit) {
        DatePickerDialog(this,{ _,y,m,d -> change(LocalDate.of(y,m+1,d)) },day.year,day.monthValue-1,day.dayOfMonth).show()
    }
    private fun edit(bar:LinearLayout, body:LinearLayout, event:Event) {
        val stored=store.events().find { it.id==event.id }
        val title=ui.field("Event title").apply {
            tag="Title"
            filters=arrayOf(android.text.InputFilter.LengthFilter(160))
            setText(event.title)
            doAfterTextChanged { draft=draft?.copy(title=it.toString()) }
        }
        bar.addView(icon(Icon.Close,"Cancel",::closePanel))
        bar.flex(ui.text(if(stored==null) "New event" else "Edit event",TITLE_LARGE))
        bar.addView(command("Save",true) {
            val value=draft ?: return@command
            if (value.title.isBlank()) { title.error="Enter a title"; title.requestFocus(); return@command }
            if (value.end<=value.start) return@command
            store.save(value.copy(title=value.title.trim()))
            date=value.start.local().toLocalDate()
            undo=null
            closePanel()
            sync()
            if (value.reminder>=0 && Build.VERSION.SDK_INT>=33 && !getSystemService(NotificationManager::class.java)!!.areNotificationsEnabled())
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),1)
        }.apply { tag="Save" })
        body.put(title,10)
        fun update(start:Boolean, at:ZonedDateTime) {
            val live=draft ?: return
            val ms=at.millis()
            draft=if(start) live.copy(start=ms,end=ms+(live.end-live.start).coerceAtLeast(60000))
                  else live.copy(end=ms)
            render()
        }
        fun whenRow(start:Boolean):View {
            val ms=if(start) event.start else event.end
            val at=ms.local()
            return ui.row(if(start) "Starts" else "Ends",at.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")),
                command(time(ms)) {
                    TimePickerDialog(this,{ _,h,m -> update(start,at.withHour(h).withMinute(m)) },
                        at.hour,at.minute,android.text.format.DateFormat.is24HourFormat(this)).show()
                }) { pickDate(at.toLocalDate()) { update(start,it.atTime(at.toLocalTime()).atZone(at.zone)) } }
        }
        body.put(ui.group(whenRow(true),whenRow(false)),14)
        if (event.end<=event.start) body.put(ui.text("End must be after start"),8)
        val reminders=listOf(-1,0,5,10,15,30,60,120,1440,10080)
        body.put(ui.group(ui.row("Reminder",reminderText(event.reminder)) {
            val choices=column()
            val popup=PopupWindow(choices,dp(210),-2,true)
            reminders.forEach { n -> choices.put(command(reminderText(n),n==event.reminder) {
                popup.dismiss()
                draft=draft?.copy(reminder=n)
                render()
            }) }
            popup.contentView=ScrollView(this).apply {
                addView(ui.group(choices),-1,-2)
            }
            popup.elevation=dp(8).toFloat()
            popup.isOutsideTouchable=true
            popup.showAtLocation(body,Gravity.CENTER,0,0)
        }),12)
        body.put(row().apply {
            categoryColors.forEachIndexed { i,color ->
                val cell=FrameLayout(context).apply {
                    contentDescription=categoryNames[i]
                    isSelected=i==event.color
                    addView(number(if (isSelected) "✓" else "",18,ui.colors.surface).apply {
                        background=RoundMark(color)
                    },FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER))
                    setOnClickListener { draft=draft?.copy(color=i); render() }
                }
                flex(cell,dp(54))
            }
        },10)
        body.put(ui.field("Notes").apply {
            setSingleLine(false)
            maxLines=6
            filters=arrayOf(android.text.InputFilter.LengthFilter(4096))
            setText(event.notes)
            doAfterTextChanged { draft=draft?.copy(notes=it.toString()) }
        },10)
        if (stored!=null) body.put(command("Delete event") {
            store.delete(stored)
            undo=stored
            closePanel()
            sync()
            tasks.postDelayed({ if(undo===stored) { undo=null; if(visible && draft==null && !settings) render() } },10000)
        }.apply { tag="Delete" },20)
    }
    private fun preferences(bar:LinearLayout,body:LinearLayout) {
        bar.addView(icon(Icon.ArrowBack,"Back",::closePanel))
        bar.flex(ui.text("Settings",HEADLINE_SMALL))
        val linked=folder.uri!=null
        val status=when { syncFailed -> "Folder unavailable"; linked -> "Linked"; else -> "Link folder" }
        body.put(ui.group(ui.row("MySync",status,icon(Icon.Folder,"Choose folder") { chooseFolder.launch(null) }) {
            if(linked) sync() else chooseFolder.launch(null)
        }),14)
        body.put(ui.text("Use a private MySync folder. Linking merges all event history, including deleted events.",BODY_MEDIUM,singleLine=false,muted=true),10)
        if(linked) body.put(command("Disconnect") { folder.link(null); syncFailed=false; render() })
        body.put(ui.group(ui.row("Notifications") {
            startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName))
        }),16)
        if(!store.exact) body.put(ui.group(ui.row("Allow exact reminders") {
            startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,android.net.Uri.parse("package:$packageName")))
        }),12)
    }
}
class RoundMark(ink:Int): Drawable() {
    private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=ink }
    override fun draw(c:Canvas) { val r=bounds.width()/2f; c.drawRoundRect(RectF(bounds),r,r,p) }
    override fun setAlpha(a:Int) { p.alpha=a }
    override fun setColorFilter(f:ColorFilter?) { p.colorFilter=f }
    @Deprecated("Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
}
