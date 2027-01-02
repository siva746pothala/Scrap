package com.memories.scrap

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList

class MitravaStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("mitrava_native_cache", Context.MODE_PRIVATE)

    var userName by mutableStateOf(prefs.getString("user_name", "") ?: "")
    var userEmail by mutableStateOf(prefs.getString("user_email", "") ?: "")
    var userPhotoUri by mutableStateOf(prefs.getString("user_photo_uri", null)?.let { Uri.parse(it) })
    var userId by mutableStateOf(prefs.getString("user_id", "") ?: "")
    var pbAuthToken by mutableStateOf(prefs.getString("pb_auth_token", "") ?: "")
    var isGuest by mutableStateOf(prefs.getBoolean("is_guest", true))
    val hasValidSession: Boolean
        get() = pbAuthToken.isNotBlank() && !isGuest
    var darkTheme by mutableStateOf(prefs.getBoolean("dark_theme", true))
    var activeSpaceId by mutableStateOf("")
    var pbConnected by mutableStateOf(true)
    var r2Status by mutableStateOf("Idle (R2 Ready)")
    var useAdMob by mutableStateOf(false)
    var fcmStatus by mutableStateOf("FCM Ready (mitrava_push)")
    var lastDeepLinkCode by mutableStateOf<String?>(null)
    private var nextId by mutableIntStateOf(100)

    val spaces = mutableStateListOf<SpaceRoom>()

    val spaceItems = mutableStateMapOf<String, SnapshotStateList<CanvasItem>>()

    val spaceConnections = mutableStateMapOf<String, SnapshotStateList<CanvasConnection>>()

    val pendingSyncQueue = mutableStateListOf<SyncQueueEntry>()
    val blocklist = mutableStateListOf<String>()
    val capturedGallery = mutableStateListOf<Uri>()

    fun activeSpace(): SpaceRoom =
        spaces.firstOrNull { it.id == activeSpaceId }
            ?: spaces.firstOrNull()
            ?: SpaceRoom("empty", "No Active Space", "", emptyList())

    fun itemsForActiveSpace(): SnapshotStateList<CanvasItem> =
        spaceItems.getOrPut(activeSpaceId) { mutableStateListOf() }

    fun connectionsForActiveSpace(): SnapshotStateList<CanvasConnection> =
        spaceConnections.getOrPut(activeSpaceId) { mutableStateListOf() }

    fun saveProfile(
        name: String,
        guest: Boolean,
        email: String = userEmail,
        token: String = pbAuthToken,
        id: String = userId
    ) {
        userName = name.trim()
        userEmail = email.trim()
        pbAuthToken = token
        userId = id
        isGuest = guest
        prefs.edit()
            .putString("user_name", userName)
            .putString("user_email", userEmail)
            .putString("pb_auth_token", pbAuthToken)
            .putString("user_id", userId)
            .putBoolean("is_guest", guest)
            .apply()
    }

    fun updateUserPhoto(uri: Uri) {
        appContext.filesDir.listFiles { _, name -> name.startsWith("user_avatar") && name.endsWith(".jpg") }
            ?.forEach { it.delete() }
        val localFile = java.io.File(appContext.filesDir, "user_avatar_${System.currentTimeMillis()}.jpg")
        val savedUri = runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                localFile.outputStream().use { output -> input.copyTo(output) }
            }
            Uri.fromFile(localFile)
        }.getOrElse { uri }
        userPhotoUri = savedUri
        prefs.edit().putString("user_photo_uri", savedUri.toString()).apply()
        if (userId.isNotBlank() && pbAuthToken.isNotBlank()) {
            compressAvatarUnderLimit(localFile)?.let { bytes ->
                MitravaBackend.uploadPocketBaseFile("users", userId, "avatar", "avatar.jpg", bytes, pbAuthToken)
            }
        }
    }

    fun signOut() {
        pbAuthToken = ""
        isGuest = true
        prefs.edit().remove("pb_auth_token").putBoolean("is_guest", true).apply()
    }

    fun clearAllAuthCache() {
        userName = ""
        userEmail = ""
        userId = ""
        pbAuthToken = ""
        isGuest = true
        spaces.clear()
        spaceItems.clear()
        spaceConnections.clear()
        prefs.edit().clear().apply()
    }

    fun deleteAccount() {
        val currentUserId = userId
        val currentToken = pbAuthToken
        spaces.toList().forEach { space ->
            MitravaBackend.deletePocketBaseRecord("boards", space.id, currentToken)
            MitravaBackend.deleteR2Object("rooms/${space.id}/")
        }
        if (currentUserId.isNotBlank()) {
            MitravaBackend.deleteR2Object("users/$currentUserId/")
            MitravaBackend.deletePocketBaseRecord("users", currentUserId, currentToken)
        }
        clearAllAuthCache()
    }

    fun toggleTheme(dark: Boolean) {
        darkTheme = dark
        prefs.edit().putBoolean("dark_theme", dark).apply()
    }

    fun createSpace(name: String): SpaceRoom {
        val id = "space-${nextId++}"
        val code = "MITRA-${(1000..9999).random()}"
        val today = java.text.SimpleDateFormat("MMM dd, yyyy", java.util.Locale.getDefault())
            .format(java.util.Date())
        val creatorKey = userId.ifBlank { userName.ifBlank { "You" } }
        val room = SpaceRoom(
            id = id,
            name = name.trim(),
            inviteCode = code,
            ownerId = userId,
            members = listOf(SpaceMember(creatorKey, "✨ Ready", true)),
            createdDate = today
        )
        spaces.add(room)
        spaceItems[id] = mutableStateListOf()
        spaceConnections[id] = mutableStateListOf()
        val pbDate = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS'Z'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date())
        val payload = org.json.JSONObject().apply {
            put("title", room.name)
            if (userId.isNotBlank()) put("user", userId)
            put("board_date", pbDate)
            put("members", org.json.JSONArray().apply { put(creatorKey) })
            put("board_state", org.json.JSONObject().apply {
                put("elements", org.json.JSONObject())
                put("connections", org.json.JSONObject())
            })
        }.toString()
        MitravaBackend.postPocketBaseRecord(
            collection = "boards",
            jsonPayload = payload,
            authToken = pbAuthToken,
            onError = { err -> r2Status = "Boards save failed: $err" },
            onCreatedId = { pbId ->
                val idx = spaces.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    spaces[idx] = spaces[idx].copy(id = pbId)
                    spaceItems.remove(id)?.let { spaceItems[pbId] = it }
                    spaceConnections.remove(id)?.let { spaceConnections[pbId] = it }
                    if (activeSpaceId == id) activeSpaceId = pbId
                }
            },
            onComplete = { ok -> if (ok) r2Status = "Room '${room.name}' saved to PocketBase" }
        )
        enqueueSync("Created space '${room.name}'")
        return room
    }

    fun loadRoomsFromPocketBase() {
        pruneLocalCache()
        if (pbAuthToken.isBlank() || userId.isBlank()) return
        kotlin.concurrent.thread {
            runCatching {
                val url = java.net.URL("${MitravaBackend.pocketBaseUrl}/api/collections/users/records/${java.net.URLEncoder.encode(userId, "UTF-8")}")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    if (pbAuthToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $pbAuthToken")
                    }
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                if (conn.responseCode in 200..299) {
                    val obj = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val fetchedName = obj.optString("name").trim()
                    val blockedArr = obj.optJSONArray("blocked")
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (fetchedName.isNotBlank()) {
                            userName = fetchedName
                        }
                        if (blockedArr != null) {
                            val loaded = (0 until blockedArr.length())
                                .mapNotNull { blockedArr.optString(it).takeIf { s -> s.isNotBlank() } }
                            loaded.forEach { if (!blocklist.contains(it)) blocklist.add(it) }
                        }
                    }
                }
                conn.disconnect()
            }
        }
        val localUserFile = appContext.filesDir
            .listFiles { _, name -> name.startsWith("user_avatar") && name.endsWith(".jpg") }
            ?.maxByOrNull { it.lastModified() }
        if (localUserFile != null && localUserFile.exists()) {
            val fileUri = Uri.fromFile(localUserFile)
            if (userPhotoUri != fileUri) {
                userPhotoUri = fileUri
                prefs.edit().putString("user_photo_uri", fileUri.toString()).apply()
            }
        } else if (userPhotoUri == null || userPhotoUri?.scheme == "content") {
            MitravaBackend.fetchUserPhotoKey(pbAuthToken, userId) { fileName ->
                if (!fileName.isNullOrBlank()) {
                    MitravaBackend.downloadPocketBaseFile("users", userId, fileName, pbAuthToken) { bytes ->
                        if (bytes != null) {
                            val newFile = java.io.File(appContext.filesDir, "user_avatar_${System.currentTimeMillis()}.jpg")
                            runCatching { newFile.writeBytes(bytes) }.onSuccess {
                                val uri = Uri.fromFile(newFile)
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    userPhotoUri = uri
                                    prefs.edit().putString("user_photo_uri", uri.toString()).apply()
                                }
                            }
                        }
                    }
                }
            }
        }
        MitravaBackend.fetchRoomsWithPhotos(pbAuthToken, userId) { remoteRooms ->
            android.util.Log.d("MitravaBlock", "loadRoomsFromPocketBase: userId=$userId userName=$userName rooms=${remoteRooms.size}")
            remoteRooms.forEach { (id, name, avatarName) ->
                val localFile = appContext.filesDir
                    .listFiles { _, fName -> fName.startsWith("room_${id}_avatar") && fName.endsWith(".jpg") }
                    ?.maxByOrNull { it.lastModified() }
                val initialPhotoUri = if (localFile != null && localFile.exists()) Uri.fromFile(localFile) else null
                if (spaces.none { it.id == id || it.name == name }) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (spaces.none { it.id == id || it.name == name }) {
                            spaces.add(
                                SpaceRoom(
                                    id = id,
                                    name = name,
                                    inviteCode = "MITRA-${id.take(4).uppercase()}",
                                    photoUri = initialPhotoUri,
                                    members = listOf(SpaceMember(userName.ifBlank { "You" }, "✨ Ready", true))
                                )
                            )
                        }
                    }
                }
                if (initialPhotoUri == null && !avatarName.isNullOrBlank()) {
                    MitravaBackend.downloadPocketBaseFile("boards", id, avatarName, pbAuthToken) { bytes ->
                        if (bytes != null) {
                            val newFile = java.io.File(appContext.filesDir, "room_${id}_avatar_${System.currentTimeMillis()}.jpg")
                            runCatching { newFile.writeBytes(bytes) }.onSuccess {
                                val uri = Uri.fromFile(newFile)
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    val currentIdx = spaces.indexOfFirst { it.id == id }
                                    if (currentIdx >= 0) {
                                        spaces[currentIdx] = spaces[currentIdx].copy(photoUri = uri)
                                    }
                                }
                            }
                        }
                    }
                }
                loadBoardStateFromPocketBase(id)
                refreshSpaceMeta(id)
            }
        }
    }

    val memberNames = mutableStateMapOf<String, String>()
    val memberAvatars = mutableStateMapOf<String, Uri>()
    val liveCanvasMembers = mutableStateMapOf<String, List<String>>()

    fun displayNameForMember(memberId: String): String {
        val resolved = memberNames[memberId]?.takeIf { it.isNotBlank() }
        if (resolved != null) return resolved
        if (memberId == userId && userName.isNotBlank()) return userName
        return memberId
    }

    fun setCanvasPresence(spaceId: String, active: Boolean) {
        if (spaceId.isBlank() || userId.isBlank()) return
        val current = liveCanvasMembers[spaceId].orEmpty().toMutableList()
        if (active) {
            if (!current.contains(userId)) current.add(userId)
        } else {
            current.remove(userId)
        }
        liveCanvasMembers[spaceId] = current
        if (pbAuthToken.isBlank()) return
        MitravaBackend.fetchBoardState(pbAuthToken, spaceId) { stateJson ->
            val rootObj = runCatching {
                if (stateJson.isNullOrBlank()) org.json.JSONObject() else org.json.JSONObject(stateJson)
            }.getOrDefault(org.json.JSONObject())
            val presenceObj = rootObj.optJSONObject("presence") ?: org.json.JSONObject()
            if (active) {
                presenceObj.put(userId, System.currentTimeMillis())
            } else {
                presenceObj.remove(userId)
            }
            rootObj.put("presence", presenceObj)
            val payload = org.json.JSONObject().apply {
                put("board_state", rootObj)
            }.toString()
            MitravaBackend.patchPocketBaseRecord("boards", spaceId, payload, pbAuthToken)
        }
    }

    fun avatarUriForMember(memberId: String): Uri? {
        if (memberId == userId) return userPhotoUri
        return memberAvatars[memberId]
    }

    private fun resolveMemberNames(ids: List<String>) {
        if (pbAuthToken.isBlank()) return
        val toFetch = ids.distinct().filter { it.isNotBlank() && !memberNames.containsKey(it) }
        if (toFetch.isEmpty()) return
        kotlin.concurrent.thread {
            val resolved = mutableMapOf<String, String>()
            toFetch.forEach { id ->
                runCatching {
                    val url = java.net.URL("${MitravaBackend.pocketBaseUrl}/api/collections/users/records/${java.net.URLEncoder.encode(id, "UTF-8")}")
                    val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "GET"
                        if (pbAuthToken != "pb-email-match") {
                            setRequestProperty("Authorization", "Bearer $pbAuthToken")
                        }
                        connectTimeout = 5000
                        readTimeout = 5000
                    }
                    if (conn.responseCode in 200..299) {
                        val obj = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        val name = obj.optString("name")
                        if (name.isNotBlank()) resolved[id] = name
                        val avatarFile = obj.optString("avatar")
                        if (avatarFile.isNotBlank() && !memberAvatars.containsKey(id)) {
                            MitravaBackend.downloadPocketBaseFile("users", id, avatarFile, pbAuthToken) { bytes ->
                                if (bytes != null) {
                                    val file = java.io.File(appContext.filesDir, "member_avatar_${id}.jpg")
                                    runCatching { file.writeBytes(bytes) }.onSuccess {
                                        val uri = Uri.fromFile(file)
                                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                                            memberAvatars[id] = uri
                                        }
                                    }
                                }
                            }
                        }
                    }
                    conn.disconnect()
                }
            }
            if (resolved.isNotEmpty()) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                    memberNames.putAll(resolved)
                }
            }
        }
    }

    fun refreshSpaceMeta(spaceId: String) {
        if (pbAuthToken.isBlank() || spaceId.isBlank()) return
        kotlin.concurrent.thread {
            val rec = runCatching {
                val url = java.net.URL("${MitravaBackend.pocketBaseUrl}/api/collections/boards/records/$spaceId")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    if (pbAuthToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $pbAuthToken")
                    }
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                if (conn.responseCode in 200..299) {
                    org.json.JSONObject(conn.inputStream.bufferedReader().readText())
                } else {
                    android.util.Log.d("MitravaBlock", "refreshSpaceMeta($spaceId) HTTP ${conn.responseCode}")
                    null
                }
            }.getOrNull() ?: return@thread

            val ownerId = rec.optString("owner").ifBlank { rec.optString("user") }
            val membersArr = rec.optJSONArray("members")
            val parsedMembers = buildList {
                if (membersArr != null) {
                    for (i in 0 until membersArr.length()) {
                        val m = membersArr.optString(i)
                        if (m.isNotBlank()) add(SpaceMember(m, "✨ Ready", true))
                    }
                }
            }
            val blockedArr = rec.optJSONArray("blocked")
            val parsedBlocked = buildList {
                if (blockedArr != null) {
                    for (i in 0 until blockedArr.length()) {
                        val b = blockedArr.optString(i)
                        if (b.isNotBlank()) add(b)
                    }
                }
                if (ownerId.isNotBlank()) {
                    val ownerRec = runCatching {
                        val url = java.net.URL("${MitravaBackend.pocketBaseUrl}/api/collections/users/records/$ownerId")
                        val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "GET"
                            if (pbAuthToken != "pb-email-match") {
                                setRequestProperty("Authorization", "Bearer $pbAuthToken")
                            }
                            connectTimeout = 8000
                            readTimeout = 8000
                        }
                        if (conn.responseCode in 200..299) {
                            org.json.JSONObject(conn.inputStream.bufferedReader().readText())
                        } else null
                    }.getOrNull()
                    val ownerBlocked = ownerRec?.optJSONArray("blocked")
                    if (ownerBlocked != null) {
                        for (i in 0 until ownerBlocked.length()) {
                            val b = ownerBlocked.optString(i)
                            if (b.isNotBlank() && !contains(b)) add(b)
                        }
                    }
                }
            }
            android.util.Log.d("MitravaBlock", "refreshSpaceMeta($spaceId) owner=$ownerId members=${parsedMembers.map { it.name }} blocked=$parsedBlocked")
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                val idx = spaces.indexOfFirst { it.id == spaceId }
                if (idx >= 0) {
                    val cur = spaces[idx]
                    spaces[idx] = cur.copy(
                        ownerId = ownerId.ifBlank { cur.ownerId },
                        members = if (parsedMembers.isNotEmpty()) parsedMembers else cur.members,
                        blockedMembers = parsedBlocked
                    )
                }
            }
            resolveMemberNames(parsedMembers.map { it.name })
        }
    }

    fun loadBoardStateFromPocketBase(spaceId: String) {
        if (pbAuthToken.isBlank() || spaceId.isBlank()) return
        MitravaBackend.fetchBoardState(pbAuthToken, spaceId) { stateJson ->
            if (stateJson.isNullOrBlank()) return@fetchBoardState
            val rootObj = runCatching { org.json.JSONObject(stateJson) }.getOrNull() ?: return@fetchBoardState
            val presenceObj = rootObj.optJSONObject("presence")
            if (presenceObj != null) {
                val now = System.currentTimeMillis()
                val liveIds = buildList {
                    val pKeys = presenceObj.keys()
                    while (pKeys.hasNext()) {
                        val uid = pKeys.next()
                        val ts = presenceObj.optLong(uid, 0L)
                        if (ts > 0L && (now - ts) <= 90_000L) {
                            add(uid)
                        }
                    }
                }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (liveCanvasMembers[spaceId] != liveIds) liveCanvasMembers[spaceId] = liveIds
                }
                resolveMemberNames(liveIds)
            }
            val elements = rootObj.optJSONObject("elements") ?: return@fetchBoardState
            val keys = elements.keys()
            val remoteIds = mutableSetOf<Int>()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = elements.optJSONObject(key) ?: continue
                val itemId = obj.optInt("id", key.toIntOrNull() ?: continue)
                remoteIds.add(itemId)
                val type = runCatching { CanvasItemType.valueOf(obj.optString("type")) }.getOrNull() ?: continue
                val border = runCatching { PolaroidBorder.valueOf(obj.optString("border")) }.getOrDefault(PolaroidBorder.CLASSIC)
                val filter = runCatching { PhotoFilter.valueOf(obj.optString("filter")) }.getOrDefault(PhotoFilter.NORMAL)
                val r2Key = obj.optString("r2Key").takeIf { it.isNotBlank() }
                val ext = when (type) {
                    CanvasItemType.VIDEO_NOTE -> "mp4"
                    CanvasItemType.AUDIO_NOTE -> "m4a"
                    else -> "jpg"
                }
                val localFileName = "item_${spaceId}_${itemId}.$ext"
                val localItemFile = java.io.File(appContext.cacheDir, localFileName)
                val initialUri = if (localItemFile.exists()) Uri.fromFile(localItemFile) else null
                val attachedArr = obj.optJSONArray("attachedStickers")
                val stickerDownloads = mutableListOf<Triple<Int, String, String>>()
                val attachedList = buildList {
                    if (attachedArr != null) {
                        for (sIdx in 0 until attachedArr.length()) {
                            val sObj = attachedArr.optJSONObject(sIdx) ?: continue
                            val sType = runCatching { CanvasItemType.valueOf(sObj.optString("type")) }.getOrNull() ?: continue
                            val sId = sObj.optInt("id")
                            val sExt = when (sType) {
                                CanvasItemType.VIDEO_NOTE -> "mp4"
                                CanvasItemType.AUDIO_NOTE -> "m4a"
                                else -> "jpg"
                            }
                            val sFileName = "item_${spaceId}_${sId}.$sExt"
                            val sFile = java.io.File(appContext.cacheDir, sFileName)
                            val parsed =
                                CanvasItem(
                                    id = sId,
                                    type = sType,
                                    imageUri = if (sFile.exists()) Uri.fromFile(sFile) else null,
                                    innerRotation = sObj.optDouble("innerRotation", 0.0).toFloat(),
                                    border = runCatching { PolaroidBorder.valueOf(sObj.optString("border")) }.getOrDefault(PolaroidBorder.CLASSIC),
                                    filter = runCatching { PhotoFilter.valueOf(sObj.optString("filter")) }.getOrDefault(PhotoFilter.NORMAL),
                                    title = sObj.optString("title"),
                                    body = sObj.optString("body"),
                                    author = sObj.optString("author", "You"),
                                    x = sObj.optDouble("x", 0.0).toFloat(),
                                    y = sObj.optDouble("y", 0.0).toFloat(),
                                    scale = sObj.optDouble("scale", 1.0).toFloat(),
                                    rotation = sObj.optDouble("rotation", 0.0).toFloat(),
                                    doodleStrokes = parseDoodleStrokes(sObj.optJSONArray("doodleStrokes"))
                                )
                            add(parsed)
                            if (parsed.imageUri == null) {
                                // Boards saved before attached stickers carried r2Key still have the upload under the derived key.
                                val sKey = sObj.optString("r2Key").takeIf { it.isNotBlank() }
                                    ?: "rooms/$spaceId/item_$sId.enc".takeIf { parsed.isImageSticker }
                                if (sKey != null) stickerDownloads.add(Triple(sId, sKey, sFileName))
                            }
                        }
                    }
                }
                val item = CanvasItem(
                    id = itemId,
                    type = type,
                    title = obj.optString("title"),
                    body = obj.optString("body"),
                    author = obj.optString("author", "You"),
                    x = obj.optDouble("x", 80.0).toFloat(),
                    y = obj.optDouble("y", 80.0).toFloat(),
                    scale = obj.optDouble("scale", 1.0).toFloat(),
                    rotation = obj.optDouble("rotation", 0.0).toFloat(),
                    innerRotation = obj.optDouble("innerRotation", 0.0).toFloat(),
                    imageUri = initialUri,
                    border = border,
                    filter = filter,
                    reactions = buildMap {
                        val rObj = obj.optJSONObject("reactions")
                        if (rObj != null) {
                            rObj.keys().forEach { k ->
                                val v = rObj.optInt(k, 0)
                                if (v > 0) put(k, v)
                            }
                        }
                    },
                    reactionUsers = buildMap {
                        val ruObj = obj.optJSONObject("reactionUsers")
                        if (ruObj != null) {
                            ruObj.keys().forEach { k ->
                                val arr = ruObj.optJSONArray(k)
                                if (arr != null) {
                                    val users = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                                    if (users.isNotEmpty()) put(k, users)
                                }
                            }
                        }
                    },
                    attachedStickers = attachedList,
                    doodleStrokes = parseDoodleStrokes(obj.optJSONArray("doodleStrokes")),
                    dateKey = obj.optString("dateKey").ifBlank { todayDateKey() }
                )
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                    val list = spaceItems.getOrPut(spaceId) { mutableStateListOf() }
                    // An item can move between the board and a photo, so look for its local image in both places.
                    val localUris = list.flatMap { listOf(it) + it.attachedStickers }
                        .mapNotNull { local -> local.imageUri?.let { local.id to it } }
                        .toMap()
                    val merged = item.copy(
                        imageUri = localUris[itemId] ?: item.imageUri,
                        attachedStickers = item.attachedStickers.map { it.copy(imageUri = localUris[it.id] ?: it.imageUri) }
                    )
                    val existingIdx = list.indexOfFirst { it.id == itemId }
                    if (existingIdx < 0) {
                        list.add(merged)
                    } else if (list[existingIdx] != merged) {
                        // Writing an identical item would still recompose the whole canvas.
                        list[existingIdx] = merged
                    }
                    if (itemId >= nextId) nextId = itemId + 1
                    if (r2Key != null) pendingR2Uploads.remove(itemId)
                }
                stickerDownloads.forEach { (stickerId, objectKey, fileName) ->
                    fetchAndDecryptToCache(spaceId = spaceId, objectKey = objectKey, targetFileName = fileName) { uri ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            val list = spaceItems[spaceId] ?: return@post
                            list.indices.forEach { i ->
                                val current = list[i]
                                if (current.id == stickerId) {
                                    list[i] = current.copy(imageUri = uri)
                                } else if (current.attachedStickers.any { it.id == stickerId }) {
                                    list[i] = current.copy(
                                        attachedStickers = current.attachedStickers.map {
                                            if (it.id == stickerId) it.copy(imageUri = uri) else it
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                if (initialUri == null && r2Key != null) {
                    fetchAndDecryptToCache(
                        spaceId = spaceId,
                        objectKey = r2Key,
                        targetFileName = localFileName,
                        onFailed = {
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                spaceItems[spaceId]?.removeAll { it.id == itemId && it.imageUri == null }
                            }
                        }
                    ) { uri ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            val list = spaceItems[spaceId] ?: return@post
                            val idx = list.indexOfFirst { it.id == itemId }
                            if (idx >= 0) {
                                list[idx] = list[idx].copy(imageUri = uri)
                            }
                        }
                    }
                }
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                val list = spaceItems.getOrPut(spaceId) { mutableStateListOf() }
                list.removeAll { it.id !in remoteIds && !pendingR2Uploads.containsKey(it.id) }
            }
        }
    }

    fun joinSpaceByCode(code: String, onResult: (SpaceRoom?, String?) -> Unit = { _, _ -> }) {
        val cleanCode = code.trim()
        val idPrefix = cleanCode.removePrefix("MITRA-").removePrefix("mitra-").lowercase()
        val memberKey = userId.ifBlank { userName.ifBlank { "You" } }
        val existingIdx = spaces.indexOfFirst {
            it.inviteCode.equals(cleanCode, ignoreCase = true) ||
                it.id.equals(cleanCode, ignoreCase = true) ||
                it.id.startsWith(idPrefix, ignoreCase = true)
        }
        if (existingIdx >= 0) {
            val existing = spaces[existingIdx]
            val updatedMembers = if (existing.members.any { it.name.equals(memberKey, ignoreCase = true) }) {
                existing.members
            } else {
                existing.members + SpaceMember(memberKey, "✨ Ready", true)
            }
            val updated = existing.copy(members = updatedMembers)
            spaces[existingIdx] = updated
            activeSpaceId = updated.id
            syncSpaceMembersToPocketBase(updated)
            onResult(updated, null)
            return
        }
        if (pbAuthToken.isBlank()) {
            onResult(null, "Please sign in to join a room.")
            return
        }
        kotlin.concurrent.thread {
            var errorMsg: String? = null
            val found = runCatching {
                val isShortCode = cleanCode.startsWith("MITRA-", ignoreCase = true) || cleanCode.length <= 6
                val urlStr = if (!isShortCode) {
                    "${MitravaBackend.pocketBaseUrl}/api/collections/boards/records/${java.net.URLEncoder.encode(cleanCode, "UTF-8")}"
                } else {
                    val filter = java.net.URLEncoder.encode("id ~ '$idPrefix'", "UTF-8")
                    "${MitravaBackend.pocketBaseUrl}/api/collections/boards/records?filter=$filter&perPage=1"
                }
                val url = java.net.URL(urlStr)
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    if (pbAuthToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $pbAuthToken")
                    }
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().readText()
                    if (!isShortCode) {
                        org.json.JSONObject(body)
                    } else {
                        val items = org.json.JSONObject(body).optJSONArray("items")
                        if (items != null && items.length() > 0) items.getJSONObject(0) else null
                    }
                } else {
                    errorMsg = "Server error (${conn.responseCode})"
                    null
                }
            }.getOrElse {
                errorMsg = it.message ?: "Network error"
                null
            }

            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (found != null) {
                    val roomId = found.optString("id")
                    val title = found.optString("title").ifBlank { "Shared Room" }
                    val ownerId = found.optString("owner").ifBlank { found.optString("user") }
                    val blockedArr = found.optJSONArray("blocked")
                    val blockedList = buildList {
                        if (blockedArr != null) {
                            for (i in 0 until blockedArr.length()) {
                                val b = blockedArr.optString(i)
                                if (b.isNotBlank()) add(b)
                            }
                        }
                    }
                    val meName = userName.ifBlank { "You" }
                    val isBlocked = blockedList.any {
                        (userId.isNotBlank() && it.equals(userId, ignoreCase = true)) ||
                            it.equals(meName, ignoreCase = true)
                    }
                    if (isBlocked) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            onResult(null, "You are blocked from '$title' and cannot join or open this room.")
                        }
                    } else {
                    val invite = "MITRA-${roomId.take(4).uppercase()}"
                    val membersArr = found.optJSONArray("members")
                    val members = mutableListOf<SpaceMember>()
                    if (membersArr != null) {
                        for (i in 0 until membersArr.length()) {
                            val m = membersArr.optString(i)
                            if (m.isNotBlank()) members.add(SpaceMember(m, "✨ Ready", true))
                        }
                    }
                    if (ownerId.isNotBlank() && members.none { it.name.equals(ownerId, ignoreCase = true) }) {
                        members.add(0, SpaceMember(ownerId, "✨ Ready", true))
                    }
                    if (members.none { it.name.equals(memberKey, ignoreCase = true) }) {
                        members.add(SpaceMember(memberKey, "✨ Ready", true))
                    }
                    val room = SpaceRoom(
                        id = roomId,
                        name = title,
                        inviteCode = invite,
                        ownerId = ownerId,
                        members = members
                    )
                    spaces.add(room)
                    spaceItems.putIfAbsent(room.id, mutableStateListOf())
                    spaceConnections.putIfAbsent(room.id, mutableStateListOf())
                    activeSpaceId = room.id
                    syncSpaceMembersToPocketBase(room)
                    resolveMemberNames(members.map { it.name })
                    onResult(room, null)
                    }
                } else {
                    onResult(null, errorMsg ?: "Room not found for code '$cleanCode'")
                }
            }
        }
    }

    private fun syncSpaceMembersToPocketBase(room: SpaceRoom) {
        if (pbAuthToken.isBlank()) return
        val membersArr = org.json.JSONArray().apply {
            room.members.forEach { put(it.name) }
        }
        val blockedArr = org.json.JSONArray().apply {
            blocklist.forEach { put(it) }
        }
        val payload = org.json.JSONObject().apply {
            put("members", membersArr)
            put("blocked", blockedArr)
        }.toString()
        MitravaBackend.patchPocketBaseRecord("boards", room.id, payload, pbAuthToken)
    }

    fun leaveOrDeleteSpace(spaceId: String) {
        val space = spaces.firstOrNull { it.id == spaceId }
        val meKey = userId.ifBlank { userName.ifBlank { "You" } }
        val isOwner = space == null || space.ownerId.isBlank() || space.ownerId == userId
        spaces.removeAll { it.id == spaceId }
        spaceItems.remove(spaceId)
        spaceConnections.remove(spaceId)
        if (activeSpaceId == spaceId) {
            activeSpaceId = spaces.firstOrNull()?.id ?: ""
        }
        if (isOwner) {
            MitravaBackend.deletePocketBaseRecord("boards", spaceId, pbAuthToken)
            MitravaBackend.deleteR2Object("rooms/$spaceId/")
            enqueueSync("Deleted space $spaceId from PocketBase & R2")
        } else {
            val updated = space.copy(members = space.members.filterNot { it.name.equals(meKey, ignoreCase = true) })
            syncSpaceMembersToPocketBase(updated)
            enqueueSync("Left group space $spaceId")
        }
    }

    fun renameSpace(spaceId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val idx = spaces.indexOfFirst { it.id == spaceId }
        if (idx >= 0) {
            spaces[idx] = spaces[idx].copy(name = trimmed)
            if (pbAuthToken.isNotBlank()) {
                val escaped = trimmed.replace("\\", "\\\\").replace("\"", "\\\"")
                MitravaBackend.patchPocketBaseRecord(
                    collection = "boards",
                    recordId = spaceId,
                    jsonPayload = """{"title":"$escaped"}""",
                    authToken = pbAuthToken
                )
            }
            enqueueSync("Renamed space to '$trimmed'")
        }
    }

    fun updateSpacePhoto(spaceId: String, uri: Uri) {
        val idx = spaces.indexOfFirst { it.id == spaceId }
        if (idx >= 0) {
            appContext.filesDir.listFiles { _, name -> name.startsWith("room_${spaceId}_avatar") && name.endsWith(".jpg") }
                ?.forEach { it.delete() }
            val localFile = java.io.File(appContext.filesDir, "room_${spaceId}_avatar_${System.currentTimeMillis()}.jpg")
            val savedUri = runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    localFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                Uri.fromFile(localFile)
            }.getOrElse { uri }
            spaces[idx] = spaces[idx].copy(photoUri = savedUri)
            if (pbAuthToken.isNotBlank()) {
                compressAvatarUnderLimit(localFile)?.let { bytes ->
                    MitravaBackend.uploadPocketBaseFile("boards", spaceId, "avatar", "avatar.jpg", bytes, pbAuthToken)
                }
            }
        }
    }

    private fun compressAvatarUnderLimit(file: java.io.File, maxBytes: Int = 50_000): ByteArray? {
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return null
        return compressBytesUnderLimit(raw, maxBytes = maxBytes, maxDim = 512)
    }

    private fun compressBytesUnderLimit(raw: ByteArray, maxBytes: Int = 50_000, maxDim: Int = 1024): ByteArray {
        val orientation = runCatching {
            android.media.ExifInterface(java.io.ByteArrayInputStream(raw)).getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)
        if (raw.size <= maxBytes && orientation == android.media.ExifInterface.ORIENTATION_NORMAL) return raw
        val boundsOpts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size, boundsOpts)
        var sampleSize = 1
        while (boundsOpts.outWidth / sampleSize > maxDim * 2 || boundsOpts.outHeight / sampleSize > maxDim * 2) {
            sampleSize *= 2
        }
        val decodeOpts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOpts) ?: return raw
        val matrix = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        }
        val bmp = if (!matrix.isIdentity) {
            android.graphics.Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        } else decoded
        val scaled = if (bmp.width > maxDim || bmp.height > maxDim) {
            val ratio = minOf(maxDim.toFloat() / bmp.width, maxDim.toFloat() / bmp.height)
            android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
        } else bmp
        var quality = 85
        val out = java.io.ByteArrayOutputStream()
        do {
            out.reset()
            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, out)
            quality -= 10
        } while (out.size() > maxBytes && quality >= 20)
        return out.toByteArray()
    }

    private fun fetchAndDecryptAvatar(objectKey: String, targetFileName: String, onUriReady: (Uri) -> Unit) {
        MitravaBackend.downloadFromR2(objectKey) { encrypted ->
            if (encrypted == null) return@downloadFromR2
            val key = MitravaCrypto.deriveKey(userName.ifBlank { "guest" }, "mitrava-salt-v1".toByteArray())
            val decrypted = runCatching { MitravaCrypto.decryptBytes(encrypted, key) }.getOrNull() ?: return@downloadFromR2
            val file = java.io.File(appContext.filesDir, targetFileName)
            runCatching { file.writeBytes(decrypted) }.onSuccess {
                onUriReady(Uri.fromFile(file))
            }
        }
    }

    private var cachedKeyPassphrase: String? = null
    private var cachedSecretKey: javax.crypto.spec.SecretKeySpec? = null

    @Synchronized
    private fun getEncryptionKey(spaceId: String = activeSpaceId): javax.crypto.spec.SecretKeySpec {
        val pass = spaceId.ifBlank { userName.ifBlank { "guest" } }
        val existing = cachedSecretKey
        if (existing != null && cachedKeyPassphrase == pass) return existing
        return MitravaCrypto.deriveKey(pass, "mitrava-salt-v1".toByteArray()).also {
            cachedKeyPassphrase = pass
            cachedSecretKey = it
        }
    }

    val pendingR2Uploads = mutableStateMapOf<Int, Boolean>()

    private fun saveToMitravaGallery(bytes: ByteArray, displayName: String) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return
        runCatching {
            val resolver = appContext.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(
                    android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                    "${android.os.Environment.DIRECTORY_PICTURES}/Mitrava"
                )
            }
            val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
        }
    }

    private fun fetchAndDecryptToCache(
        spaceId: String,
        objectKey: String,
        targetFileName: String,
        onFailed: () -> Unit = {},
        onUriReady: (Uri) -> Unit
    ) {
        fun attemptDownload(attempt: Int) {
            MitravaBackend.downloadFromR2(objectKey) { encrypted ->
                if (encrypted == null) {
                    if (attempt < 3) {
                        syncHandler.postDelayed({ attemptDownload(attempt + 1) }, attempt * 2000L)
                    } else {
                        onFailed()
                    }
                    return@downloadFromR2
                }
                // Use the file's own room, which may no longer be the open one.
                val key = getEncryptionKey(spaceId)
                val decrypted = runCatching { MitravaCrypto.decryptBytes(encrypted, key) }.getOrNull() ?: run {
                    onFailed()
                    return@downloadFromR2
                }
                val file = java.io.File(appContext.cacheDir, targetFileName)
                runCatching { file.writeBytes(decrypted) }.onSuccess {
                    trimMediaCacheIfNeeded()
                    onUriReady(Uri.fromFile(file))
                }.onFailure {
                    onFailed()
                }
            }
        }
        attemptDownload(1)
    }

    private fun trimMediaCacheIfNeeded(maxBytes: Long = 200L * 1024L * 1024L) {
        runCatching {
            // Photo stickers, voice notes and camera shots created on this phone.
            val localPrefixes = listOf("cutout_", "voice_", "mitrava_")
            val files = appContext.cacheDir.listFiles { f ->
                f.isFile && (f.name.startsWith("item_") || localPrefixes.any { f.name.startsWith(it) })
            }?.sortedBy { it.lastModified() } ?: return
            var total = files.sumOf { it.length() }
            if (total <= maxBytes) return
            val inUse = (
                spaceItems.values.toList()
                    .flatMap { it.toList() }
                    .flatMap { listOf(it) + it.attachedStickers }
                    .mapNotNull { it.imageUri?.lastPathSegment } +
                    capturedGallery.toList().mapNotNull { it.lastPathSegment }
                ).toSet()
            // A new local file may not be on a board or copied to the upload queue yet.
            val recentCutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
            for (f in files) {
                if (total <= maxBytes) break
                if (f.name in inUse) continue
                if (!f.name.startsWith("item_") && f.lastModified() > recentCutoff) continue
                val len = f.length()
                if (f.delete()) {
                    total -= len
                }
            }
        }
    }

    private val mediaUploadExecutor = java.util.concurrent.Executors.newFixedThreadPool(2)

    private fun uploadEncryptedMediaToR2(uri: Uri, objectKey: String, onDone: (Boolean) -> Unit = {}) {
        r2Status = "Encrypting & uploading to R2..."
        mediaUploadExecutor.execute {
            val raw = runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull() ?: run {
                onDone(false)
                return@execute
            }
            val bytes = if (uri.toString().endsWith(".png", ignoreCase = true)) {
                raw
            } else {
                compressBytesUnderLimit(raw, maxBytes = 50_000, maxDim = 1024)
            }
            val key = getEncryptionKey()
            val encrypted = MitravaCrypto.encryptBytes(bytes, key)
            fun attemptUpload(attempt: Int) {
                MitravaBackend.uploadToR2(objectKey, encrypted) { ok ->
                    if (ok) {
                        r2Status = "Encrypted media uploaded to R2"
                        onDone(true)
                    } else if (attempt < 3) {
                        r2Status = "Retrying R2 upload (${attempt + 1}/3)..."
                        syncHandler.postDelayed({ attemptUpload(attempt + 1) }, attempt * 1500L)
                    } else {
                        r2Status = "R2 upload failed after 3 attempts"
                        onDone(false)
                    }
                }
            }
            attemptUpload(1)
        }
    }

    fun todayDateKey(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    var selectedDateKey by mutableStateOf(todayDateKey())

    fun shiftSelectedDate(days: Int) {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val cal = java.util.Calendar.getInstance()
        cal.time = runCatching { sdf.parse(selectedDateKey) }.getOrNull() ?: java.util.Date()
        cal.add(java.util.Calendar.DAY_OF_YEAR, days)
        selectedDateKey = sdf.format(cal.time)
    }

    /** Unscaled on-screen heights in px, reported by the canvas. */
    val itemHeights = mutableMapOf<Int, Float>()

    private fun visualBottom(item: CanvasItem): Float {
        val height = itemHeights[item.id] ?: (appContext.resources.displayMetrics.density * when (item.type) {
            CanvasItemType.POLAROID -> 286f
            CanvasItemType.EMOJI_STICKER -> 160f
            CanvasItemType.DOODLE -> 120f
            CanvasItemType.VIDEO_NOTE -> 210f
            CanvasItemType.AUDIO_NOTE -> 190f
            CanvasItemType.TEXT_STICKER -> 72f
        })
        // Items scale around their center.
        return item.y + height * (1f + item.scale) / 2f
    }

    fun addCanvasItem(item: CanvasItem): CanvasItem {
        if (isCurrentUserBlockedInSpace(activeSpace())) return item
        val list = itemsForActiveSpace()
        val targetDate = item.dateKey.ifBlank { selectedDateKey }
        // The lowest item on screen, which is not necessarily the last one in the list.
        val lowest = list.filter { it.dateKey.ifBlank { todayDateKey() } == targetDate }
            .maxByOrNull { visualBottom(it) }
        val placedX = lowest?.x ?: item.x
        val placedY = lowest?.let { visualBottom(it) + 16f * appContext.resources.displayMetrics.density } ?: item.y
        val itemId = java.util.concurrent.ThreadLocalRandom.current().nextInt(100_000, Int.MAX_VALUE)
        val withId = item.copy(
            id = itemId,
            author = userName.ifBlank { "You" },
            x = placedX,
            y = placedY,
            dateKey = targetDate
        )
        list.add(withId)
        if (withId.imageUri != null) {
            val targetSpaceId = activeSpaceId
            val objectKey = "rooms/$targetSpaceId/item_${withId.id}.enc"
            pendingR2Uploads[withId.id] = true
            val itemJson = org.json.JSONObject().apply {
                put("id", withId.id)
                put("type", withId.type.name)
                put("title", withId.title)
                put("body", withId.body)
                put("author", withId.author)
                put("x", withId.x.toDouble())
                put("y", withId.y.toDouble())
                put("scale", withId.scale.toDouble())
                put("rotation", withId.rotation.toDouble())
                put("border", withId.border.name)
                put("filter", withId.filter.name)
                put("dateKey", withId.dateKey.ifBlank { todayDateKey() })
                put("r2Key", objectKey)
            }.toString()
            mediaUploadExecutor.execute {
                val localPath = UploadQueueDb.copyUriToPendingFile(appContext, withId.imageUri, objectKey)
                if (localPath != null) {
                    val db = UploadQueueDb.getInstance(appContext)
                    val rowId = db.insertPending(
                        itemId = withId.id,
                        spaceId = targetSpaceId,
                        localPath = localPath,
                        objectKey = objectKey,
                        authToken = pbAuthToken,
                        itemJson = itemJson
                    )
                    val file = java.io.File(localPath)
                    val key = MitravaCrypto.deriveKey(targetSpaceId, "mitrava-salt-v1".toByteArray())
                    MitravaBackend.uploadEncryptedFileToR2(objectKey, file, key) { ok ->
                        if (ok) {
                            runCatching { file.delete() }
                            db.deleteRow(rowId)
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                pendingR2Uploads.remove(withId.id)
                                syncBoardStateToPocketBase(targetSpaceId)
                            }
                            enqueueSync("Uploaded ${withId.type.name} to R2 & PocketBase")
                        } else {
                            R2UploadWorker.enqueueQueue(appContext)
                        }
                    }
                } else {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        pendingR2Uploads.remove(withId.id)
                        spaceItems[targetSpaceId]?.removeAll { it.id == withId.id }
                    }
                }
            }
            enqueueSync("Uploading ${withId.type.name} in background")
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                val liveData = androidx.work.WorkManager.getInstance(appContext)
                    .getWorkInfosForUniqueWorkLiveData("r2_upload_queue")
                val observer = object : androidx.lifecycle.Observer<List<androidx.work.WorkInfo>> {
                    override fun onChanged(value: List<androidx.work.WorkInfo>) {
                        val state = value.firstOrNull()?.state ?: return
                        if (state.isFinished) {
                            liveData.removeObserver(this)
                            if (state == androidx.work.WorkInfo.State.SUCCEEDED && activeSpaceId == targetSpaceId) {
                                r2Status = "Encrypted media uploaded to R2"
                            }
                        }
                    }
                }
                liveData.observeForever(observer)
            }
        } else {
            syncBoardStateToPocketBase()
            enqueueSync("Synced ${withId.type.name} to PocketBase")
        }
        return withId
    }

    fun removeCanvasItem(itemId: Int) {
        pendingR2Uploads.remove(itemId)
        itemsForActiveSpace().removeAll { it.id == itemId }
        connectionsForActiveSpace().removeAll { it.fromItemId == itemId || it.toItemId == itemId }
        syncBoardStateToPocketBase()
        enqueueSync("Removed item #$itemId")
    }

    private fun syncBoardStateToPocketBase(spaceId: String = activeSpaceId) {
        if (pbAuthToken.isBlank() || spaceId.isBlank()) return
        val elements = org.json.JSONObject()
        val items = spaceItems[spaceId] ?: return
        items.forEach { item ->
            val obj = org.json.JSONObject().apply {
                put("id", item.id)
                put("type", item.type.name)
                put("title", item.title)
                put("body", item.body)
                put("author", item.author)
                put("x", item.x.toDouble())
                put("y", item.y.toDouble())
                put("scale", item.scale.toDouble())
                put("rotation", item.rotation.toDouble())
                put("border", item.border.name)
                put("filter", item.filter.name)
                if (item.reactions.isNotEmpty()) {
                    put("reactions", org.json.JSONObject().apply {
                        item.reactions.forEach { (k, v) -> put(k, v) }
                    })
                }
                if (item.reactionUsers.isNotEmpty()) {
                    put("reactionUsers", org.json.JSONObject().apply {
                        item.reactionUsers.forEach { (k, users) ->
                            put(k, org.json.JSONArray().apply { users.forEach { put(it) } })
                        }
                    })
                }
                put("dateKey", item.dateKey.ifBlank { todayDateKey() })
                if (item.imageUri != null && !pendingR2Uploads.containsKey(item.id)) {
                    put("r2Key", "rooms/$spaceId/item_${item.id}.enc")
                }
                if (item.attachedStickers.isNotEmpty()) {
                    val stickersArr = org.json.JSONArray()
                    item.attachedStickers.forEach { s ->
                        stickersArr.put(org.json.JSONObject().apply {
                            put("id", s.id)
                            put("type", s.type.name)
                            put("title", s.title)
                            put("body", s.body)
                            put("author", s.author)
                            put("x", s.x.toDouble())
                            put("y", s.y.toDouble())
                            put("scale", s.scale.toDouble())
                            put("rotation", s.rotation.toDouble())
                            put("innerRotation", s.innerRotation.toDouble())
                            put("border", s.border.name)
                            put("filter", s.filter.name)
                            if (s.isImageSticker && !pendingR2Uploads.containsKey(s.id)) {
                                put("r2Key", "rooms/$spaceId/item_${s.id}.enc")
                            }
                            if (s.doodleStrokes.isNotEmpty()) {
                                put("doodleStrokes", serializeDoodleStrokes(s.doodleStrokes))
                            }
                        })
                    }
                    put("attachedStickers", stickersArr)
                }
                if (item.doodleStrokes.isNotEmpty()) {
                    put("doodleStrokes", serializeDoodleStrokes(item.doodleStrokes))
                }
                if (item.innerRotation != 0f) {
                    put("innerRotation", item.innerRotation.toDouble())
                }
            }
            elements.put(item.id.toString(), obj)
        }
        val payload = org.json.JSONObject().apply {
            put("board_state", org.json.JSONObject().apply {
                put("elements", elements)
                put("connections", org.json.JSONObject())
            })
        }.toString()
        MitravaBackend.patchPocketBaseRecord("boards", spaceId, payload, pbAuthToken)
    }

    fun addReaction(itemId: Int, emoji: String) {
        val list = itemsForActiveSpace()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx >= 0) {
            val item = list[idx]
            val updated = item.reactions.toMutableMap()
            updated[emoji] = (updated[emoji] ?: 0) + 1
            list[idx] = item.copy(reactions = updated)
        }
    }

    private val syncHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val syncRunnable = Runnable { syncBoardStateToPocketBase() }

    fun recenterCanvasItems() {
        val list = itemsForActiveSpace()
        if (list.isEmpty()) return
        val avgX = list.map { it.x }.average().toFloat()
        val avgY = list.map { it.y }.average().toFloat()
        val dx = 120f - avgX
        val dy = 160f - avgY
        for (i in list.indices) {
            list[i] = list[i].copy(x = list[i].x + dx, y = list[i].y + dy)
        }
        syncBoardStateToPocketBase()
    }

    fun updateItemCaption(itemId: Int, caption: String) {
        val list = itemsForActiveSpace()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx >= 0) {
            list[idx] = list[idx].copy(title = caption.trim())
            syncBoardStateToPocketBase()
        }
    }

    fun updateItemBorder(itemId: Int, border: PolaroidBorder) {
        val list = itemsForActiveSpace()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx >= 0) {
            list[idx] = list[idx].copy(border = border)
            syncBoardStateToPocketBase()
        }
    }

    fun updateItemFilter(itemId: Int, filter: PhotoFilter) {
        val list = itemsForActiveSpace()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx >= 0) {
            list[idx] = list[idx].copy(filter = filter)
            syncBoardStateToPocketBase()
        }
    }

    fun updateItemAdjustments(
        itemId: Int,
        caption: String,
        border: PolaroidBorder,
        filter: PhotoFilter,
        rotation: Float,
        imageOffsetX: Float,
        imageOffsetY: Float
    ) {
        val list = itemsForActiveSpace()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx >= 0) {
            list[idx] = list[idx].copy(
                title = caption,
                border = border,
                filter = filter,
                rotation = rotation,
                imageOffsetX = imageOffsetX,
                imageOffsetY = imageOffsetY
            )
            syncBoardStateToPocketBase()
            enqueueSync("Adjusted item #$itemId")
        }
    }

    fun toggleReaction(itemId: Int, emoji: String) {
        val list = itemsForActiveSpace()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx >= 0) {
            val item = list[idx]
            val me = userName.ifBlank { userId.ifBlank { "You" } }
            val usersMap = item.reactionUsers.toMutableMap()
            val currentUsers = (usersMap[emoji] ?: emptyList()).toMutableList()
            if (currentUsers.any { it.equals(me, ignoreCase = true) }) {
                currentUsers.removeAll { it.equals(me, ignoreCase = true) }
            } else {
                currentUsers.add(me)
            }
            if (currentUsers.isEmpty()) usersMap.remove(emoji) else usersMap[emoji] = currentUsers

            val countsMap = item.reactions.toMutableMap()
            if (currentUsers.isEmpty()) countsMap.remove(emoji) else countsMap[emoji] = currentUsers.size

            list[idx] = item.copy(reactions = countsMap, reactionUsers = usersMap)
            syncBoardStateToPocketBase()
        }
    }

    fun updateItemTransform(itemId: Int, dx: Float, dy: Float, scaleDelta: Float, rotationDelta: Float) {
        val list = itemsForActiveSpace()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx >= 0) {
            val item = list[idx]
            list[idx] = item.copy(
                x = item.x + dx,
                y = item.y + dy,
                scale = (item.scale * scaleDelta).coerceIn(0.4f, 4.0f),
                rotation = item.rotation + rotationDelta
            )
            syncHandler.removeCallbacks(syncRunnable)
            syncHandler.postDelayed(syncRunnable, 500L)
        }
    }

    fun updateItemInnerRotation(itemId: Int, rotationDelta: Float) {
        val list = itemsForActiveSpace()
        val idx = list.indexOfFirst { it.id == itemId }
        if (idx >= 0) {
            val item = list[idx]
            list[idx] = item.copy(innerRotation = item.innerRotation + rotationDelta)
            syncHandler.removeCallbacks(syncRunnable)
            syncHandler.postDelayed(syncRunnable, 500L)
        }
    }

    fun findOverlappingPhotoId(
        itemId: Int,
        photoWidthPx: Float = 600f,
        photoHeightPx: Float = 750f,
        measuredSize: (Int) -> Pair<Float, Float>? = { null }
    ): Int? {
        val list = itemsForActiveSpace()
        val item = list.firstOrNull { it.id == itemId } ?: return null
        if (item.type != CanvasItemType.EMOJI_STICKER &&
            item.type != CanvasItemType.TEXT_STICKER &&
            item.type != CanvasItemType.DOODLE &&
            item.type != CanvasItemType.POLAROID
        ) return null

        val (itemW, itemH) = measuredSize(item.id) ?: when (item.type) {
            CanvasItemType.EMOJI_STICKER -> 160f to 160f
            CanvasItemType.DOODLE -> 360f to 240f
            CanvasItemType.TEXT_STICKER -> 360f to 160f
            CanvasItemType.POLAROID -> photoWidthPx to photoHeightPx
            else -> 240f to 160f
        }
        val cx = item.x + itemW / 2f
        val cy = item.y + itemH / 2f
        val itemDate = item.dateKey.ifBlank { todayDateKey() }
        // The canvas draws earlier polaroids on top, so the first match is the topmost.
        return list.firstOrNull { p ->
            if (p.id == itemId || p.type != CanvasItemType.POLAROID) return@firstOrNull false
            if (p.dateKey.ifBlank { todayDateKey() } != itemDate) return@firstOrNull false
            val (targetW, targetH) = measuredSize(p.id) ?: (photoWidthPx to photoHeightPx)
            val dx = cx - (p.x + targetW / 2f)
            val dy = cy - (p.y + targetH / 2f)
            val rad = Math.toRadians(p.rotation.toDouble())
            val cos = kotlin.math.cos(rad).toFloat()
            val sin = kotlin.math.sin(rad).toFloat()
            kotlin.math.abs(dx * cos + dy * sin) <= targetW * p.scale / 2f &&
                kotlin.math.abs(dy * cos - dx * sin) <= targetH * p.scale / 2f
        }?.id
    }

    /**
     * Attaches [itemId] onto [photoId]. Both items are transformed (scale/rotation) around
     * their own center, so the math is done center-to-center to keep the sticker exactly
     * where the user dropped it, anywhere on the photo or its frame.
     */
    fun attachItemToPhoto(
        itemId: Int,
        photoId: Int,
        photoSize: Pair<Float, Float> = 0f to 0f,
        itemSize: Pair<Float, Float> = 0f to 0f
    ) {
        val list = itemsForActiveSpace()
        val itemIdx = list.indexOfFirst { it.id == itemId }
        val photoIdx = list.indexOfFirst { it.id == photoId }
        if (itemIdx < 0 || photoIdx < 0 || itemIdx == photoIdx) return

        val item = list[itemIdx]
        val photo = list[photoIdx]
        val (pw, ph) = photoSize
        val (iw, ih) = itemSize
        val dx = (item.x + iw / 2f) - (photo.x + pw / 2f)
        val dy = (item.y + ih / 2f) - (photo.y + ph / 2f)
        val rad = Math.toRadians((-photo.rotation).toDouble())
        val cos = kotlin.math.cos(rad).toFloat()
        val sin = kotlin.math.sin(rad).toFloat()
        val pScale = photo.scale.coerceAtLeast(0.1f)
        val rx = (dx * cos - dy * sin) / pScale
        val ry = (dx * sin + dy * cos) / pScale

        val attached = item.copy(
            x = pw / 2f + rx - iw / 2f,
            y = ph / 2f + ry - ih / 2f,
            scale = (item.scale / pScale).coerceIn(0.2f, 4.0f),
            rotation = item.rotation - photo.rotation
        )
        list[photoIdx] = photo.copy(attachedStickers = photo.attachedStickers + attached)
        list.removeAt(itemIdx)
        syncBoardStateToPocketBase()
    }

    fun detachStickerFromPhoto(
        photoId: Int,
        stickerId: Int,
        photoSize: Pair<Float, Float> = 0f to 0f,
        itemSize: Pair<Float, Float> = 0f to 0f
    ) {
        val list = itemsForActiveSpace()
        val photoIdx = list.indexOfFirst { it.id == photoId }
        if (photoIdx < 0) return
        val photo = list[photoIdx]
        val sticker = photo.attachedStickers.firstOrNull { it.id == stickerId } ?: return

        val (pw, ph) = photoSize
        val (iw, ih) = itemSize
        val pScale = photo.scale
        val rad = Math.toRadians(photo.rotation.toDouble())
        val cos = kotlin.math.cos(rad).toFloat()
        val sin = kotlin.math.sin(rad).toFloat()
        val rx = (sticker.x + iw / 2f - pw / 2f) * pScale
        val ry = (sticker.y + ih / 2f - ph / 2f) * pScale
        val absX = photo.x + pw / 2f + (rx * cos - ry * sin) - iw / 2f
        val absY = photo.y + ph / 2f + (rx * sin + ry * cos) - ih / 2f

        val detached = sticker.copy(
            x = absX,
            y = absY,
            scale = (sticker.scale * pScale).coerceIn(0.4f, 4.0f),
            rotation = sticker.rotation + photo.rotation
        )
        list[photoIdx] = photo.copy(
            attachedStickers = photo.attachedStickers.filterNot { it.id == stickerId }
        )
        list.add(detached)
        syncBoardStateToPocketBase()
    }

    fun addConnection(fromId: Int, toId: Int, style: ConnectionStyle, curveOffset: Float) {
        if (fromId == toId) return
        connectionsForActiveSpace().add(
            CanvasConnection(nextId++, fromId, toId, style, curveOffset)
        )
        enqueueSync("Synced ${style.label} connection")
    }

    fun enqueueSync(description: String) {
        pendingSyncQueue.add(SyncQueueEntry(nextId++, description, if (pbConnected) "Synced" else "Queued"))
        r2Status = if (pbConnected) "Synced (${pendingSyncQueue.size} ops)" else "Offline Queue (${pendingSyncQueue.size})"
    }

    fun flushSyncQueue() {
        pbConnected = true
        for (i in pendingSyncQueue.indices) {
            pendingSyncQueue[i] = pendingSyncQueue[i].copy(status = "Synced")
        }
        r2Status = "All ${pendingSyncQueue.size} ops synced to R2"
    }

    private fun syncBlockedToUserRecord() {
        if (pbAuthToken.isBlank() || userId.isBlank()) return
        kotlin.concurrent.thread {
            runCatching {
                val url = java.net.URL("${MitravaBackend.pocketBaseUrl}/api/collections/users/records/${java.net.URLEncoder.encode(userId, "UTF-8")}")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    if (pbAuthToken != "pb-email-match") {
                        setRequestProperty("Authorization", "Bearer $pbAuthToken")
                    }
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                if (conn.responseCode in 200..299) {
                    val obj = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val fetchedName = obj.optString("name").trim()
                    val blockedArr = obj.optJSONArray("blocked")
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (fetchedName.isNotBlank()) {
                            userName = fetchedName
                        }
                        if (blockedArr != null) {
                            val loaded = (0 until blockedArr.length())
                                .mapNotNull { blockedArr.optString(it).takeIf { s -> s.isNotBlank() } }
                            loaded.forEach { if (!blocklist.contains(it)) blocklist.add(it) }
                        }
                    }
                }
                conn.disconnect()
            }
        }
        val blockedArr = org.json.JSONArray().apply {
            blocklist.forEach { put(it) }
        }
        val payload = org.json.JSONObject().apply {
            put("blocked", blockedArr)
        }.toString()
        MitravaBackend.patchPocketBaseRecord("users", userId, payload, pbAuthToken)
    }

    fun blockUser(name: String) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty() && !blocklist.contains(trimmed)) {
            blocklist.add(trimmed)
            if (activeSpaceId.isNotBlank()) {
                syncSpaceMembersToPocketBase(activeSpace())
            }
            syncBlockedToUserRecord()
            enqueueSync("Blocked user $trimmed")
        }
    }

    fun reportItem(itemId: Int, author: String) {
        blockUser(author)
        enqueueSync("Reported item #$itemId by $author")
    }

    fun isCurrentUserBlockedInSpace(space: SpaceRoom): Boolean {
        val me = userName.ifBlank { "You" }
        val blocked = space.blockedMembers.any {
            (userId.isNotBlank() && it.equals(userId, ignoreCase = true)) ||
                it.equals(me, ignoreCase = true)
        }
        android.util.Log.d("MitravaBlock", "isBlocked(${space.id}) userId=$userId userName=$me blockedMembers=${space.blockedMembers} -> $blocked")
        return blocked
    }

    fun unblockUser(name: String) {
        val trimmed = name.trim()
        val removed = blocklist.removeAll { it.equals(trimmed, ignoreCase = true) }
        if (activeSpaceId.isNotBlank()) {
            val idx = spaces.indexOfFirst { it.id == activeSpaceId }
            if (idx >= 0) {
                val cur = spaces[idx]
                spaces[idx] = cur.copy(
                    blockedMembers = cur.blockedMembers.filterNot { it.equals(trimmed, ignoreCase = true) }
                )
            }
            if (removed) {
                syncSpaceMembersToPocketBase(activeSpace())
            }
        }
        if (removed) {
            syncBlockedToUserRecord()
            enqueueSync("Unblocked user $trimmed")
        }
    }

    fun pruneLocalCache(maxAgeDays: Int = 7) {
        kotlin.concurrent.thread {
            // Also trim here, so files created on this phone are capped even if nothing is downloaded.
            trimMediaCacheIfNeeded()
            val cutoff = System.currentTimeMillis() - maxAgeDays * 24L * 60L * 60L * 1000L
            appContext.filesDir.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun refreshRemoteConfig() {
        MitravaBackend.fetchAdMobFlag { flag ->
            useAdMob = flag
        }
    }

    fun exportEncryptedBackup(): String {
        val space = activeSpace()
        val items = itemsForActiveSpace()
        val raw = buildString {
            append("{\"space\":\"${space.name}\",\"code\":\"${space.inviteCode}\",\"count\":${items.size}}")
        }
        val key = MitravaCrypto.deriveKey(userName.ifBlank { "guest" }, "mitrava-salt-v1".toByteArray())
        return MitravaCrypto.encrypt(raw, key)
    }

    private fun serializeDoodleStrokes(strokes: List<DoodleStroke>): org.json.JSONArray {
        val arr = org.json.JSONArray()
        strokes.forEach { stroke ->
            val ptsArr = org.json.JSONArray()
            stroke.points.forEach { pt ->
                ptsArr.put(org.json.JSONObject().apply {
                    put("x", pt.x.toDouble())
                    put("y", pt.y.toDouble())
                })
            }
            arr.put(org.json.JSONObject().apply {
                put("color", (stroke.color.value shr 32).toInt())
                put("width", stroke.strokeWidth.toDouble())
                put("points", ptsArr)
            })
        }
        return arr
    }

    private fun parseDoodleStrokes(arr: org.json.JSONArray?): List<DoodleStroke> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val ptsArr = obj.optJSONArray("points") ?: continue
                val pts = buildList {
                    for (j in 0 until ptsArr.length()) {
                        val pObj = ptsArr.optJSONObject(j) ?: continue
                        add(
                            androidx.compose.ui.geometry.Offset(
                                pObj.optDouble("x", 0.0).toFloat(),
                                pObj.optDouble("y", 0.0).toFloat()
                            )
                        )
                    }
                }
                if (pts.size > 1) {
                    add(
                        DoodleStroke(
                            points = pts,
                            color = androidx.compose.ui.graphics.Color(obj.optInt("color", android.graphics.Color.WHITE)),
                            strokeWidth = obj.optDouble("width", 6.0).toFloat()
                        )
                    )
                }
            }
        }
    }
}
