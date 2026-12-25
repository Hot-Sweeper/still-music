package app.still.plugin.testtones

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * The plugin's files as content:// URIs: stream/<id>.opus (a preview, maybe
 * still growing: a real file, so the reader can seek), saved/<id>.opus and
 * cover/cover.png. Not exported; Still Music reads what it was granted.
 */
class TonesFiles : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read only")
        val ctx = context ?: throw FileNotFoundException()
        val seg = uri.pathSegments
        if (seg.size != 2 || seg[1].contains('/') || seg[1].startsWith(".")) throw FileNotFoundException()
        val file = when (seg[0]) {
            "stream" -> File(File(ctx.cacheDir, "stream"), seg[1])
            "saved" -> File(File(ctx.filesDir, "saved"), seg[1])
            "cover" -> File(ctx.cacheDir, "cover.png").also { f -> if (!f.exists()) ctx.assets.open("cover.png").use { i -> f.outputStream().use { o -> i.copyTo(o) } } }
            else -> throw FileNotFoundException()
        }
        if (!file.exists()) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = if (uri.pathSegments.firstOrNull() == "cover") "image/png" else "audio/ogg"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
