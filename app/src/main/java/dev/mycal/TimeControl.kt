package dev.mycal

import android.os.Bundle
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import smallthingz.ui.components.NativeChoice
import smallthingz.ui.components.NativeChoiceStyle
import smallthingz.ui.components.NativeChip
import smallthingz.ui.components.NativeDurationWheelView
import smallthingz.ui.components.NativeSegmentedChoice
import smallthingz.ui.text.NativeTypographyRole
import java.time.ZonedDateTime

fun MainActivity.timeControl(at: ZonedDateTime, change: (ZonedDateTime) -> Unit): View {
    val full = DateFormat.is24HourFormat(this)
    var hour = at.hour
    var minute = at.minute
    val moving = BooleanArray(2)
    fun selected(): ZonedDateTime? {
        val local = at.toLocalDate().atTime(hour, minute)
        // Reject gaps and retain the original offset during a repeated hour.
        return ZonedDateTime.ofLocal(local, at.zone, at.offset).takeIf { it.toLocalDateTime() == local }
    }
    val warning = ui.text("This time is skipped on this date.", NativeTypographyRole.BODY_MEDIUM, singleLine = false).apply {
        setTextColor(ui.colors.error)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val done = command("Done", true) {
        if (moving.none { it }) selected()?.let(change)
    }.apply { tag = "Done" }
    fun validate() {
        val valid = selected() != null
        warning.visibility = if (valid) View.GONE else View.VISIBLE
        done.bind("Done", valid && moving.none { it }, ui.colors.buttonPalette)
    }

    fun wheel(hours: Boolean): View {
        val slot = if (hours) 0 else 1
        val label = if (hours) "Hour" else "Minute"
        val unit = if (hours) 3600 else 60
        val count = if (!hours) 60 else if (full) 24 else 12
        fun value() = if (hours) hour % count else minute
        fun read(n: Int) {
            if (hours) hour = hour / count * count + n else minute = n
            validate()
        }
        val style = ui.appearance.durationWheel
        return NativeDurationWheelView(this, style).apply {
            tag = label
            isFocusable = true
            setAppearance(style, ui.colors)
            setAccessibilityLabel(label)
            setClockColumn(hours)
            setTwelveHourClock(hours && !full)
            setMaximumDurationSeconds((count - 1) * unit.toDouble())
            setDurationSeconds(value() * unit.toDouble())
            onInteractionStart = { moving[slot] = true; validate() }
            onDurationChanged = { read(it / unit) }
            onInteractionEnd = { moving[slot] = false; validate() }
            fun step(delta: Int): Boolean {
                if (moving[slot]) return false
                read(Math.floorMod(value() + delta, count))
                setDurationSeconds(value() * unit.toDouble())
                announceForAccessibility(contentDescription)
                return true
            }
            setOnKeyListener { _, key, event ->
                event.action == KeyEvent.ACTION_DOWN && when (key) {
                    KeyEvent.KEYCODE_DPAD_UP -> step(-1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> step(1)
                    else -> false
                }
            }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.NumberPicker"
                    info.isScrollable = true
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
                }
                override fun performAccessibilityAction(host: View, action: Int, args: Bundle?) = when (action) {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> step(1)
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> step(-1)
                    else -> super.performAccessibilityAction(host, action, args)
                }
            }
        }
    }
    val clock = row().apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        flex(wheel(true))
        addView(ui.text(":", NativeTypographyRole.HEADLINE_MEDIUM))
        flex(wheel(false))
        if (!full) {
            val period = NativeSegmentedChoice(context, ui.colors.settingsControls,
                NativeChoiceStyle(radiusDp=0f,horizontalPaddingDp=0f,verticalPaddingDp=2f,textSizeSp=13f,outlined=false),
                gapDp=0f,fixedColumns=1,maxColumns=1,movingSelectionBackground=true)
            period.tag = "Period"
            val options = listOf(NativeChoice("0", "AM"), NativeChoice("1", "PM"))
            period.bind(options, (hour / 12).toString())
            period.onSelectionRequest = {
                period.bind(options, it)
                hour = hour % 12 + it.toInt() * 12
                validate()
                true
            }
            ownPicker(period)
            repeat(period.childCount) { i ->
                period.getChildAt(i).apply { minimumHeight=dp(40); (this as NativeChip).minHeight=minimumHeight }
            }
            val shell=ui.appearance.groupSurfaces.settingsGroup.copy(cornerRadiusDp=10f,outlined=true)
            addView(shell.create(context).apply {
                shell.bindImmediately(this,ui.colors)
                addRow(period)
            },android.widget.LinearLayout.LayoutParams(dp(48),-2).apply { marginEnd=dp(10) })
        }
    }
    validate()
    return column().apply {
        setPadding(dp(12), 0, dp(12), dp(12))
        put(clock)
        put(warning)
        put(done, 4)
    }
}
