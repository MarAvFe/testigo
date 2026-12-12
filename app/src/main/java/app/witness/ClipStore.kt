package app.witness

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Where saved clips go: DCIM/Witness, visible in the gallery. */
object ClipStore {
    const val FOLDER = "Witness"

    class Target(val fd: ParcelFileDescriptor, val name: String, private val done: (Boolean) -> Unit) {
        /** Publish the clip if [ok], otherwise remove the partial file. */
        fun finish(ok: Boolean) {
            try { fd.close() } catch (_: Exception) {}
            done(ok)
        }
    }

    /** [part] > 0 numbers the clips of one save that spans a quality or camera change. */
    fun clipName(wallClockMs: Long, part: Int = 0): String =
        "witness_" + SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(wallClockMs)) +
            (if (part > 0) "_$part" else "") + ".mp4"

    fun open(ctx: Context, name: String): Target =
        if (Build.VERSION.SDK_INT >= 29) openMediaStore(ctx, name) else openLegacy(ctx, name)

    private fun openMediaStore(ctx: Context, name: String): Target {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/$FOLDER")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: error("gallery refused a new video")
        val fd = resolver.openFileDescriptor(uri, "rw") ?: error("gallery gave no file")
        return Target(fd, name) { ok ->
            if (ok) resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            else resolver.delete(uri, null, null)
        }
    }

    @Suppress("DEPRECATION") // the public DCIM path is the way on Android 8-9
    private fun openLegacy(ctx: Context, name: String): Target {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), FOLDER)
        dir.mkdirs()
        val file = File(dir, name)
        val fd = ParcelFileDescriptor.open(
            file, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
        )
        return Target(fd, name) { ok ->
            if (ok) MediaScannerConnection.scanFile(ctx, arrayOf(file.path), arrayOf("video/mp4"), null)
            else file.delete()
        }
    }
}
