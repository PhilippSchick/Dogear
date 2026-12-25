package onl.schick.dogear

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Android Auto accepts list covers only from the phone, not from the web. Not exported: other apps
 * can open only the exact covers [PlaybackService] grants them.
 */
class CoverProvider : ContentProvider() {

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val url = uri.lastPathSegment?.takeIf { it.startsWith("https://") } ?: throw FileNotFoundException()
        return try {
            val file = File.createTempFile("cover", null, context!!.cacheDir)
            try {
                file.writeBytes(downloadCover(url))
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            } finally {
                // Stays readable through the open descriptor, so no Spotify content is kept.
                file.delete()
            }
        } catch (e: IOException) {
            throw FileNotFoundException(e.javaClass.simpleName)
        }
    }

    override fun getType(uri: Uri) = "image/jpeg"

    override fun query(
        uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?,
    ) = null

    override fun insert(uri: Uri, values: ContentValues?) = null

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0

    companion object {
        fun uriFor(context: Context, coverUrl: String): Uri =
            "content://${context.packageName}.covers/${Uri.encode(coverUrl)}".toUri()
    }
}
