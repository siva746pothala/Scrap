package com.memories.scrap

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class R2UploadWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun getForegroundInfo(): ForegroundInfo {
        val channelId = "mitrava_uploads"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(channelId) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(channelId, "Media Uploads", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val notification = NotificationCompat.Builder(applicationContext, channelId)
            .setContentTitle("Mitrava")
            .setContentText("Uploading encrypted media...")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .build()
        return ForegroundInfo(1001, notification)
    }

    override fun doWork(): Result {
        val db = UploadQueueDb.getInstance(applicationContext)
        while (true) {
            val row = db.getNextPending() ?: break
            db.updateStatus(row.id, "UPLOADING")
            val file = java.io.File(row.localPath)
            if (!file.exists()) {
                db.deleteRow(row.id)
                continue
            }

            val key = MitravaCrypto.deriveKey(row.spaceId, "mitrava-salt-v1".toByteArray())

            var uploaded = false
            val latch = java.util.concurrent.CountDownLatch(1)
            MitravaBackend.uploadEncryptedFileToR2(row.objectKey, file, key) { ok ->
                uploaded = ok
                latch.countDown()
            }
            latch.await(120, TimeUnit.SECONDS)

            if (!uploaded) {
                db.updateStatus(row.id, "PENDING")
                return Result.retry()
            }

            if (row.authToken.isNotBlank() && row.itemId >= 0 && row.itemJson.isNotBlank()) {
                val syncLatch = java.util.concurrent.CountDownLatch(1)
                MitravaBackend.fetchBoardState(row.authToken, row.spaceId) { stateJson ->
                    val root = runCatching {
                        if (!stateJson.isNullOrBlank()) org.json.JSONObject(stateJson) else org.json.JSONObject()
                    }.getOrElse { org.json.JSONObject() }
                    val elements = root.optJSONObject("elements") ?: org.json.JSONObject()
                    val itemObj = runCatching { org.json.JSONObject(row.itemJson) }.getOrNull()
                    if (itemObj != null) {
                        elements.put(row.itemId.toString(), itemObj)
                        val boardState = org.json.JSONObject().apply {
                            put("elements", elements)
                            put("connections", root.optJSONObject("connections") ?: org.json.JSONObject())
                        }
                        val payload = org.json.JSONObject().apply {
                            put("board_state", boardState)
                        }.toString()
                        MitravaBackend.patchPocketBaseRecord("boards", row.spaceId, payload, row.authToken) {
                            syncLatch.countDown()
                        }
                    } else {
                        syncLatch.countDown()
                    }
                }
                syncLatch.await(30, TimeUnit.SECONDS)
            }

            runCatching { file.delete() }
            db.deleteRow(row.id)
        }
        return Result.success()
    }

    companion object {
        private const val KEY_URI = "uri"
        private const val KEY_OBJECT_KEY = "object_key"
        private const val KEY_SPACE_ID = "space_id"
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_ITEM_ID = "item_id"
        private const val KEY_ITEM_JSON = "item_json"

        fun enqueueQueue(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<R2UploadWorker>()
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context)
                .enqueueUniqueWork("r2_upload_queue", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        fun enqueue(
            context: Context,
            uri: Uri,
            objectKey: String,
            spaceId: String,
            authToken: String,
            itemId: Int = -1,
            itemJson: String = ""
        ) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val data = Data.Builder()
                .putString(KEY_URI, uri.toString())
                .putString(KEY_OBJECT_KEY, objectKey)
                .putString(KEY_SPACE_ID, spaceId)
                .putString(KEY_AUTH_TOKEN, authToken)
                .putInt(KEY_ITEM_ID, itemId)
                .putString(KEY_ITEM_JSON, itemJson)
                .build()

            val request = OneTimeWorkRequestBuilder<R2UploadWorker>()
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setInputData(data)
                .build()

            WorkManager.getInstance(context)
                .enqueueUniqueWork("r2_upload_$objectKey", ExistingWorkPolicy.KEEP, request)
        }
    }
}
