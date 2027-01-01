package app.itsmesamey.mycal

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import java.util.Date
import java.util.UUID

internal val UPCOMING = Uri.parse("content://app.itsmesamey.mycal.events/upcoming")
private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
private const val CHANNEL = "events"
private val lock = Any()

class EventStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.createDeviceProtectedStorageContext().getSharedPreferences("events", 0)
    private val alarms = app.getSystemService(AlarmManager::class.java)!!
    private val notifications = app.getSystemService(NotificationManager::class.java)!!
    val exact get() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    private fun winner(id: String): Version? {
        val name = prefs.getString("head:$id", null) ?: return null
        return parseVersion(name, prefs.getString(name, null) ?: return null)
    }

    fun events(): List<Event> = prefs.all.keys.asSequence().filter { it.startsWith("head:") }
        .mapNotNull { winner(it.substringAfter(':'))?.event }.filterNot { it.deleted }
        .sortedWith(compareBy(Event::start, Event::title, Event::id)).toList()

    internal fun files(): Map<String, String> = prefs.all.entries
        .filter { it.key.endsWith(".mycal") }.associate { it.key to it.value as String }

    // importFiles updates winners and tombstones atomically with their heads.
    internal fun currentFiles() = currentVersions(prefs.all)

    fun save(event: Event) = synchronized(lock) {
        val previous = winner(event.id)?.event
        val updated = maxOf(System.currentTimeMillis(), (previous?.updated ?: 0) + 1)
        val name = "${event.id}_${updated}_${UUID.randomUUID()}.mycal"
        val raw = event.copy(updated = updated).json()
        requireNotNull(parseVersion(name, raw)) { "Invalid event" }
        importFiles(mapOf(name to raw))
    }

    fun delete(event: Event) = save(event.copy(deleted = true))

    // Store every valid version, including tombstones, and advance heads in the same edit.
    internal fun importFiles(files: Map<String, String>) {
        synchronized(lock) {
            val heads = mutableMapOf<String, Version>()
            val edit = prefs.edit()
            for ((name, raw) in files) {
                if (prefs.contains(name)) continue
                val version = parseVersion(name, raw) ?: continue
                edit.putString(name, raw)
                val id = version.event.id
                val old = heads[id] ?: winner(id)
                if (old == null || version > old) heads[id] = version
            }
            for ((id, version) in heads) edit.putString("head:$id", version.name)
            edit.apply()
            if (heads.isEmpty()) return
            for (id in heads.keys) notifications.cancel(id, 1)
            schedule()
        }
        app.contentResolver.notifyChange(UPCOMING, null)
    }

    fun reconcile() = synchronized(lock) { schedule() }

    private fun schedule() {
        val now = System.currentTimeMillis()
        val pending = PendingIntent.getBroadcast(app, 0, Intent(app, ReminderReceiver::class.java), FLAGS)
        var next = Long.MAX_VALUE
        for (series in events()) {
            if (series.reminder < 0) continue
            val sentKey = "sent:${series.id}"
            val sent = prefs.getLong(sentKey, Long.MIN_VALUE)
            val threshold = now + series.reminder * 60_000L
            // Coalesce overdue notifications, but always arm the next occurrence.
            val from = maxOf(now - (series.end - series.start) + 1, threshold - 367L * 86400000)
            var due: Event? = null
            for (event in series.startsFrom(if (series.repeat == null) now - (series.end - series.start) + 1 else from)) {
                if (event.due > now) {
                    if (event.due != sent) {
                        next = minOf(next, event.due)
                        break
                    }
                } else due = event
            }
            if (due != null && due.due != sent && notifyEvent(due, now))
                prefs.edit().putLong(sentKey, due.due).apply()
        }
        if (next == Long.MAX_VALUE) return alarms.cancel(pending)
        if (exact) try {
            return alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
        } catch (_: SecurityException) { /* Permission revoked while scheduling. */ }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
    }

    private fun notifyEvent(event: Event, now: Long): Boolean {
        if (!notifications.areNotificationsEnabled()) return false
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Event reminders", NotificationManager.IMPORTANCE_HIGH))
        if (notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val open = Intent(app, MainActivity::class.java).setData(Uri.withAppendedPath(UPCOMING, event.id))
            .putExtra("eventId", event.id).putExtra("occurrenceStart",event.start)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val text = DateFormat.getMediumDateFormat(app).format(Date(event.start)) + " · " +
            DateFormat.getTimeFormat(app).format(Date(event.start))
        val notification = Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_calendar).setContentTitle(event.title).setContentText(text)
            .setCategory(Notification.CATEGORY_REMINDER).setWhen(event.start).setTimeoutAfter(event.end - now)
            .setContentIntent(PendingIntent.getActivity(app, 0, open, FLAGS)).setAutoCancel(true).build()
        return try {
            notifications.notify(event.id, 1, notification)
            true
        } catch (_: SecurityException) { false }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = EventStore(context).reconcile()
}
