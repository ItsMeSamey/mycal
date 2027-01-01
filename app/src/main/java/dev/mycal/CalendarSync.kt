package dev.mycal

import android.app.job.*
import android.content.*
import android.os.Handler
import android.os.Looper
import com.smallthingz.mysync.client.Call
import com.smallthingz.mysync.client.MySyncClient
import com.smallthingz.mysync.client.ProviderTrust
import com.smallthingz.mysync.client.Result
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

private const val RESOURCE = "mycal-v1"
private val trust = ProviderTrust("com.smallthingz.centeral",
    "3866bc43d3dd58bc0cfa9c716a93aaa6f34abdfaa7315a3b924079397d1decfe")
private fun <T> Call<T>.checked(): T = (completion.toCompletableFuture().get() as Result.Ok<T>).value

// Internal normalized evidence for this inspected provider generation only.
// This cannot be inferred from register success or from a stored KV value.
internal data class OwnerResource(
    val family: String, val resourceId: String, val scope: Int, val capabilities: Long,
    val namespace: String, val bindingSha256: ByteArray?
) {
    fun matches() = scope==1 && capabilities in 1L..31L && (capabilities and 1L)!=0L &&
        family=="dev.mycal" && resourceId==RESOURCE && bindingSha256?.size==32 &&
        namespace.matches(Regex("[A-Za-z0-9._:-]{1,128}"))
}

internal interface CalendarApi {
    val account: String
    val local: String
    fun describeOwnerResource(): OwnerResource?
    fun observe(): Boolean
    fun register()
    fun roster(): List<String>
    fun get(key: String): String?
    fun put(key: String, value: String)
}

private class Provider(context: Context) : CalendarApi {
    private val identity = MySyncClient.inspect(context, trust).checked()
    private val client = MySyncClient(context, identity, trust)
    override val account = identity.account
    override val local = identity.local
    // Await MySyncClient.describeResource(RESOURCE) on this exact client.
    // The pinned SDK cannot prove the family. Never substitute a generic registration.
    override fun describeOwnerResource(): OwnerResource? = null
    override fun observe(): Boolean {
        // Best effort only. A stale generation aborts the pass.
        return when (val result = client.observe(RESOURCE,SyncWake::class.java.name,true).completion.toCompletableFuture().get()) {
            Result.OwnerChanged, Result.AccountChanged -> error("MySync owner changed")
            is Result.Ok -> result.value
            else -> false
        }
    }
    override fun register() = client.register(RESOURCE, "MyCal").checked()
    override fun roster() = client.roster().checked()
    override fun get(key: String) = when (val result = client.get(RESOURCE, key).completion.toCompletableFuture().get()) {
        Result.Absent -> null
        is Result.Ok -> result.value.decodeToString(throwOnInvalidSequence = true)
        else -> error("MySync read interrupted")
    }
    override fun put(key: String, value: String) = client.put(RESOURCE, key, value.toByteArray()).checked()
}

private val weekFormat = Regex("[0-9]{15}_[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}_[01]")
private fun stamp(time: Long, week: Boolean) =
    time.toString().padStart(15,'0') + "_" + UUID.randomUUID() + if (week) "_1" else "_0"

internal class CalendarSync(private val context: Context) {
    private val prefs = context.getSharedPreferences("MainActivity", 0)
    private val owner = context.getSharedPreferences("mySync", 0)

    fun choose(week: Boolean) = synchronized(viewLock) {
        val previous = revision().take(15).toLongOrNull() ?: 0
        prefs.edit().putBoolean("weekly", week)
            .putString("weekRevision", stamp(maxOf(System.currentTimeMillis(), previous + 1), week)).apply()
    }

    private fun revision(): String {
        prefs.getString("weekRevision", null)?.let { return it }
        if (!prefs.contains("weekly")) return ""
        val seed = stamp(0, prefs.getBoolean("weekly", false))
        prefs.edit().putString("weekRevision", seed).apply()
        return seed
    }

    private fun pass(): Boolean =
        MySyncClient.available(context,trust) && reconcile(Provider(context))

    fun sync() = runs(context).request()

    // Only advance our own head once every referenced immutable value exists.
    // After an uncertain write, the next pass first reads the provider's state.
    internal fun reconcile(api: CalendarApi): Boolean {
        val binding = api.account + "/" + api.local
        val pinned = owner.getString("binding", null)
        check(pinned == null || pinned == binding)
        check(api.describeOwnerResource()?.matches() == true) { "MySync family unavailable" }
        if (pinned == null) check(owner.edit().putString("binding", binding).commit())
        api.register()
        val observing = api.observe()
        val store = EventStore(context)
        val local = store.files()
        val referenced = mutableSetOf<String>()
        var ours = emptyList<String>()
        var ourWeek = ""
        var remoteWeek = ""
        val roster = api.roster()
        check(api.local in roster)
        for (device in roster) {
            val head = JSONObject(api.get("head/$device") ?: continue)
            check(head.length() == 2)
            val week = head.get("week") as String
            check(week.isEmpty() || weekFormat.matches(week) && week.take(15).toLong() <= 253402300799999L)
            remoteWeek = maxOf(week, remoteWeek)
            val events = head.getJSONArray("events")
            val names = List(events.length()) { events.get(it) as String }
            check(names.all(filename::matches) && names.zipWithNext().all { (a,b) -> a < b })
            referenced.addAll(names)
            if (device == api.local) {
                ours = names
                ourWeek = week
            }
        }
        val incoming = (referenced - local.keys).associateWith { name ->
            val raw = checkNotNull(api.get("event/$name"))
            checkNotNull(parseVersion(name, raw))
            raw
        }
        if (incoming.isNotEmpty()) store.importFiles(incoming)
        val week = synchronized(viewLock) {
            val current = revision()
            if (remoteWeek > current) prefs.edit().putString("weekRevision", remoteWeek)
                .putBoolean("weekly", remoteWeek.endsWith("_1")).apply()
            maxOf(remoteWeek, current)
        }
        val files = store.currentFiles()
        val heads = files.keys.sorted()
        for (name in heads) if (name !in referenced) {
            val key = "event/$name"
            val old = api.get(key)
            val raw = files.getValue(name)
            if (old == null) api.put(key, raw)
            else check(parseVersion(name, old) == parseVersion(name, raw))
        }
        if (ours != heads || ourWeek != week)
            api.put("head/${api.local}", JSONObject().put("events", JSONArray(heads)).put("week", week).toString())
        return observing
    }

    companion object {
        private val worker = Executors.newSingleThreadExecutor()
        private val viewLock = Any()
        private var coordinator: SyncRuns? = null

        // All lifecycle, receiver and JobService callbacks enter on the main looper.
        fun runs(context: Context): SyncRuns {
            coordinator?.let { return it }
            val app=context.applicationContext
            val main=Handler(Looper.getMainLooper())
            val jobs=checkNotNull(app.getSystemService(JobScheduler::class.java))
            val service=ComponentName(app,SyncJob::class.java)
            if (jobs.getPendingJob(RECOVERY)?.isPeriodic==true) jobs.cancel(RECOVERY)
            return SyncRuns(
                launch={ complete ->
                    worker.execute {
                        val healthy=runCatching { CalendarSync(app).pass() }.getOrDefault(false)
                        main.post { complete(healthy) }
                    }
                },
                enqueue={ id ->
                    // A finishing wake can still be visible to JobScheduler. Only reuse recovery jobs.
                    if (id==RECOVERY && jobs.getPendingJob(id)!=null) true else {
                        val job=JobInfo.Builder(id,service)
                        if (id==WAKE) job.setOverrideDeadline(5000)
                        else job.setMinimumLatency(900000).setOverrideDeadline(1800000).setPersisted(true)
                        jobs.schedule(job.build())==JobScheduler.RESULT_SUCCESS
                    }
                },
                cancelRecovery={ jobs.cancel(RECOVERY) }
            ).also { coordinator=it }
        }
    }
}

internal const val RECOVERY=100
internal const val WAKE=101

// Main-thread state. Keep an active JobService alive through the last dirty pass.
// A failed recovery never schedules another recovery by itself.
internal class SyncRuns(
    private val launch: ((Boolean)->Unit)->Unit,
    private val enqueue: (Int)->Boolean,
    private val cancelRecovery: ()->Unit
) {
    private val jobs=mutableMapOf<Int,()->Unit>()
    private var running=false
    private var dirty=false
    private var wakeQueued=false

    fun wake() {
        if (WAKE in jobs) dirty=true
        else if (!wakeQueued) {
            wakeQueued=enqueue(WAKE)
            if (!wakeQueued) request()
        }
    }

    fun start(id: Int, finish: ()->Unit) {
        if (id==WAKE) wakeQueued=false
        jobs[id]=finish
        request()
    }

    fun stop(id: Int) { jobs.remove(id) }

    fun request() {
        if (running) { dirty=true; return }
        running=true
        launch(::complete)
    }

    private fun complete(healthy: Boolean) {
        if (dirty) {
            dirty=false
            launch(::complete)
            return
        }
        running=false
        val recovering=RECOVERY in jobs
        val finished=jobs.values.toList()
        jobs.clear()
        if (!recovering) {
            if (healthy) cancelRecovery() else enqueue(RECOVERY)
        }
        finished.forEach { it() }
    }
}

class SyncWake : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (trust.verifyWake(context, this, intent)) CalendarSync.runs(context).wake()
    }
}

class SyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        CalendarSync.runs(this).start(params.jobId) { jobFinished(params,false) }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        CalendarSync.runs(this).stop(params.jobId)
        return params.jobId==WAKE
    }
}
