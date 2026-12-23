package fr.brytonfit

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore.Downloads
import android.provider.MediaStore.MediaColumns
import java.io.IOException

/** Writes rides to Download/BrytonFit. */
class FitStore(context: Context) {
    private val resolver = context.contentResolver

    /** Returns false when this exact ride is already saved. */
    fun save(name: String, data: ByteArray): Boolean {
        if (alreadySaved(name, data)) return false
        val values = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, name)
            put(MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("création refusée")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("écriture refusée")).use { it.write(data) }
            resolver.update(uri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return true
    }

    private fun alreadySaved(name: String, data: ByteArray): Boolean {
        val where = "${MediaColumns.DISPLAY_NAME} = ? AND ${MediaColumns.RELATIVE_PATH} = ?"
        resolver.query(Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaColumns._ID), where, arrayOf(name, FOLDER), null)
            ?.use { c ->
                while (c.moveToNext()) {
                    val uri = ContentUris.withAppendedId(Downloads.EXTERNAL_CONTENT_URI, c.getLong(0))
                    val same = try {
                        resolver.openInputStream(uri)?.use { it.readBytes().contentEquals(data) }
                    } catch (e: IOException) {
                        false // deleted outside the app
                    }
                    if (same == true) return true
                }
            }
        return false
    }

    private companion object {
        val FOLDER = "${Environment.DIRECTORY_DOWNLOADS}/BrytonFit/"
    }
}
