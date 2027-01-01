package app.itsmesamey.mycal

import android.app.job.JobScheduler
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val phone = "a".repeat(64)
    private val desktop = "b".repeat(64)
    private val store get() = EventStore(app)
    private val sync get() = CalendarSync(app)
    private val event = Event(title="Offline edit", start=1900000000000, end=1900003600000)
    private inner class Api : CalendarApi {
        override var account = "c".repeat(64)
        override var local = phone
        val verified = OwnerResource("app.itsmesamey.mycal","mycal-v1",1,1L,"test:mycal",ByteArray(32){1})
        var description: OwnerResource? = verified
        var observations = 0
        var reads = 0
        override fun describeOwnerResource() = description
        override fun observe(): Boolean { check(registrations>0); observations++; return true }
        var admitted = true
        var registrations = 0
        var writes = 0
        var uncertain = false
        val values = mutableMapOf<String,String>()
        override fun register() { check(admitted); registrations++ }
        override fun roster() = listOf(phone,desktop)
        override fun get(key: String): String? { reads++; return values[key] }
        override fun put(key: String, value: String) {
            writes++
            assertTrue(key.startsWith("event/") || key=="head/$phone")
            values[key]=value
            if (uncertain) error("Simulated lost receipt")
        }
    }

    @Test fun launchIgnoresUnverifiedWakeAndSurvivesUnavailableProvider() {
        store.save(event)
        Robolectric.buildActivity(MainActivity::class.java).setup().use {
            val activity=it.get()
            SyncWake().onReceive(app,android.content.Intent("com.smallthingz.centeral.RESOURCE_CHANGED"))
            assertNull(activity.getSystemService(JobScheduler::class.java)!!.getPendingJob(101))
            activity.changeView(true)
            assertTrue(activity.getPreferences(0).getString("weekRevision",null)!!.endsWith("_1"))
            assertEquals(event.title,store.events().single().title)
        }
    }

    @Test fun burstsCoalesceAndKeepFinalDirtyWake() {
        val queued=mutableListOf<Int>()
        val passes=mutableListOf<(Boolean)->Unit>()
        var finishes=0
        val runs=SyncRuns({ passes.add(it) },{ queued.add(it); true },{})
        repeat(100) { runs.wake() }
        assertEquals(listOf(WAKE),queued)
        runs.start(WAKE) { finishes++ }
        repeat(100) { runs.wake(); runs.request() }
        assertEquals(1,passes.size)
        passes.single()(true)
        assertEquals(2,passes.size)
        runs.wake()
        passes.last()(true)
        assertEquals(3,passes.size)
        assertEquals(0,finishes)
        passes.last()(true)
        assertEquals(1,finishes)
        assertEquals(listOf(WAKE),queued)
        runs.wake()
        assertEquals(listOf(WAKE,WAKE),queued)
    }

    @Test fun stoppedJobsDoNotFinishStaleAndRecoveryCannotRepeat() {
        val queued=mutableListOf<Int>()
        val passes=mutableListOf<(Boolean)->Unit>()
        val runs=SyncRuns({ passes.add(it) },{ queued.add(it); true },{})
        runs.start(WAKE) { fail("stale completion") }
        runs.stop(WAKE)
        runs.start(WAKE) {}
        assertEquals(1,passes.size)
        passes.single()(true)
        passes.last()(false)
        assertEquals(listOf(RECOVERY),queued)
        runs.start(RECOVERY) {}
        passes.last()(false)
        assertEquals(listOf(RECOVERY),queued)
    }

    @Test fun genericSuccessCannotForkCalendarBeforeVerifiedFamilyAppears() {
        val api=Api()
        store.save(event)
        sync.choose(true)
        val pending=store.files()
        val expected=api.verified
        for (bad in listOf(null,expected.copy(family="android-only"),
            expected.copy(scope=0),expected.copy(resourceId="other"),
            expected.copy(capabilities=2L),expected.copy(capabilities=33L),
            expected.copy(bindingSha256=null),expected.copy(bindingSha256=ByteArray(31)),
            expected.copy(bindingSha256=ByteArray(33)),expected.copy(namespace="bad/name"),
            expected.copy(namespace=""),expected.copy(namespace="x".repeat(129)))) {
            api.description=bad
            assertTrue(api.admitted) // Ordinary registration and writing would succeed.
            assertThrows(IllegalStateException::class.java) { sync.reconcile(api) }
            assertEquals(0,api.registrations+api.writes+api.reads+api.observations)
            assertFalse(app.getSharedPreferences("mySync",0).contains("binding"))
            assertEquals(pending,store.files())
        }
        api.description=expected
        repeat(3) { sync.reconcile(api) }
        assertEquals(3,api.observations)
        assertEquals(2,api.writes)
        val name=pending.keys.single()
        assertEquals(pending[name],api.get("event/$name"))
        val head=JSONObject(api.get("head/$phone")!!)
        assertEquals(name,head.getJSONArray("events").getString(0))
        assertTrue(head.getString("week").endsWith("_1"))
        api.description=null
        store.save(event.copy(title="Next pending edit"))
        assertThrows(IllegalStateException::class.java) { sync.reconcile(api) }
        assertEquals(2,api.writes)
        assertEquals("Next pending edit",store.events().single().title)
    }

    @Test fun localEditStaysPendingUntilAdmissionThenPublishesExactlyOnce() {
        val api=Api().apply { admitted=false }
        store.save(event)
        sync.choose(true)
        val pending=store.files()
        repeat(2) {
            assertThrows(IllegalStateException::class.java) { sync.reconcile(api) }
            assertEquals(pending,store.files())
            assertTrue(api.values.isEmpty())
        }
        api.admitted=true
        repeat(3) { sync.reconcile(api) }
        assertEquals(2,api.writes) // one immutable event and one device head
        val name=pending.keys.single()
        assertEquals(pending[name],api.get("event/$name"))
        val head=JSONObject(api.get("head/$phone")!!)
        assertTrue(head.getString("week").endsWith("_1"))
        assertEquals(name,head.getJSONArray("events").getString(0))
    }

    @Test fun losingVerifiedFamilyDefersIncomingDesktopChangesUntilFreshDiscovery() {
        val api=Api()
        sync.reconcile(api)
        val name="${event.id}_${event.updated}_${event.id}.mycal"
        api.values["event/$name"]=event.json()
        api.values["head/$desktop"]="""{"events":["$name"],"week":""}"""
        val reads=api.reads
        api.description=api.verified.copy(family="other")
        assertThrows(IllegalStateException::class.java) { sync.reconcile(api) }
        assertEquals(1,api.registrations)
        assertEquals(reads,api.reads)
        assertTrue(store.files().isEmpty())
        api.description=api.verified
        sync.reconcile(api)
        assertEquals(event,store.events().single())
        assertEquals(1,api.writes)
    }

    @Test fun uncertainWriteAndAccountChanges() {
        val api=Api()
        store.save(event)
        api.uncertain=true
        assertThrows(IllegalStateException::class.java) { sync.reconcile(api) }
        assertNull(api.get("head/$phone"))
        api.uncertain=false
        repeat(2) { sync.reconcile(api) }
        assertEquals(2,api.writes)
        api.local=desktop
        assertThrows(IllegalStateException::class.java) { sync.reconcile(api) }
        api.local=phone
        api.account="d".repeat(64)
        assertThrows(IllegalStateException::class.java) { sync.reconcile(api) }
        assertEquals(3,api.registrations)
    }

    @Test fun delayedRevisionCannotReplaceLocalDataOrPublishPartialHead() {
        val api=Api()
        store.save(event)
        sync.reconcile(api)
        val name=store.files().keys.single()
        val changed=name.replace(event.id,java.util.UUID.randomUUID().toString())
        api.values["head/$desktop"]=api.get("head/$phone")!!.replace(name,changed)
        assertThrows(IllegalStateException::class.java) { sync.reconcile(api) }
        assertEquals(2,api.writes)
        assertEquals(event.title,store.events().single().title)
    }

    @Test fun pairedDesktopAndFreshAndroid() {
        val exe=System.getenv("MYCAL_DESKTOP")
        org.junit.Assume.assumeTrue(!exe.isNullOrBlank())
        val tmp=Files.createTempDirectory("mycal-api").toFile()
        try {
            val pc=tmp.resolve("desktop").apply { mkdirs() }
            val api=Api()
            fun run(vararg args:String) {
                val process=ProcessBuilder(exe!!,*args).redirectError(ProcessBuilder.Redirect.INHERIT)
                process.environment()["QT_QPA_PLATFORM"]="offscreen"
                val child=process.start()
                child.outputStream.bufferedWriter().use { it.write(JSONObject(api.values).toString()) }
                val log=child.inputStream.bufferedReader().readText()
                assertEquals(log,0,child.waitFor())
                if (args.first()=="--test-sync") {
                    val values=JSONObject(log)
                    api.values.clear()
                    for (key in values.keys()) api.values[key]=values.getString(key)
                }
            }
            fun exchange()=run("--test-sync",pc.path)
            run("--exchange-test",pc.path)
            val prefs=pc.resolve("settings.ini")
            prefs.writeText("[General]\nweek=true\n")
            exchange()
            sync.reconcile(api)
            val imported=store.events().single()
            assertEquals("Café",imported.title)
            assertEquals("日本語",imported.notes)
            assertTrue(app.getSharedPreferences("MainActivity",0).getBoolean("weekly",false))
            store.save(imported.copy(title="Brunch",reminder=30))
            sync.choose(false)
            sync.reconcile(api)
            exchange()
            run("--exchange-test",pc.path)
            assertTrue(prefs.readText().contains("week=false"))
            store.delete(store.events().single())
            sync.reconcile(api)
            exchange()
            val name=JSONObject(api.get("head/$desktop")!!).getJSONArray("events").getString(0)
            assertTrue(parseVersion(name,api.get("event/$name")!!)!!.event.deleted)
            assertEquals(3,store.files().size)
        } finally { tmp.deleteRecursively() }
    }
}
