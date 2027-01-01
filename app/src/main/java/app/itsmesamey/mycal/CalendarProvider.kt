package app.itsmesamey.mycal

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri

class CalendarProvider : ContentProvider() {
    private val columns = arrayOf("id", "title", "start", "end", "reminder", "color")
    override fun onCreate() = true

    override fun getType(uri: Uri) = if (uri == UPCOMING) "vnd.android.cursor.dir/vnd.app.itsmesamey.mycal.event" else null

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
        require(uri == UPCOMING)
        val names = projection?.map { it }?.toTypedArray() ?: columns
        val indices = names.map { columns.indexOf(it).also { index -> require(index >= 0) } }
        val app = requireNotNull(context)
        val now = System.currentTimeMillis()
        return MatrixCursor(names).apply {
            for (event in EventStore(app).events().upcoming(now, 128)) {
                val values = arrayOf<Any>(event.id, event.title, event.start, event.end, event.reminder, event.color)
                addRow(indices.map { values[it] })
            }
            setNotificationUri(app.contentResolver, UPCOMING)
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
