package com.memories.scrap

import android.content.Context
import android.net.Uri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class R2UploadWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val uriStr = inputData.getString(KEY_URI) ?: return Result.failure()
        val objectKey = inputData.getString(KEY_OBJECT_KEY) ?: return Result.failure()
        val spaceId = inputData.getString(KEY_SPACE_ID) ?: return Result.failure()
        val authToken = inputData.getString(KEY_AUTH_TOKEN) ?: ""

        val uri = Uri.parse(uriStr)
        val raw = runCatching {
            applicationContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return Result.failure()

        val key = MitravaCrypto.deriveKey(spaceId, spaceId.toByteArray())
        val encrypted = MitravaCrypto.encryptBytes(raw, key)

        var uploaded = false
        val latch = java.util.concurrent.CountDownLatch(1)
        MitravaBackend.uploadToR2(objectKey, encrypted) { ok ->
            uploaded = ok
            latch.countDown()
        }
        latch.await(60, TimeUnit.SECONDS)

        return if (uploaded) {
            if (authToken.isNotBlank()) {
                // Trigger board sync if needed
            }
            Result.success()
        } else {
            Result.retry()
        }
    }

    companion object {
        private const val KEY_URI = "uri"
        private const val KEY_OBJECT_KEY = "object_key"
        private const val KEY_SPACE_ID = "space_id"
        private const val KEY_AUTH_TOKEN = "auth_token"

        fun enqueue(
            context: Context,
            uri: Uri,
            objectKey: String,
            spaceId: String,
            authToken: String
        ) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val data = Data.Builder()
                .putString(KEY_URI, uri.toString())
                .putString(KEY_OBJECT_KEY, objectKey)
                .putString(KEY_SPACE_ID, spaceId)
                .putString(KEY_AUTH_TOKEN, authToken)
                .build()

            val request = OneTimeWorkRequestBuilder<R2UploadWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setInputData(data)
                .build()

            WorkManager.getInstance(context)
                .enqueueUniqueWork("r2_upload_$objectKey", ExistingWorkPolicy.KEEP, request)
        }
    }
}
