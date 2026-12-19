package jp.smdlab.auracalib

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException

/**
 * Lets any app read the lens measured here, without a permission (a lens is not private):
 *
 *   query  content://jp.smdlab.auracalib.lens/camera   one row (none before the first measurement):
 *          json (lens.json's content), width, height, fx, fy, cx, cy, k1, k2, p1, p2, k3, rms_px, created_ms
 *   open   content://jp.smdlab.auracalib.lens/lens.json   the whole file, read only
 *
 * A reader on Android 11 or later declares it in its manifest:
 *   <queries><provider android:authorities="jp.smdlab.auracalib.lens" /></queries>
 * fx, fy, cx, cy are for frames of width x height; scale them for another size of the same shape.
 */
class LensProvider : ContentProvider() {

    private val store by lazy { LensStore(checkNotNull(context)) }

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val cursor = MatrixCursor(COLUMNS)
        val json = store.read() ?: return cursor
        runCatching {
            val size = json.getJSONArray("imageSize")
            val k = json.getJSONArray("cameraMatrix")
            val d = json.getJSONArray("distortion")
            cursor.addRow(arrayOf<Any?>(
                json.toString(),
                size.getInt(0), size.getInt(1),
                k.getJSONArray(0).getDouble(0), k.getJSONArray(1).getDouble(1),
                k.getJSONArray(0).getDouble(2), k.getJSONArray(1).getDouble(2),
                d.optDouble(0, 0.0), d.optDouble(1, 0.0), d.optDouble(2, 0.0), d.optDouble(3, 0.0), d.optDouble(4, 0.0),
                json.optDouble("rmsPx"), json.optLong("createdMs"),
            ))
        }
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read only")
        if (!store.file.exists()) throw FileNotFoundException("no lens measured yet")
        return ParcelFileDescriptor.open(store.file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = if (uri.lastPathSegment == LensStore.FILE_NAME) "application/json" else CURSOR_TYPE

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("read only")
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = throw UnsupportedOperationException("read only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int =
        throw UnsupportedOperationException("read only")

    companion object {
        const val AUTHORITY = "jp.smdlab.auracalib.lens"
        private const val CURSOR_TYPE = "vnd.android.cursor.item/vnd.jp.smdlab.auracalib.lens"
        val COLUMNS = arrayOf("json", "width", "height", "fx", "fy", "cx", "cy", "k1", "k2", "p1", "p2", "k3", "rms_px", "created_ms")
    }
}
