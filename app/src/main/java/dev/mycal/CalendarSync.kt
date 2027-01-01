package dev.mycal

import android.app.job.*
import android.content.*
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
    val family: String, val resource: String, val scope: Int, val capabilities: Long
) {
    fun matches() = scope==1 && (capabilities and 1L)!=0L && family=="dev.mycal" && resource==RESOURCE
}

internal interface CalendarApi {
    val account: String
    val local: String
    fun describeOwnerResource(): OwnerResource?
    fun observe()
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
    // 463603db has no verified cross-platform capability. Do not try ordinary KV.
    override fun describeOwnerResource(): OwnerResource? = null
    override fun observe() {
        // Best effort only. A stale generation aborts the pass.
        when (client.observe(RESOURCE,SyncWake::class.java.name,true).completion.toCompletableFuture().get()) {
            Result.OwnerChanged, Result.AccountChanged -> error("MySync owner changed")
            else -> Unit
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

    fun schedule() {
        val jobs = context.getSystemService(JobScheduler::class.java) ?: return
        val service = ComponentName(context, SyncJob::class.java)
        val current = jobs.getPendingJob(100)
        val recovery = 6 * 60 * 60 * 1000L
        if (current?.service != service || current.isPeriodic)
            jobs.schedule(JobInfo.Builder(100, service).setMinimumLatency(recovery).setOverrideDeadline(recovery+900000L).setPersisted(true).build())
    }

    fun sync(done: () -> Unit = {}) {
        worker.execute {
            runCatching {
                if (MySyncClient.available(context, trust)) reconcile(Provider(context))
            }
            done()
        }
    }

    // Only advance our own head once every referenced immutable value exists.
    // After an uncertain write, the next pass first reads the provider's state.
    internal fun reconcile(api: CalendarApi) {
        val binding = api.account + "/" + api.local
        val pinned = owner.getString("binding", null)
        check(pinned == null || pinned == binding)
        check(api.describeOwnerResource()?.matches() == true) { "MySync family unavailable" }
        if (pinned == null) check(owner.edit().putString("binding", binding).commit())
        api.register()
        api.observe()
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
    }

    companion object {
        private val worker = Executors.newSingleThreadExecutor()
        private val viewLock = Any()
    }
}

class SyncWake : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!trust.verifyWake(context, this, intent)) return
        // A wake conveys no data. Coalesce bursts and inspect a fresh client.
        val jobs = context.getSystemService(JobScheduler::class.java) ?: return
        jobs.schedule(JobInfo.Builder(101,ComponentName(context,SyncJob::class.java))
            .setOverrideDeadline(5000).build())
    }
}

class SyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        CalendarSync(this).sync { jobFinished(params,false) }
        return true
    }
    override fun onStopJob(params: JobParameters) = false
}
