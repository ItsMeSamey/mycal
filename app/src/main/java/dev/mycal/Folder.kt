package dev.mycal

import android.app.job.*
import android.content.*
import android.net.Uri
import android.provider.DocumentsContract as Docs
import java.util.concurrent.Executors

// Only a user-selected MySync tree is accessible. Each revision is immutable.
class Folder(private val context: Context) {
    private val prefs = context.getSharedPreferences("folder",0)
    private val resolver = context.contentResolver
    val uri get() = prefs.getString("tree",null)?.let(Uri::parse)
    fun link(tree: Uri?) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val old = uri
        if (tree != null) resolver.takePersistableUriPermission(tree,flags)
        prefs.edit().putString("tree",tree?.toString()).apply()
        if (old != null && old != tree) runCatching { resolver.releasePersistableUriPermission(old,flags) }
        val jobs = context.getSystemService(JobScheduler::class.java)!!
        if (tree == null) jobs.cancel(100)
        else jobs.schedule(JobInfo.Builder(100,ComponentName(context,FolderJob::class.java))
            .setPeriodic(900000).setPersisted(true).build())
    }

    fun sync(done: (Boolean) -> Unit = {}) {
        val tree = uri ?: return
        worker.execute {
            val result = runCatching {
                val store = EventStore(context)
                val local = store.files()
                val id = Docs.getTreeDocumentId(tree)
                val root = Docs.buildDocumentUriUsingTree(tree,id)
                val children = Docs.buildChildDocumentsUriUsingTree(tree,id)
                val names = mutableSetOf<String>()
                val incoming = mutableMapOf<String,String>()
                checkNotNull(resolver.query(children,arrayOf(Docs.Document.COLUMN_DOCUMENT_ID,Docs.Document.COLUMN_DISPLAY_NAME),null,null,null)).use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(1) ?: continue
                        if (!name.endsWith(".mycal") || !names.add(name) || name in local) continue
                        val doc = Docs.buildDocumentUriUsingTree(tree,c.getString(0))
                        checkNotNull(resolver.openInputStream(doc)).bufferedReader().use { reader ->
                            val out = CharArray(32769)
                            var n = 0
                            while (n < out.size) {
                                val size = reader.read(out,n,out.size-n)
                                if (size <= 0) break
                                n += size
                            }
                            if (n < out.size) incoming[name] = String(out,0,n)
                        }
                    }
                }
                check(tree == uri)
                if (incoming.isNotEmpty()) store.importFiles(incoming)
                for ((name,json) in local) {
                    if (name in names) continue
                    check(tree == uri)
                    val tmp = checkNotNull(Docs.createDocument(resolver,root,"application/octet-stream","$name.part"))
                    try {
                        checkNotNull(resolver.openOutputStream(tmp)).use { it.write(json.toByteArray()) }
                        checkNotNull(Docs.renameDocument(resolver,tmp,name))
                    } catch (e: Exception) {
                        runCatching { Docs.deleteDocument(resolver,tmp) }
                        throw e
                    }
                }
            }
            done(result.isSuccess)
        }
    }
    companion object { private val worker = Executors.newSingleThreadExecutor() }
}

class FolderJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val folder = Folder(this)
        if (folder.uri == null) return false
        folder.sync { jobFinished(params,false) }
        return true
    }
    override fun onStopJob(params: JobParameters) = false
}
