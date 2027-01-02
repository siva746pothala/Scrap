package com.memories.scrap

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import java.io.File

data class PendingUploadRow(
    val id: Long,
    val itemId: Int,
    val spaceId: String,
    val localPath: String,
    val objectKey: String,
    val authToken: String,
    val itemJson: String,
    val status: String
)

class UploadQueueDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "mitrava_uploads.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pending_uploads (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                item_id INTEGER NOT NULL,
                space_id TEXT NOT NULL,
                local_path TEXT NOT NULL,
                object_key TEXT NOT NULL,
                auth_token TEXT NOT NULL,
                item_json TEXT NOT NULL,
                status TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun insertPending(
        itemId: Int,
        spaceId: String,
        localPath: String,
        objectKey: String,
        authToken: String,
        itemJson: String
    ): Long {
        val cv = ContentValues().apply {
            put("item_id", itemId)
            put("space_id", spaceId)
            put("local_path", localPath)
            put("object_key", objectKey)
            put("auth_token", authToken)
            put("item_json", itemJson)
            put("status", "PENDING")
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("pending_uploads", null, cv)
    }

    fun getNextPending(): PendingUploadRow? {
        val cursor = readableDatabase.rawQuery(
            "SELECT id, item_id, space_id, local_path, object_key, auth_token, item_json, status " +
                "FROM pending_uploads WHERE status IN ('PENDING', 'UPLOADING') ORDER BY id ASC LIMIT 1",
            null
        )
        return cursor.use {
            if (it.moveToFirst()) {
                PendingUploadRow(
                    id = it.getLong(0),
                    itemId = it.getInt(1),
                    spaceId = it.getString(2),
                    localPath = it.getString(3),
                    objectKey = it.getString(4),
                    authToken = it.getString(5),
                    itemJson = it.getString(6),
                    status = it.getString(7)
                )
            } else null
        }
    }

    fun updateStatus(rowId: Long, status: String) {
        val cv = ContentValues().apply { put("status", status) }
        writableDatabase.update("pending_uploads", cv, "id = ?", arrayOf(rowId.toString()))
    }

    fun deleteRow(rowId: Long) {
        writableDatabase.delete("pending_uploads", "id = ?", arrayOf(rowId.toString()))
    }

    fun getPendingItemIds(spaceId: String): Set<Int> {
        val ids = mutableSetOf<Int>()
        val cursor = readableDatabase.rawQuery(
            "SELECT item_id FROM pending_uploads WHERE space_id = ? AND status IN ('PENDING', 'UPLOADING')",
            arrayOf(spaceId)
        )
        cursor.use {
            while (it.moveToNext()) {
                ids.add(it.getInt(0))
            }
        }
        return ids
    }

    companion object {
        @Volatile
        private var instance: UploadQueueDb? = null

        fun getInstance(context: Context): UploadQueueDb =
            instance ?: synchronized(this) {
                instance ?: UploadQueueDb(context).also { instance = it }
            }

        fun copyUriToPendingFile(context: Context, uri: Uri, objectKey: String): String? {
            return runCatching {
                val dir = File(context.filesDir, "pending_uploads").apply { mkdirs() }
                val dest = File(dir, objectKey.replace("/", "_"))
                val mime = context.contentResolver.getType(uri).orEmpty()
                val raw = (if (uri.scheme == "file") uri.path?.let { File(it).takeIf { f -> f.exists() }?.readBytes() } else null)
                    ?: context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return null
                val outBytes = if (mime.startsWith("image/") && !mime.contains("png", ignoreCase = true) && raw.size > 120_000) {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
                    val bmp = android.graphics.BitmapFactory.decodeByteArray(
                        raw, 0, raw.size,
                        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                    if (bmp != null) {
                        val bos = java.io.ByteArrayOutputStream()
                        var q = 82
                        do {
                            bos.reset()
                            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, bos)
                            q -= 10
                        } while (bos.size() > 120_000 && q >= 30)
                        bmp.recycle()
                        bos.toByteArray()
                    } else raw
                } else {
                    raw
                }
                dest.writeBytes(outBytes)
                dest.absolutePath
            }.getOrNull()
        }
    }
}
