package com.memories.scrap

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Pure Kotlin PocketBase REST + SSE real-time client and Cloudflare R2 transfer helper.
 */
object MitravaBackend {
    var pocketBaseUrl: String = "https://api.myscrapmemories.com"
    var r2EndpointUrl: String = "https://4d6b71a94148fa81bf2f974ffa012d16.r2.cloudflarestorage.com"

    fun fetchAdMobFlag(onResult: (Boolean) -> Unit) {
        thread {
            val result = runCatching {
                val conn = (URL("$pocketBaseUrl/api/collections/app_config/records?perPage=1")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 4000
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                body.contains("\"use_admob\":true")
            }.getOrDefault(false)
            onResult(result)
        }
    }

    fun postPocketBaseRecord(
        collection: String,
        jsonPayload: String,
        authToken: String = "",
        onError: (String) -> Unit = {},
        onCreatedId: (String) -> Unit = {},
        onComplete: (Boolean) -> Unit = {}
    ) {
        thread {
            var errorMsg = ""
            var createdId = ""
            val ok = runCatching {
                val conn = (URL("$pocketBaseUrl/api/collections/$collection/records")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    if (authToken.isNotBlank() && authToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $authToken")
                    }
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                OutputStreamWriter(conn.outputStream).use { it.write(jsonPayload) }
                val code = conn.responseCode
                if (code in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    createdId = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.getOrNull(1) ?: ""
                } else {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    errorMsg = "HTTP $code: $err"
                    android.util.Log.e("MitravaPB", "POST $collection failed ($code): $err")
                }
                conn.disconnect()
                code in 200..299
            }.getOrElse {
                errorMsg = it.message ?: "Network error"
                false
            }
            if (ok && createdId.isNotBlank()) onCreatedId(createdId)
            if (!ok && errorMsg.isNotBlank()) onError(errorMsg)
            onComplete(ok)
        }
    }

    fun refreshAuth(authToken: String, onResult: (Boolean) -> Unit) {
        if (authToken.isBlank() || authToken == "pb-email-match") {
            onResult(false)
            return
        }
        thread {
            val ok = runCatching {
                val conn = (URL("$pocketBaseUrl/api/collections/users/auth-refresh")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Authorization", "Bearer $authToken")
                    doOutput = true
                    connectTimeout = 4000
                    readTimeout = 4000
                }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            }.getOrDefault(false)
            onResult(ok)
        }
    }

    fun patchPocketBaseRecord(
        collection: String,
        recordId: String,
        jsonPayload: String,
        authToken: String = "",
        onComplete: (Boolean) -> Unit = {}
    ) {
        thread {
            val ok = runCatching {
                val conn = (URL("$pocketBaseUrl/api/collections/$collection/records/$recordId")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "PATCH"
                    setRequestProperty("Content-Type", "application/json")
                    if (authToken.isNotBlank() && authToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $authToken")
                    }
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                OutputStreamWriter(conn.outputStream).use { it.write(jsonPayload) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    android.util.Log.e("MitravaPB", "PATCH $collection/$recordId failed ($code): $err")
                }
                conn.disconnect()
                code in 200..299
            }.getOrElse {
                android.util.Log.e("MitravaPB", "PATCH $collection/$recordId error: ${it.message}", it)
                false
            }
            onComplete(ok)
        }
    }

    fun uploadPocketBaseFile(
        collection: String,
        recordId: String,
        fieldName: String,
        fileName: String,
        bytes: ByteArray,
        authToken: String = "",
        onComplete: (Boolean) -> Unit = {}
    ) {
        thread {
            val boundary = "----MitravaBoundary${System.currentTimeMillis()}"
            val ok = runCatching {
                val conn = (URL("$pocketBaseUrl/api/collections/$collection/records/$recordId")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "PATCH"
                    setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                    if (authToken.isNotBlank() && authToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $authToken")
                    }
                    doOutput = true
                    connectTimeout = 8000
                    readTimeout = 15000
                }
                conn.outputStream.use { out ->
                    out.write("--$boundary\r\n".toByteArray())
                    out.write("Content-Disposition: form-data; name=\"$fieldName\"; filename=\"$fileName\"\r\n".toByteArray())
                    out.write("Content-Type: image/jpeg\r\n\r\n".toByteArray())
                    out.write(bytes)
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    android.util.Log.e("MitravaPB", "FILE PATCH $collection/$recordId failed ($code): $err")
                }
                conn.disconnect()
                code in 200..299
            }.getOrElse {
                android.util.Log.e("MitravaPB", "FILE PATCH $collection/$recordId error: ${it.message}", it)
                false
            }
            onComplete(ok)
        }
    }

    fun downloadPocketBaseFile(
        collection: String,
        recordId: String,
        fileName: String,
        authToken: String = "",
        onResult: (ByteArray?) -> Unit
    ) {
        thread {
            val bytes = runCatching {
                val conn = (URL("$pocketBaseUrl/api/files/$collection/$recordId/$fileName")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    if (authToken.isNotBlank() && authToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $authToken")
                    }
                    connectTimeout = 15000
                    readTimeout = 60000
                }
                val code = conn.responseCode
                val data = if (code in 200..299) conn.inputStream.use { it.readBytes() } else {
                    android.util.Log.e("MitravaPB", "GET $collection/$recordId/$fileName failed ($code)")
                    null
                }
                conn.disconnect()
                data
            }.getOrElse {
                android.util.Log.e("MitravaPB", "GET $collection/$recordId/$fileName error: ${it.message}", it)
                null
            }
            onResult(bytes)
        }
    }

    fun deletePocketBaseRecord(
        collection: String,
        recordId: String,
        authToken: String = "",
        onComplete: (Boolean) -> Unit = {}
    ) {
        thread {
            val ok = runCatching {
                val conn = (URL("$pocketBaseUrl/api/collections/$collection/records/$recordId")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "DELETE"
                    if (authToken.isNotBlank() && authToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $authToken")
                    }
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            }.getOrDefault(false)
            onComplete(ok)
        }
    }

    fun deleteR2Object(objectKey: String, onComplete: (Boolean) -> Unit = {}) {
        thread {
            val ok = runCatching {
                val conn = (URL("$r2EndpointUrl/$objectKey")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "DELETE"
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            }.getOrDefault(false)
            onComplete(ok)
        }
    }

    fun fetchRooms(authToken: String, userId: String, onResult: (List<Pair<String, String>>) -> Unit) {
        if (userId.isBlank()) {
            onResult(emptyList())
            return
        }
        thread {
            val rooms = runCatching {
                val encoded = java.net.URLEncoder.encode("user='$userId' || members~'$userId'", "UTF-8")
                val conn = (URL("$pocketBaseUrl/api/collections/boards/records?perPage=50&filter=($encoded)")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    if (authToken.isNotBlank() && authToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $authToken")
                    }
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val ids = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").findAll(body).map { it.groupValues[1] }.toList()
                val titles = Regex("\"title\"\\s*:\\s*\"([^\"]+)\"").findAll(body).map { it.groupValues[1] }.toList()
                ids.zip(titles)
            }.getOrDefault(emptyList())
            onResult(rooms)
        }
    }

    fun subscribeToBoardRealtime(
        authToken: String,
        spaceId: String,
        onUpdate: () -> Unit
    ): () -> Unit {
        var closed = false
        var activeConn: HttpURLConnection? = null
        thread {
            while (!closed) {
                runCatching {
                    val conn = (URL("$pocketBaseUrl/api/realtime").openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        setRequestProperty("Accept", "text/event-stream")
                        if (authToken.isNotBlank() && authToken != "pb-email-match") {
                            setRequestProperty("Authorization", "Bearer $authToken")
                        }
                        connectTimeout = 10000
                        readTimeout = 0
                    }
                    activeConn = conn
                    if (conn.responseCode in 200..299) {
                        val reader = conn.inputStream.bufferedReader()
                        var currentEvent = ""
                        while (!closed) {
                            val line = reader.readLine() ?: break
                            if (line.startsWith("event:")) {
                                currentEvent = line.removePrefix("event:").trim()
                            } else if (line.startsWith("data:")) {
                                val data = line.removePrefix("data:").trim()
                                if (currentEvent == "PB_CONNECT") {
                                    val clientId = runCatching {
                                        org.json.JSONObject(data).optString("clientId")
                                    }.getOrNull().orEmpty()
                                    if (clientId.isNotBlank()) {
                                        val subConn = (URL("$pocketBaseUrl/api/realtime").openConnection() as HttpURLConnection).apply {
                                            requestMethod = "POST"
                                            doOutput = true
                                            setRequestProperty("Content-Type", "application/json")
                                            if (authToken.isNotBlank() && authToken != "pb-email-match") {
                                                setRequestProperty("Authorization", "Bearer $authToken")
                                            }
                                        }
                                        subConn.outputStream.use {
                                            it.write("""{"clientId":"$clientId","subscriptions":["boards/$spaceId"]}""".toByteArray())
                                        }
                                        subConn.responseCode
                                        subConn.disconnect()
                                    }
                                } else if (data.isNotBlank()) {
                                    onUpdate()
                                }
                            }
                        }
                    }
                }
                runCatching { activeConn?.disconnect() }
                if (!closed) {
                    runCatching { Thread.sleep(3000L) }
                }
            }
        }
        return {
            closed = true
            runCatching { activeConn?.disconnect() }
        }
    }

    fun fetchBoardState(authToken: String, spaceId: String, onResult: (String?) -> Unit) {
        if (spaceId.isBlank()) {
            onResult(null)
            return
        }
        thread {
            val stateJson = runCatching {
                val conn = (URL("$pocketBaseUrl/api/collections/boards/records/$spaceId")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    if (authToken.isNotBlank() && authToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $authToken")
                    }
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                org.json.JSONObject(body).optJSONObject("board_state")?.toString()
            }.getOrNull()
            onResult(stateJson)
        }
    }

    fun fetchRoomsWithPhotos(authToken: String, userId: String, onResult: (List<Triple<String, String, String?>>) -> Unit) {
        if (userId.isBlank()) {
            onResult(emptyList())
            return
        }
        thread {
            val rooms = runCatching {
                val encoded = java.net.URLEncoder.encode("user='$userId' || members~'$userId'", "UTF-8")
                val conn = (URL("$pocketBaseUrl/api/collections/boards/records?perPage=50&filter=($encoded)")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    if (authToken.isNotBlank() && authToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $authToken")
                    }
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val items = org.json.JSONObject(body).optJSONArray("items") ?: org.json.JSONArray()
                (0 until items.length()).mapNotNull { i ->
                    val obj = items.optJSONObject(i) ?: return@mapNotNull null
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val title = obj.optString("title").ifBlank { "Untitled" }
                    val photoKey = obj.optString("avatar").takeIf { it.isNotBlank() }
                    Triple(id, title, photoKey)
                }
            }.getOrDefault(emptyList())
            onResult(rooms)
        }
    }

    fun fetchUserPhotoKey(authToken: String, userId: String, onResult: (String?) -> Unit) {
        if (userId.isBlank()) {
            onResult(null)
            return
        }
        thread {
            val key = runCatching {
                val conn = (URL("$pocketBaseUrl/api/collections/users/records/$userId")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    if (authToken.isNotBlank() && authToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $authToken")
                    }
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                Regex("\"avatar\"\\s*:\\s*\"([^\"]*)\"").find(body)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            }.getOrNull()
            onResult(key)
        }
    }

    fun subscribeRealtimeSse(
        topic: String,
        onEvent: (String) -> Unit,
        onError: (Throwable) -> Unit
    ): Thread = thread(isDaemon = true) {
        runCatching {
            val conn = (URL("$pocketBaseUrl/api/realtime")
                .openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "text/event-stream")
                connectTimeout = 5000
                readTimeout = 30000
            }
            BufferedReader(InputStreamReader(conn.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val current = line ?: continue
                    if (current.startsWith("data:")) {
                        onEvent(current.removePrefix("data:").trim())
                    }
                }
            }
            conn.disconnect()
        }.onFailure(onError)
    }

    private fun getR2PresignedUrl(method: String, objectKey: String, mimeType: String = "application/octet-stream"): String? {
        return runCatching {
            val encFile = java.net.URLEncoder.encode(objectKey, "UTF-8")
            val encMime = java.net.URLEncoder.encode(mimeType, "UTF-8")
            val conn = (URL("$pocketBaseUrl/api/r2-presign?filename=$encFile&method=$method&mimeType=$encMime")
                .openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
            }
            val code = conn.responseCode
            val body = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else ""
            conn.disconnect()
            if (code in 200..299) {
                org.json.JSONObject(body).optString("uploadUrl").takeIf { it.isNotBlank() }
            } else {
                android.util.Log.e("MitravaPB", "r2-presign $method $objectKey failed ($code): $body")
                null
            }
        }.getOrElse {
            android.util.Log.e("MitravaPB", "r2-presign $method $objectKey error: ${it.message}", it)
            null
        }
    }

    fun uploadEncryptedFileToR2(
        objectKey: String,
        file: java.io.File,
        key: javax.crypto.spec.SecretKeySpec,
        onComplete: (Boolean) -> Unit
    ) {
        thread {
            val ok = runCatching {
                val presignedUrl = getR2PresignedUrl("PUT", objectKey) ?: return@runCatching false
                val raw = file.readBytes()
                val encrypted = MitravaCrypto.encryptBytes(raw, key)
                val conn = (URL(presignedUrl)
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    setRequestProperty("Content-Type", "application/octet-stream")
                    doOutput = true
                    setFixedLengthStreamingMode(encrypted.size)
                    connectTimeout = 15000
                    readTimeout = 60000
                }
                conn.outputStream.use { it.write(encrypted) }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            }.getOrDefault(false)
            onComplete(ok)
        }
    }

    fun uploadToR2(objectKey: String, bytes: ByteArray, onComplete: (Boolean) -> Unit) {
        thread {
            val ok = runCatching {
                val presignedUrl = getR2PresignedUrl("PUT", objectKey) ?: return@runCatching false
                val conn = (URL(presignedUrl)
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    setRequestProperty("Content-Type", "application/octet-stream")
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 60000
                }
                conn.outputStream.use { it.write(bytes) }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            }.getOrDefault(false)
            onComplete(ok)
        }
    }

    fun downloadFromR2(objectKey: String, onResult: (ByteArray?) -> Unit) {
        thread {
            val bytes = runCatching {
                val presignedUrl = getR2PresignedUrl("GET", objectKey) ?: return@runCatching null
                val conn = (URL(presignedUrl)
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15000
                    readTimeout = 60000
                }
                val code = conn.responseCode
                val data = if (code in 200..299) conn.inputStream.use { it.readBytes() } else {
                    android.util.Log.e("MitravaPB", "GET $objectKey failed ($code)")
                    null
                }
                conn.disconnect()
                data
            }.getOrElse {
                android.util.Log.e("MitravaPB", "GET $objectKey error: ${it.message}", it)
                null
            }
            onResult(bytes)
        }
    }

    fun registerUser(
        username: String,
        email: String,
        password: String,
        onResult: (Boolean, String) -> Unit
    ) {
        thread {
            val (ok, msg) = runCatching {
                val payload = """{"username":"$username","email":"$email","password":"$password","passwordConfirm":"$password","name":"$username"}"""
                val conn = (URL("$pocketBaseUrl/api/collections/users/records")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload) }
                val code = conn.responseCode
                val errBody = if (code !in 200..299) conn.errorStream?.bufferedReader()?.use { it.readText() } else null
                conn.disconnect()
                if (code in 200..299) true to "Registered! You can sign in now."
                else false to "Registration failed ($code): ${errBody ?: "Bad request"}"
            }.getOrElse { false to (it.message ?: "Network error") }
            onResult(ok, msg)
        }
    }

    fun signInWithPassword(
        identity: String,
        password: String,
        onResult: (Boolean, String, String?, String?) -> Unit
    ) {
        thread {
            val res = runCatching {
                val payload = """{"identity":"$identity","password":"$password"}"""
                val conn = (URL("$pocketBaseUrl/api/collections/users/auth-with-password")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload) }
                val code = conn.responseCode
                val body = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() }
                else conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                conn.disconnect()
                if (code in 200..299) {
                    val token = Regex("\"token\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.getOrNull(1) ?: ""
                    val userId = Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.getOrNull(1) ?: ""
                    if (token.isNotBlank() && userId.isNotBlank()) {
                        Triple(true, "Signed in", token to userId)
                    } else {
                        Triple(false, "Invalid auth response from server", null)
                    }
                } else {
                    Triple(false, "Invalid email or password ($code)", null)
                }
            }.getOrElse { Triple(false, it.message ?: "Network error", null) }
            onResult(res.first, res.second, res.third?.first, res.third?.second)
        }
    }

    fun requestEmailOtp(email: String, onResult: (Boolean, String?) -> Unit) {
        thread {
            val res = runCatching {
                val payload = """{"email":"$email"}"""
                val conn = (URL("$pocketBaseUrl/api/collections/users/request-otp")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload) }
                val code = conn.responseCode
                val body = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else ""
                conn.disconnect()
                if (code in 200..299) {
                    val otpId = Regex("\"otpId\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.getOrNull(1) ?: "otp-pending"
                    true to otpId
                } else {
                    false to null
                }
            }.getOrDefault(false to null)
            onResult(res.first, res.second)
        }
    }

    fun fetchAreas(query: String, onResult: (List<String>) -> Unit) {
        thread {
            val areas = runCatching {
                val encoded = java.net.URLEncoder.encode(query, "UTF-8")
                val conn = (URL("$pocketBaseUrl/api/collections/areas/records?filter=(area_name~'$encoded')&sort=area_name")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 4000
                    readTimeout = 4000
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                Regex("\"area_name\"\\s*:\\s*\"([^\"]+)\"").findAll(body).map { it.groupValues[1] }.distinct().toList()
            }.getOrDefault(emptyList())
            onResult(areas)
        }
    }

    fun authWithOtp(otpId: String, otpCode: String, onResult: (Boolean, String, String?) -> Unit) {
        thread {
            val res = runCatching {
                val payload = """{"otpId":"$otpId","password":"$otpCode"}"""
                val conn = (URL("$pocketBaseUrl/api/collections/users/auth-with-otp")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload) }
                val code = conn.responseCode
                val body = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else ""
                conn.disconnect()
                if (code in 200..299) {
                    val token = Regex("\"token\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.getOrNull(1) ?: "pb-otp-session"
                    Triple(true, "OTP verified", token)
                } else {
                    Triple(false, "Invalid OTP (HTTP $code)", null)
                }
            }.getOrElse { Triple(false, it.message ?: "Network error", null) }
            onResult(res.first, res.second, res.third)
        }
    }
}
