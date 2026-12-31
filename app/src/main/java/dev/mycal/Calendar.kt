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
    n==10080 -> "1 week before"
    n==1440 -> "1 day before"
    n%1440==0 -> "${n/1440} days before"
    n%60==0 -> "${n/60} h before"
    else -> "$n min before"
}

class MainActivity : ComponentActivity() {
    val store by lazy { EventStore(this) }
    val folder by lazy { Folder(applicationContext) }
    lateinit var ui: ScreenControls
    var date = LocalDate.now()
    var weekly = false
    internal var monthScale=1f
    internal var weekScale=1f
    internal var weekZoom: ((Float,Float)->Unit)?=null
    private var revealDay=false
    private var resizeMonth: (() -> Unit)?=null
    internal fun scaleCalendar(factor:Float, focusY:Float) {
        if (weekly) weekZoom?.invoke(factor,focusY) else {
            monthScale=(monthScale*factor).coerceIn(1f,3f)
            resizeMonth?.invoke()
        }
    }
    internal fun finishZoom() {
        getPreferences(MODE_PRIVATE).edit().putFloat("monthScale",monthScale).putFloat("weekScale",weekScale).apply()
    }
    var weekOffset: Int? = null
    internal var nowColumn: View? = null
    private var renderedDay = LocalDate.now()
    var draft: Event? = null
    var settings = false
    var syncFailed = false
    var undo: Event? = null
    private var picker: DropdownGroup? = null
    private val fields=mutableListOf<AutoCloseable>()
    private val back by lazy { onBackPressedDispatcher.addCallback(this,false) {
        if (picker?.isExpanded == true) picker?.dismiss() else closePanel()
    } }
    private val tasks = Handler(Looper.getMainLooper())
    private var visible = false
    private val refresh = object : Runnable {
        override fun run() {
            if (!settings && draft==null && LocalDate.now()!=renderedDay) render()
            nowColumn?.invalidate()
            sync()
            tasks.postDelayed(this,60000-System.currentTimeMillis()%60000)
        }
    }
    fun dp(n: Int) = (resources.displayMetrics.density*n).roundToInt()
    fun time(ms: Long) = android.text.format.DateFormat.getTimeFormat(this).format(Date(ms))
    private val categoryNames = listOf("Blue","Lavender","Mint","Rose","Amber")
    private val themeMode get() = NativeThemeMode.valueOf(getPreferences(MODE_PRIVATE).getString("theme","SYSTEM")!!)
    private val darkEvents by lazy { themeMode.isDark(resources.configuration) }
    internal val categoryColors by lazy {
        fun tone(hue: Float, saturation: Float, light: Float, dark: Float) =
            androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf(hue, saturation, if (darkEvents) dark else light))
        // The stored color index is shared with desktop and all occurrences of a series.
        listOf(tone(218f,.82f,.46f,.72f), tone(260f,.60f,.50f,.76f),
            tone(164f,.85f,.24f,.62f), tone(351f,.70f,.45f,.73f), tone(31f,.96f,.33f,.66f))
    }
    internal val categoryTints by lazy {
        categoryColors.map { androidx.core.graphics.ColorUtils.blendARGB(ui.colors.surface, it, if (darkEvents) .23f else .15f) }
    }
    fun column() = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    fun row() = LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
    fun LinearLayout.put(v: View, gap: Int=0) = addView(v,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(gap) })
    fun LinearLayout.flex(v: View, h: Int=-2) = addView(v,LinearLayout.LayoutParams(0,h,1f))
    fun command(label: String, filled: Boolean=false, action: ()->Unit) = with(ui) { (::button)(label,filled,true,action) }
    fun icon(g: Icon, label: String, action: ()->Unit) = ui.action(g,label,click=action).apply {
        accessibilityAction.tag=label
    }
    fun closePanel() {
        currentFocus?.let { getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken,0) }
        settings=false
        draft=null
        render()
    }
    fun sync(done: (() -> Unit)? = null) {
        val tree=folder.uri ?: return
        val before=store.events()
        folder.sync { ok -> runOnUiThread {
            if (folder.uri!=tree || isDestroyed) return@runOnUiThread
            val changed=syncFailed == ok || before!=store.events()
            syncFailed=!ok
            if (visible && changed && draft==null) render()
            done?.invoke()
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
        val prefs=getPreferences(MODE_PRIVATE)
        monthScale=prefs.getFloat("monthScale",1f)
        weekScale=prefs.getFloat("weekScale",1f)
        if (state!=null) {
            date=LocalDate.ofEpochDay(state.getLong("date"))
            weekly=state.getBoolean("weekly")
            weekOffset=state.getInt("weekOffset",-1).takeIf { it>=0 }
            settings=state.getBoolean("settings")
            @Suppress("DEPRECATION")
            draft=state.getSerializable("draft") as? Event
        } else {
            weekly=getPreferences(MODE_PRIVATE).getBoolean("weekly",false)
            open(intent)
        }
        render()
    }
    private fun open(i: Intent) {
        val id=i.getStringExtra("eventId") ?: return
        val event=store.events().find { it.id==id } ?: return
        val requested=i.getLongExtra("occurrenceStart",event.start)
        val occurrence=if (event.repeat==null) event else
            event.startsFrom(requested).firstOrNull()?.takeIf { i.hasExtra("occurrenceStart") && it.start==requested }
                ?: listOf(event).upcoming(System.currentTimeMillis(),1).firstOrNull() ?: event
        date=occurrence.start.local().toLocalDate()
        focusWeekEvent(occurrence.start)
        draft=event
        settings=false
    }
    internal fun editOccurrence(occurrence:Event) {
        draft=store.events().firstOrNull { it.id==occurrence.id } ?: return
        if (!occurrence.on(date)) date=occurrence.start.local().toLocalDate()
        render()
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); open(i); render() }
    override fun onSaveInstanceState(out: Bundle) {
        out.putLong("date",date.toEpochDay())
        out.putBoolean("weekly",weekly)
        out.putInt("weekOffset",weekOffset ?: -1)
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
    override fun onStop() { picker?.dismiss(); super.onStop() }
    private fun release() {
        dismissPicker()
        fields.forEach { it.close() }
        fields.clear()
        picker?.close()
        picker=null
        if (::ui.isInitialized) ui.close()
    }
    override fun onDestroy() { release(); super.onDestroy() }
    fun render(direction: Int=0) {
        release()
        nowColumn=null
        weekZoom=null
        resizeMonth=null
        renderedDay=LocalDate.now()
        ui=ScreenControls(this,themeMode)
        back.isEnabled=settings || draft!=null
        val root=column()
        val body=column().apply { setPadding(dp(16),dp(4),dp(16),dp(32)) }
        val toolbar=row().apply { setPaddingRelative(dp(12),dp(8),dp(10),dp(8)) }
        root.put(toolbar)
        undo?.takeIf { !settings && draft==null }?.let { event ->
            root.put(ui.row(if(event.repeat==null) "Event deleted" else "Series deleted",accessory=command("Undo") {
                store.save(event); undo=null; render(); sync()
            }.apply { tag="Undo" }))
        }
        val scroll=ScrollView(this).apply { addView(body,-1,-2); isVerticalScrollBarEnabled=false }
        when {
            settings -> preferences(toolbar,body)
            draft!=null -> edit(toolbar,body,draft!!)
            else -> {
                calendarBar(toolbar)
                if(weekly) week(root,body,scroll) else month(body,scroll)
            }
        }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val outer=if (!settings && draft==null) zoomHost() else FrameLayout(this)
        outer.addView(root,FrameLayout.LayoutParams(if(resources.configuration.screenWidthDp>720) dp(720) else -1,-1,Gravity.CENTER_HORIZONTAL))
        ui.install(outer)
        if (direction!=0) {
            body.translationX=dp(44)*direction.toFloat()
            body.alpha=.45f
            body.animate().translationX(0f).alpha(1f).setDuration(180).start()
        }
    }
    internal fun changeView(week:Boolean) {
        if (week==weekly) return
        weekly=week
        getPreferences(MODE_PRIVATE).edit().putBoolean("weekly",week).apply()
        weekOffset=null
        render()
    }
    internal fun move(delta: Int) {
        date=if (weekly) date.plusWeeks(delta.toLong()) else date.plusMonths(delta.toLong())
        render(delta)
    }
    private fun create() {
        val now=ZonedDateTime.now()
        val start=if (date==now.toLocalDate()) now.plusHours(1).withMinute(0).withSecond(0).withNano(0)
            else date.atTime(9,0).atZone(ZoneId.systemDefault())
        draft=Event(title="",start=start.millis(),end=start.plusHours(1).millis())
        render()
    }
    private fun calendarBar(bar: LinearLayout) {
        val locale=resources.configuration.locales[0]
        bar.flex(column().apply {
            setPadding(dp(8),0,0,0)
            put(ui.text(date.year.toString(),LABEL_LARGE,muted=true))
            val compact=resources.configuration.screenWidthDp<380
            val from=date.with(WeekFields.of(locale).dayOfWeek(),1)
            val to=from.plusDays(6)
            val crosses=weekly && from.month!=to.month
            val fmt=DateTimeFormatter.ofPattern(if(compact || crosses) "MMM" else "MMMM",locale)
            val month=if(crosses) "${from.format(fmt)} / ${to.format(fmt)}" else date.format(fmt)
            put(ui.text(month,if(crosses) TITLE_MEDIUM else if(compact) HEADLINE_SMALL else HEADLINE_MEDIUM))
            contentDescription="Choose date"
            tag="Choose date"
            setOnClickListener { pickDate(date,true) { date=it; weekOffset=null; render() } }
        })
        val mode=if(weekly) "Month" else "Week"
        bar.addView(command(mode) {
            changeView(!weekly)
        }.apply {
            tag=mode
            contentDescription="Show ${mode.lowercase()} view"
        },LinearLayout.LayoutParams(-2,-2).apply { marginEnd=dp(if(resources.configuration.screenWidthDp<360) 6 else 16) })
        bar.addView(icon(Icon.Settings,"Settings") { settings=true; render() })
        bar.addView(icon(Icon.Add,"Add event",::create))
    }
    internal fun swipeGrid(): LinearLayout = object : LinearLayout(this) {
            private val rule=Paint().apply { color=ui.colors.outlineVariant; strokeWidth=maxOf(1f,dp(1)*.55f) }
            override fun dispatchDraw(canvas:Canvas) {
                if (orientation==VERTICAL && monthScale>1f) {
                    rule.alpha=(minOf(1f,monthScale-1f)*130).roundToInt()
                    for (i in 3 until childCount) {
                        val y=getChildAt(i).top.toFloat()
                        canvas.drawLine(paddingLeft.toFloat(),y,(width-paddingRight).toFloat(),y,rule)
                    }
                }
                super.dispatchDraw(canvas)
            }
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
        }
    private fun month(body: LinearLayout,scroll:ScrollView) {
        val today=LocalDate.now()
        val events=store.events()
        val locale=resources.configuration.locales[0]
        val first=date.withDayOfMonth(1)
        val week=WeekFields.of(locale).firstDayOfWeek
        val start=first.minusDays(Math.floorMod(first.dayOfWeek.value-week.value,7).toLong())
        val grid=swipeGrid().apply { orientation=LinearLayout.VERTICAL; setPadding(dp(4),dp(6),dp(4),dp(8)) }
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
        val visibleEvents=events.inWindow(monthStart,monthEnd)
        val weeks=((first.toEpochDay()-start.toEpochDay()+date.lengthOfMonth()+6)/7).toInt()
        val cells=mutableListOf<(Int)->Unit>()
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
                val cell=column().apply {
                    tag=d.toString()
                    isSelected=selected
                    contentDescription=d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)) + if(entries.isEmpty()) "" else ", ${entries.size} events"
                    setOnClickListener {
                        date=d
                        revealDay=monthScale>2f
                        render()
                    }
                    setOnLongClickListener { date=d; create(); true }
                }
                flex(cell,dp(48))
                cells+=monthCell(cell,d,ink,selected || d==today,entries)
            }
        }) }
        body.put(ui.group(grid))
        val compact=dp(if(resources.configuration.screenHeightDp<740) 44 else 50)
        var previous=0
        fun resize() {
            val available=scroll.height-dp(4)-grid.paddingTop-grid.paddingBottom-grid.getChildAt(0).height-grid.getChildAt(1).height
            val full=maxOf(dp(60),available/weeks)
            val height=compact+((full-compact)*(monthScale-1f)*.5f).roundToInt()
            if (height!=previous) {
                cells.forEach { it(height) }
                previous=height
            }
        }
        resizeMonth=::resize
        scroll.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> resize() }
        resize()
        if (revealDay) {
            revealDay=false
            scroll.post { scroll.smoothScrollTo(0,grid.height-dp(50)) }
        }
        val active=visibleEvents.filter { it.on(date) }
        val tomorrow=date.plusDays(1).begin()
        val upcoming=events.upcoming(tomorrow,12,ongoing=false)
        body.put(ui.text(date.format(DateTimeFormatter.ofPattern("EEEE d",locale)),TITLE_LARGE),16)
        if (active.isEmpty()) body.put(command("Add event",true,::create),12)
        active.forEach { body.put(eventCard(it),10) }
        if (upcoming.isNotEmpty()) {
            body.put(ui.text("Upcoming",TITLE_MEDIUM,muted=true),22)
            upcoming.forEach { body.put(eventCard(it,true),10) }
        }
    }
    private fun monthCell(cell:LinearLayout,day:LocalDate,ink:Int,marked:Boolean,entries:List<Event>):(Int)->Unit {
        val badge=number(day.dayOfMonth.toString(),16,ink).apply {
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        cell.addView(badge,-1,dp(44))
        val mark=if(marked) ui.colors.primary else null
        val dots=DayMark(mark,cell.isSelected,entries.take(3).map { categoryColors[it.color] })
        val plain=DayMark(mark,cell.isSelected,emptyList())
        val gap=dp(2)
        val strip=maxOf(dp(18),android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,15f,resources.displayMetrics).roundToInt())
        val head=dp(36)
        var capacity=-1
        return { height ->
            cell.layoutParams=cell.layoutParams.apply { this.height=height }
            val slots=((height-head)/(strip+gap)).coerceIn(0,entries.size)
            val detailed=height>=head+strip+gap
            badge.layoutParams=badge.layoutParams.apply { this.height=if(detailed) head else height }
            badge.background=if(detailed) plain else dots
            if(capacity!=slots) {
                capacity=slots
                cell.removeViews(1,cell.childCount-1)
                repeat(slots) { i ->
                    val e=entries[i]
                    val more=i==slots-1 && entries.size>slots
                    val title=if(more) "+${entries.size-i}" else e.title
                    val label=number(title,11,if(more) ui.colors.muted else ui.colors.surface).apply {
                        includeFontPadding=false
                        ellipsize=android.text.TextUtils.TruncateAt.END
                        setPadding(gap,0,gap,0)
                        if(!more) {
                            background=android.graphics.drawable.ColorDrawable(categoryColors[e.color])
                            setOnClickListener { editOccurrence(e) }
                            contentDescription=e.title+", "+time(e.start)
                        }
                    }
                    cell.addView(label,LinearLayout.LayoutParams(-1,strip).apply { setMargins(gap,0,gap,gap) })
                }
            }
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
            flex(ui.row(event.title,range,reminder) { editOccurrence(event) }.apply {
                tag=event.id
                detailView.maxLines=2
                titleView.maxLines=2
            })
        }
        return ui.group(content)
    }
    // Picker windows share the active SmallThingz appearance.
    private var modal: NativeFloatingDialog?=null
    private val pickerLeases=mutableListOf<AutoCloseable>()
    internal fun ownPicker(item:AutoCloseable) { pickerLeases.add(item) }

    private fun dismissPicker() {
        val active=modal
        modal=null
        active?.dismiss()
        pickerLeases.forEach { it.close() }
        pickerLeases.clear()
    }

    private fun showPicker(content:()->View) {
        dismissPicker()
        currentFocus?.let { getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken,0) }
        val anchor=findViewById<View>(android.R.id.content)
        modal=NativeFloatingDialog(anchor,resources.displayMetrics.density,::dismissPicker,NativeDialogEdge.BOTTOM) { _,_,_ ->
            val scroll=ScrollView(this).apply {
                addView(content().apply { setPadding(dp(8),dp(8),dp(8),dp(8)) },-1,-2)
            }
            val holder=FrameLayout(this).apply {
                val bars=androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout()
                val safe=androidx.core.view.ViewCompat.getRootWindowInsets(anchor)?.getInsets(bars) ?: androidx.core.graphics.Insets.NONE
                setPadding(dp(12)+safe.left,dp(8),dp(12)+safe.right,dp(12)+safe.bottom)
                addView(ui.group(scroll),FrameLayout.LayoutParams(minOf(dp(420),resources.displayMetrics.widthPixels-dp(24)),-2,Gravity.CENTER_HORIZONTAL))
            }
            NativeFloatingDialogContent(holder,bindWindowAccessibility={},dispose={})
        }.also { it.show() }
    }

    fun pickDate(day:LocalDate, jump:Boolean=false, change:(LocalDate)->Unit) {
        showPicker { dateControl(day,jump) { dismissPicker(); change(it) } }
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
    private fun <T> choice(content:DropdownContent<T>, change:(T)->Unit):View {
        val group=picker ?: DropdownGroup(ui.theme,{ findViewById(android.R.id.content) },{ !isFinishing },
            DropdownSelectionPolicy.EXPLICIT,DropdownDismissPolicy.CANCEL).also { picker=it }
        lateinit var field:DropdownField<T>
        field=group.field(this,content) { value ->
            field.bind(content.copy(selected=value))
            change(value)
        }
        fields.add(field)
        return field.view.apply { tag=content.label }
    }
    private fun edit(bar:LinearLayout, body:LinearLayout, event:Event) {
        val stored=store.events().find { it.id==event.id }
        val title=ui.field("Title").apply {
            tag="Title"
            filters=arrayOf(android.text.InputFilter.LengthFilter(160))
            setText(event.title)
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            doAfterTextChanged {
                if (!it.isNullOrBlank()) error=null
                draft=draft?.copy(title=it.toString())
            }
        }
        bar.addView(icon(Icon.Close,"Cancel",::closePanel))
        val series=stored?.repeat!=null
        val invalidUntil=event.until?.let { LocalDate.parse(it)<event.start.local().toLocalDate() }==true
        bar.flex(ui.text(if(series) "Edit series" else if(stored==null) "New event" else "Edit event",TITLE_LARGE))
        val save=command("Save",true) {
            val value=draft ?: return@command
            if (value.title.isBlank()) { title.error="Enter a title"; title.requestFocus(); return@command }
            if (value.end<=value.start || invalidUntil) return@command
            store.save(value.copy(title=value.title.trim()))
            if (!series || value.repeat==null || listOf(value).inWindow(date.begin(),date.plusDays(1).begin()).isEmpty())
                date=value.start.local().toLocalDate()
            if (stored?.start!=value.start) focusWeekEvent(value.start)
            undo=null
            closePanel()
            sync()
            if (value.reminder>=0 && Build.VERSION.SDK_INT>=33 && !getSystemService(NotificationManager::class.java)!!.areNotificationsEnabled())
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),1)
        }.apply {
            tag="Save"
            if(event.end<=event.start || invalidUntil) bind("Save",false,ui.colors.buttonPalette)
        }
        bar.addView(save)
        body.put(title,4)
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
            val kind=if (start) "Starts" else "Ends"
            val dateText=at.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy"))
            val sameDay=!start && at.toLocalDate()==event.start.local().toLocalDate()
            return ui.row(kind,if (sameDay) null else dateText,
                command(time(ms)) {
                    showPicker { timeControl(at) { dismissPicker(); update(start,it) } }
                }.apply { tag="$kind time"; contentDescription="$kind at ${time(ms)}" }) {
                pickDate(at.toLocalDate()) { update(start,it.atTime(at.toLocalTime()).atZone(at.zone)) }
            }.apply {
                tag="$kind date"
                contentDescription="Change date, $kind $dateText"
                detailView.maxLines=2
            }
        }
        body.put(ui.group(whenRow(true),whenRow(false)),10)
        if (event.end<=event.start) body.put(ui.text("End must be after start",BODY_MEDIUM).apply {
            setTextColor(ui.colors.error)
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        },6)
        val options=sortedSetOf(-1,0,5,10,15,30,60,120,1440,10080,event.reminder)
        body.put(choice(DropdownContent("Reminder",event.reminder,options.toList(),::reminderText)) {
            draft=draft?.copy(reminder=it)
        },10)
        val repeats=DropdownContent("Repeat",event.repeat.orEmpty(),listOf("")+frequencies.keys) {
            it.ifEmpty { "Never" }.replaceFirstChar { c -> c.uppercase() }
        }
        body.put(choice(repeats) { frequency ->
            draft=draft?.copy(repeat=frequency.ifEmpty { null },until=draft?.until?.takeIf { frequency.isNotEmpty() })
            render()
        },10)
        if(event.repeat!=null) {
            val last=event.until?.let(LocalDate::parse)
            val clear=last?.let { icon(Icon.Close,"Clear end date") { draft=draft?.copy(until=null); render() } }
            body.put(ui.group(ui.row("Repeat until",last?.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")) ?: "No end date",clear) {
                pickDate(last ?: event.start.local().toLocalDate()) { day ->
                    draft=draft?.copy(until=day.toString())
                    render()
                }
            }.apply { tag="Repeat until" }),8)
            if (invalidUntil) body.put(ui.text("Choose the start date or later",BODY_MEDIUM).apply {
                setTextColor(ui.colors.error)
            },6)
        }
        val swatches=NativeSwatchGrid(this,ui.colors.settingsControls,swatchSizeDp=36f,fillEqualCells=true).apply {
            val options=categoryColors.mapIndexed { i,color ->
                NativeSwatchChoice(i.toString(),categoryNames[i],categoryTints[i],color)
            }
            bindSwatches(options,event.color.toString())
            categoryNames.forEachIndexed { i,name -> choiceView(i.toString())?.tag=name }
            onSelectionRequest={ id ->
                draft=draft?.copy(color=id.toInt())
                bindSwatches(options,id)
                true
            }
        }
        fields.add(swatches)
        body.put(swatches,6)
        body.put(ui.field("Notes").apply {
            tag="Notes"
            setSingleLine(false)
            maxLines=6
            filters=arrayOf(android.text.InputFilter.LengthFilter(4096))
            setText(event.notes)
            doAfterTextChanged { draft=draft?.copy(notes=it.toString()) }
        },10)
        if (stored!=null) body.put(command(if(series) "Delete series" else "Delete") {
            store.delete(stored)
            undo=stored
            closePanel()
            sync()
            tasks.postDelayed({ if(undo===stored) { undo=null; if(visible && draft==null && !settings) render() } },10000)
        }.apply { tag="Delete" },8)
    }
    private fun preferences(bar:LinearLayout,body:LinearLayout) {
        bar.addView(icon(Icon.ArrowBack,"Back",::closePanel))
        bar.flex(ui.text("Settings",HEADLINE_SMALL))
        body.put(ui.themeSelector({ themeMode }) { mode ->
            getPreferences(MODE_PRIVATE).edit().putString("theme",mode.name).apply()
            body.post { recreate() }
        },6)
        val linked=folder.uri!=null
        val status=when {
            syncFailed -> "Folder unavailable"
            linked -> "Sync now"
            else -> "Link folder"
        }
        lateinit var source: NativeSettingsRow
        source=ui.row("MySync",status,icon(Icon.Folder,"Choose folder") { chooseFolder.launch(folder.uri) }) {
            if (!linked || syncFailed) chooseFolder.launch(folder.uri)
            else {
                source.isEnabled=false
                source.detailView.text="Syncing…"
                sync {
                    source.isEnabled=true
                    source.detailView.text=if (syncFailed) "Folder unavailable" else "Synced"
                    source.postDelayed({ if (source.isEnabled) source.detailView.text=status },2000)
                }
            }
        }
        val disconnect=if (!linked) null else ui.row("Disconnect") {
            folder.link(null)
            syncFailed=false
            render()
        }
        body.put(ui.group(*listOfNotNull(source,disconnect).toTypedArray()),6)
        body.put(ui.text("Choose a private folder. Sync includes deleted events and past versions.",
            BODY_MEDIUM,singleLine=false,muted=true),8)
        val appUri=android.net.Uri.parse("package:$packageName")
        fun openSettings(intent:Intent) {
            runCatching { startActivity(intent) }.onFailure {
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,appUri))
            }
        }
        val enabled=getSystemService(NotificationManager::class.java)!!.areNotificationsEnabled()
        val notifications=ui.row("Notifications",accessory=ui.text(if(enabled) "On" else "Off",muted=true)) {
            openSettings(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName))
        }
        val exact=if(store.exact) null else ui.row("Allow exact reminders") {
            openSettings(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,appUri))
        }
        body.put(ui.group(*listOfNotNull(notifications,exact).toTypedArray()),18)
    }
}
class RoundMark(ink:Int): Drawable() {
    private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=ink }
    override fun draw(c:Canvas) { val r=bounds.width()/2f; c.drawRoundRect(RectF(bounds),r,r,p) }
    override fun setAlpha(a:Int) { p.alpha=a }
    override fun setColorFilter(f:ColorFilter?) { p.colorFilter=f }
    @Deprecated("Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
}
