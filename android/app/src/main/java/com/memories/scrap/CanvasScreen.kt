package com.memories.scrap

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asAndroidBitmap
import kotlin.math.pow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun CanvasScreen(
    store: MitravaStore,
    onOpenCamera: () -> Unit,
    modifier: Modifier = Modifier
) {
    val space = store.activeSpace()
    val items = store.itemsForActiveSpace()
    val connections = store.connectionsForActiveSpace()

    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var zoom by remember { mutableFloatStateOf(1f) }

    var showDoodleDialog by remember { mutableStateOf(false) }
    var showStickerDialog by remember { mutableStateOf(false) }
    var showConnectionDialog by remember { mutableStateOf(false) }
    var showTextDialog by remember { mutableStateOf(false) }
    var showAudioDialog by remember { mutableStateOf(false) }
    var showMembersDialog by remember { mutableStateOf(false) }
    var isRecordingAudio by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableStateOf(0) }
    var pendingAdjustUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingAdjustItemId by remember { mutableStateOf<Int?>(null) }
    var collageFilter by remember { mutableStateOf<CanvasItemType?>(null) }
    var backupPreview by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    val dateItems = items.filter { it.dateKey.ifBlank { store.todayDateKey() } == store.selectedDateKey }
    val visibleItems = if (collageFilter == null) dateItems else dateItems.filter { it.type == collageFilter }

    var audioRecorder by remember { mutableStateOf<android.media.MediaRecorder?>(null) }
    var audioFile by remember { mutableStateOf<java.io.File?>(null) }
    var pendingVideoUri by remember { mutableStateOf<android.net.Uri?>(null) }

    androidx.compose.runtime.LaunchedEffect(isRecordingAudio) {
        if (isRecordingAudio) {
            recordingSeconds = 0
            while (isRecordingAudio && recordingSeconds < 15) {
                kotlinx.coroutines.delay(1000L)
                recordingSeconds += 1
            }
            if (isRecordingAudio) {
                runCatching { audioRecorder?.stop(); audioRecorder?.release() }
                audioRecorder = null
                isRecordingAudio = false
                val file = audioFile
                if (file != null && file.exists()) {
                    store.addCanvasItem(
                        CanvasItem(0, CanvasItemType.AUDIO_NOTE, "Voice Note", "Tap to play", imageUri = android.net.Uri.fromFile(file))
                    )
                }
                showAudioDialog = false
            }
        }
    }

    val startAudioRecording = {
        val file = java.io.File(context.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
        val recorder = android.media.MediaRecorder().apply {
            setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
            setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
            setOutputFile(file.absolutePath)
            setMaxDuration(15_000)
            prepare()
            start()
        }
        audioFile = file
        audioRecorder = recorder
        isRecordingAudio = true
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runCatching { startAudioRecording() }
        }
    }

    val videoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = pendingVideoUri
        if (result.resultCode == android.app.Activity.RESULT_OK && uri != null) {
            store.addCanvasItem(
                CanvasItem(0, CanvasItemType.VIDEO_NOTE, "Video Clip", "Recorded video", imageUri = uri)
            )
        }
        pendingVideoUri = null
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris ->
        if (uris.size == 1) {
            pendingAdjustUri = uris.first()
        } else if (uris.size > 1) {
            uris.take(10).forEachIndexed { index, uri ->
                store.addCanvasItem(
                    CanvasItem(
                        id = 0,
                        type = CanvasItemType.POLAROID,
                        title = "",
                        imageUri = uri,
                        x = 40f + (index % 3) * 60f,
                        y = 40f + (index / 3) * 60f
                    )
                )
            }
        }
    }

    val cutoutPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val inputImage = InputImage.fromFilePath(context, uri)
                val options = SubjectSegmenterOptions.Builder()
                    .enableForegroundBitmap()
                    .build()
                SubjectSegmentation.getClient(options).process(inputImage)
                    .addOnSuccessListener { result ->
                        val fg: Bitmap? = result.foregroundBitmap
                        val outUri = if (fg != null) {
                            val trimmed = trimTransparentMargins(fg)
                            val outFile = java.io.File(context.cacheDir, "cutout_${System.currentTimeMillis()}.png")
                            java.io.FileOutputStream(outFile).use { fos ->
                                trimmed.compress(Bitmap.CompressFormat.PNG, 100, fos)
                            }
                            android.net.Uri.fromFile(outFile)
                        } else {
                            uri
                        }
                        store.addCanvasItem(
                            CanvasItem(
                                id = 0,
                                type = CanvasItemType.EMOJI_STICKER,
                                title = if (fg != null) "AI Cutout" else "Sticker",
                                imageUri = outUri
                            )
                        )
                    }
            }
        }
    }

    var activeItemId by remember { mutableStateOf<Int?>(null) }
    var hasDraggedActiveItem by remember { mutableStateOf(false) }
    var pendingAttachPair by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var pendingDetachPair by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var canvasWidth by remember { mutableStateOf(0f) }
    var canvasHeight by remember { mutableStateOf(0f) }
    androidx.compose.runtime.DisposableEffect(store.activeSpaceId) {
        val spaceId = store.activeSpaceId
        if (spaceId.isNotBlank()) {
            store.setCanvasPresence(spaceId, true)
            store.loadBoardStateFromPocketBase(spaceId)
            store.refreshSpaceMeta(spaceId)
        }
        val closeSse = if (spaceId.isNotBlank() && store.pbAuthToken.isNotBlank()) {
            MitravaBackend.subscribeToBoardRealtime(store.pbAuthToken, spaceId) {
                store.loadBoardStateFromPocketBase(spaceId)
                store.refreshSpaceMeta(spaceId)
            }
        } else {
            {}
        }
        onDispose {
            if (spaceId.isNotBlank()) {
                store.setCanvasPresence(spaceId, false)
            }
            closeSse()
        }
    }

    androidx.compose.runtime.LaunchedEffect(store.activeSpaceId, store.selectedDateKey, canvasWidth > 0f) {
        if (canvasWidth > 0f && canvasHeight > 0f) {
            val last = visibleItems.lastOrNull()
            if (last != null) {
                panX = (canvasWidth / 2f) - (last.x * zoom) - (105f * zoom)
                panY = (canvasHeight / 2f) - (last.y * zoom) - (130f * zoom)
            } else {
                panX = 0f
                panY = 0f
            }
        }
    }
    var prevItemCount by remember { mutableStateOf(visibleItems.size) }
    androidx.compose.runtime.LaunchedEffect(visibleItems.size) {
        if (visibleItems.size > prevItemCount && canvasWidth > 0f && canvasHeight > 0f) {
            visibleItems.lastOrNull()?.let { newest ->
                panX = (canvasWidth / 2f) - (newest.x * zoom) - (105f * zoom)
                panY = (canvasHeight / 2f) - (newest.y * zoom) - (130f * zoom)
            }
        }
        prevItemCount = visibleItems.size
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val photoWidthPx = with(density) { 210.dp.toPx() }
    val photoHeightPx = with(density) { 260.dp.toPx() }

    val flyingEmojis = remember { mutableStateListOf<FlyingEmoji>() }
    fun spawnFlyingEmojis(emoji: String) {
        val baseId = System.currentTimeMillis()
        repeat(12) { i ->
            flyingEmojis.add(
                FlyingEmoji(
                    id = baseId + i,
                    emoji = emoji,
                    xFraction = 0.08f + (i / 11f) * 0.84f + (kotlin.random.Random.nextFloat() - 0.5f) * 0.08f,
                    delayMs = (i % 4) * 90 + kotlin.random.Random.nextInt(0, 60),
                    driftX = (kotlin.random.Random.nextFloat() - 0.5f) * 80f
                )
            )
        }
    }

    val prevReactionCounts = remember(store.activeSpaceId) { mutableStateMapOf<Pair<Int, String>, Int>() }
    androidx.compose.runtime.LaunchedEffect(visibleItems.map { it.id to it.reactions }) {
        visibleItems.forEach { item ->
            item.reactions.forEach { (emoji, count) ->
                val key = item.id to emoji
                val prev = prevReactionCounts[key]
                if (prev != null && count > prev) {
                    spawnFlyingEmojis(emoji)
                }
                prevReactionCounts[key] = count
            }
        }
    }

    val isBlockedInRoom = store.isCurrentUserBlockedInSpace(space)
    Column(modifier = modifier.fillMaxSize()) {
        if (isBlockedInRoom) {
            androidx.compose.material3.Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "You are blocked in this room (Read-Only)",
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
        // Interactive pan/zoom canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { size ->
                    canvasWidth = size.width.toFloat()
                    canvasHeight = size.height.toFloat()
                }
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            if (event.changes.size == 1 && event.changes[0].pressed && !event.changes[0].previousPressed) {
                                activeItemId = null
                                hasDraggedActiveItem = false
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                            if (event.changes.all { !it.pressed }) {
                                if (hasDraggedActiveItem) {
                                    activeItemId?.let { releasedId ->
                                        val photoId = store.findOverlappingPhotoId(releasedId, photoWidthPx, photoHeightPx)
                                        if (photoId != null) {
                                            pendingAttachPair = releasedId to photoId
                                        }
                                    }
                                }
                                activeItemId = null
                                hasDraggedActiveItem = false
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoomChange, rotationChange ->
                        val targetId = activeItemId
                        if (targetId != null) {
                            if (pan.getDistance() > 2f) {
                                hasDraggedActiveItem = true
                            }
                            store.updateItemTransform(
                                targetId,
                                pan.x / zoom,
                                pan.y / zoom,
                                zoomChange,
                                rotationChange
                            )
                        } else {
                            panX += pan.x
                            panY += pan.y
                            zoom = (zoom * zoomChange).coerceIn(0.5f, 2.5f)
                        }
                    }
                }
        ) {
            // Bezier Connections Layer
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        translationX = panX,
                        translationY = panY,
                        scaleX = zoom,
                        scaleY = zoom
                    )
            ) {
                connections.forEach { conn ->
                    val from = items.firstOrNull { it.id == conn.fromItemId }
                    val to = items.firstOrNull { it.id == conn.toItemId }
                    if (from != null && to != null) {
                        val start = Offset(from.x + 120f, from.y + 80f)
                        val end = Offset(to.x + 120f, to.y + 80f)
                        val mid = Offset((start.x + end.x) / 2f, (start.y + end.y) / 2f - conn.curveOffset)
                        val path = Path().apply {
                            moveTo(start.x, start.y)
                            quadraticTo(mid.x, mid.y, end.x, end.y)
                        }
                        drawPath(
                            path = path,
                            color = conn.style.color,
                            style = Stroke(width = 6f, cap = StrokeCap.Round)
                        )
                    }
                }
            }

            // Draggable/Scalable/Rotatable Items Layer
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        translationX = panX,
                        translationY = panY,
                        scaleX = zoom,
                        scaleY = zoom
                    )
            ) {
                visibleItems.sortedBy { it.type != CanvasItemType.POLAROID }.forEach { item ->
                    CanvasItemView(
                        item = item,
                        isUploading = store.pendingR2Uploads.containsKey(item.id),
                        onTouchStart = { activeItemId = item.id },
                        onTransform = { dx, dy, s, r ->
                            store.updateItemTransform(item.id, dx, dy, s, r)
                        },
                        onDetachSticker = { stickerId ->
                            pendingDetachPair = item.id to stickerId
                        },
                        onUpdateBorder = { border -> store.updateItemBorder(item.id, border) },
                        onUpdateFilter = { filter -> store.updateItemFilter(item.id, filter) },
                        onToggleReaction = { emoji ->
                            store.toggleReaction(item.id, emoji)
                            spawnFlyingEmojis(emoji)
                        },
                        onReact = { emoji -> store.addReaction(item.id, emoji) },
                        onDelete = { store.removeCanvasItem(item.id) },
                        onReport = { store.reportItem(item.id, item.author) },
                        onBlockUser = { store.blockUser(item.author) },
                        onEditCaption = { newCaption -> store.updateItemCaption(item.id, newCaption) },
                        onAdjustPhoto = {
                            pendingAdjustItemId = item.id
                            pendingAdjustUri = item.imageUri
                        }
                    )
                }
            }

            if (flyingEmojis.isNotEmpty() && canvasHeight > 0f && canvasWidth > 0f) {
                Box(modifier = Modifier.fillMaxSize()) {
                    flyingEmojis.forEach { fe ->
                        androidx.compose.runtime.key(fe.id) {
                            val progress = remember { androidx.compose.animation.core.Animatable(0f) }
                            androidx.compose.runtime.LaunchedEffect(fe.id) {
                                kotlinx.coroutines.delay(fe.delayMs.toLong())
                                progress.animateTo(
                                    targetValue = 1f,
                                    animationSpec = androidx.compose.animation.core.tween(
                                        durationMillis = 1800,
                                        easing = androidx.compose.animation.core.FastOutSlowInEasing
                                    )
                                )
                                flyingEmojis.remove(fe)
                            }
                            val p = progress.value
                            val startY = canvasHeight * 0.92f
                            val yPx = startY - (p * canvasHeight * 0.88f)
                            val xPx = (fe.xFraction * canvasWidth) + (fe.driftX * kotlin.math.sin(p * Math.PI.toFloat() * 2f))
                            val alpha = if (p < 0.15f) p / 0.15f else if (p > 0.75f) (1f - p) / 0.25f else 1f
                            val scale = 0.8f + (0.5f * kotlin.math.sin(p * Math.PI.toFloat()))
                            Text(
                                text = fe.emoji,
                                fontSize = 30.sp,
                                modifier = Modifier
                                    .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
                                    .graphicsLayer(alpha = alpha.coerceIn(0f, 1f), scaleX = scale, scaleY = scale)
                            )
                        }
                    }
                }
            }

            androidx.compose.material3.Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp),
                shape = androidx.compose.foundation.shape.CircleShape,
                shadowElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(onClick = { store.shiftSelectedDate(-1) }) { Text("<") }
                    val displayDate = store.selectedDateKey.split("-").let { p ->
                        if (p.size == 3) "${p[2]}-${p[1]}-${p[0]}" else store.selectedDateKey
                    }
                    Text(
                        text = if (store.selectedDateKey == store.todayDateKey()) "Today ($displayDate)" else displayDate,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clickable {
                            val parts = store.selectedDateKey.split("-")
                            val cal = java.util.Calendar.getInstance()
                            val year = parts.getOrNull(0)?.toIntOrNull() ?: cal.get(java.util.Calendar.YEAR)
                            val month = (parts.getOrNull(1)?.toIntOrNull()?.minus(1)) ?: cal.get(java.util.Calendar.MONTH)
                            val day = parts.getOrNull(2)?.toIntOrNull() ?: cal.get(java.util.Calendar.DAY_OF_MONTH)
                            android.app.DatePickerDialog(
                                context,
                                { _, y, m, d ->
                                    store.selectedDateKey = String.format(java.util.Locale.US, "%04d-%02d-%02d", y, m + 1, d)
                                },
                                year,
                                month,
                                day
                            ).show()
                        }
                    )
                    TextButton(onClick = { store.shiftSelectedDate(1) }) { Text(">") }
                }
            }

            val liveIds = store.liveCanvasMembers[space.id].orEmpty()
            if (space.members.size > 1 && liveIds.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    liveIds.forEach { memberId ->
                        val avatarUri = store.avatarUriForMember(memberId)
                        val displayName = store.displayNameForMember(memberId)
                        val avatarColor = space.members.firstOrNull { it.name == memberId }?.avatarColor ?: Color(0xFF6366F1)
                        val avatarBitmap = remember(avatarUri) {
                            avatarUri?.let {
                                runCatching {
                                    context.contentResolver.openInputStream(it)?.use { stream ->
                                        android.graphics.BitmapFactory.decodeStream(stream)?.asImageBitmap()
                                    }
                                }.getOrNull()
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(avatarColor, androidx.compose.foundation.shape.CircleShape)
                                .clickable { showMembersDialog = true },
                            contentAlignment = Alignment.Center
                        ) {
                            if (avatarBitmap != null) {
                                Image(
                                    bitmap = avatarBitmap,
                                    contentDescription = displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Text(
                                    displayName.take(1).uppercase(),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom Canvas Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!isBlockedInRoom) {
            Button(onClick = {
                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Text("Polaroid") }
            OutlinedButton(onClick = onOpenCamera) { Text("CameraX") }
            OutlinedButton(onClick = { showTextDialog = true }) { Text("Text") }
            OutlinedButton(onClick = { showStickerDialog = true }) { Text("Emojis") }
            OutlinedButton(onClick = {
                cutoutPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Text("Photo Sticker") }
            OutlinedButton(onClick = { showDoodleDialog = true }) { Text("Doodle") }
            OutlinedButton(onClick = { showAudioDialog = true }) {
                Text(if (isRecordingAudio) "\u25CF Recording" else "Audio")
            }
            OutlinedButton(onClick = {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, "mitrava_${System.currentTimeMillis()}.mp4")
                    put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                }
                val uri = context.contentResolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    pendingVideoUri = uri
                    val intent = Intent(android.provider.MediaStore.ACTION_VIDEO_CAPTURE).apply {
                        putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                        putExtra(android.provider.MediaStore.EXTRA_DURATION_LIMIT, 30)
                    }
                    videoLauncher.launch(intent)
                }
            }) { Text("Video") }
            OutlinedButton(onClick = {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "Join my Mitrava space '${space.name}' with code ${space.inviteCode}")
                }
                context.startActivity(Intent.createChooser(shareIntent, "Share Canvas"))
            }) { Text("Share") }
                OutlinedButton(onClick = { backupPreview = store.exportEncryptedBackup() }) { Text("Backup") }
            }
            if (space.members.size > 1) {
                OutlinedButton(onClick = { showMembersDialog = true }) {
                    Text("\u25CF Members (${space.members.size})")
                }
            }
            OutlinedButton(onClick = {
                zoom = 1f
                if (visibleItems.isNotEmpty() && canvasWidth > 0f && canvasHeight > 0f) {
                    val avgX = visibleItems.map { it.x }.average().toFloat()
                    val avgY = visibleItems.map { it.y }.average().toFloat()
                    panX = (canvasWidth / 2f) - avgX
                    panY = (canvasHeight / 2f) - avgY
                } else {
                    panX = 0f
                    panY = 0f
                }
            }) { Text("Reset View") }
        }

    }

    if (showMembersDialog) {
        val meKey = store.userId.ifBlank { store.userName.ifBlank { "You" } }
        AlertDialog(
            onDismissRequest = { showMembersDialog = false },
            title = { Text("\u25CF Members (${space.members.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    space.members.forEach { member ->
                        val isMe = member.name.equals(meKey, ignoreCase = true)
                        val displayName = store.displayNameForMember(member.name)
                        val isBlocked = store.blocklist.any {
                            it.equals(member.name, ignoreCase = true) || it.equals(displayName, ignoreCase = true)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val avatarUri = store.avatarUriForMember(member.name)
                                val memberBitmap = remember(avatarUri) {
                                    avatarUri?.let {
                                        runCatching {
                                            context.contentResolver.openInputStream(it)?.use { stream ->
                                                android.graphics.BitmapFactory.decodeStream(stream)?.asImageBitmap()
                                            }
                                        }.getOrNull()
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                        .background(member.avatarColor, androidx.compose.foundation.shape.CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (memberBitmap != null) {
                                        Image(
                                            bitmap = memberBitmap,
                                            contentDescription = displayName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Text(
                                            displayName.take(1).uppercase(),
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }
                                Column {
                                    Text(
                                        if (isMe) "$displayName (You)" else displayName,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        if (member.online) "\u25CF Active" else "Offline",
                                        color = if (member.online) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                            val isOwner = space.ownerId.isBlank() || space.ownerId == store.userId
                            val isMemberOwner = space.ownerId.isNotBlank() && member.name == space.ownerId
                            if (isOwner && !isMe && !isMemberOwner) {
                                TextButton(onClick = {
                                    if (isBlocked) {
                                        store.unblockUser(member.name)
                                        store.unblockUser(displayName)
                                    } else {
                                        store.blockUser(member.name)
                                    }
                                }) {
                                    Text(
                                        if (isBlocked) "Unblock" else "Block",
                                        color = if (isBlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMembersDialog = false }) { Text("Close") }
            }
        )
    }

    if (showAudioDialog) {
        AlertDialog(
            onDismissRequest = {
                if (isRecordingAudio) {
                    runCatching { audioRecorder?.stop(); audioRecorder?.release() }
                    audioRecorder = null
                    isRecordingAudio = false
                }
                showAudioDialog = false
            },
            title = { Text("Voice Note Recorder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (isRecordingAudio) {
                            val mins = recordingSeconds / 60
                            val secs = recordingSeconds % 60
                            "\u25CF Recording... %02d:%02d / 00:15".format(mins, secs)
                        } else {
                            "Max 15 seconds"
                        },
                        color = if (isRecordingAudio) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (isRecordingAudio) {
                        runCatching { audioRecorder?.stop(); audioRecorder?.release() }
                        audioRecorder = null
                        isRecordingAudio = false
                        val file = audioFile
                        if (file != null && file.exists()) {
                            store.addCanvasItem(
                                CanvasItem(0, CanvasItemType.AUDIO_NOTE, "Voice Note", "Tap to play", imageUri = android.net.Uri.fromFile(file))
                            )
                        }
                        showAudioDialog = false
                    } else {
                        val hasPerm = androidx.core.content.ContextCompat.checkSelfPermission(
                            context, android.Manifest.permission.RECORD_AUDIO
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (hasPerm) {
                            runCatching { startAudioRecording() }
                        } else {
                            audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                        }
                    }
                }) {
                    Text(if (isRecordingAudio) "Stop & Save" else "Start Record")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    if (isRecordingAudio) {
                        runCatching { audioRecorder?.stop(); audioRecorder?.release() }
                        audioRecorder = null
                        isRecordingAudio = false
                    }
                    showAudioDialog = false
                }) { Text("Cancel") }
            }
        )
    }

    pendingAttachPair?.let { (itemId, photoId) ->
        AlertDialog(
            onDismissRequest = { pendingAttachPair = null },
            title = { Text("Attach to Photo") },
            text = { Text("Attach and lock this element onto this photo?") },
            confirmButton = {
                Button(onClick = {
                    store.attachItemToPhoto(itemId, photoId)
                    pendingAttachPair = null
                }) { Text("Attach") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAttachPair = null }) { Text("Cancel") }
            }
        )
    }

    pendingDetachPair?.let { (photoId, stickerId) ->
        AlertDialog(
            onDismissRequest = { pendingDetachPair = null },
            title = { Text("Detach from Photo") },
            text = { Text("Unlock & detach this element from this photo?") },
            confirmButton = {
                Button(onClick = {
                    store.detachStickerFromPhoto(photoId, stickerId)
                    pendingDetachPair = null
                }) { Text("Detach") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDetachPair = null }) { Text("Cancel") }
            }
        )
    }

    backupPreview?.let { encrypted ->
        AlertDialog(
            onDismissRequest = { backupPreview = null },
            title = { Text("Encrypted Backup (AES-GCM)") },
            text = { Text(encrypted.take(140) + if (encrypted.length > 140) "..." else "") },
            confirmButton = { TextButton(onClick = { backupPreview = null }) { Text("Close") } }
        )
    }

    pendingAdjustUri?.let { uri ->
        PhotoAdjustDialog(
            uri = uri,
            onDismiss = {
                pendingAdjustUri = null
                pendingAdjustItemId = null
            },
            onConfirm = { caption, filter, border, zoomScale, rotationDeg, ox, oy ->
                val editId = pendingAdjustItemId
                if (editId != null) {
                    store.updateItemAdjustments(
                        itemId = editId,
                        caption = caption.trim(),
                        border = border,
                        filter = filter,
                        rotation = rotationDeg,
                        imageOffsetX = ox,
                        imageOffsetY = oy
                    )
                } else {
                    store.addCanvasItem(
                        CanvasItem(
                            id = 0,
                            type = CanvasItemType.POLAROID,
                            title = caption.trim(),
                            imageUri = uri,
                            border = border,
                            filter = filter,
                            scale = 1f,
                            rotation = rotationDeg,
                            imageOffsetX = ox,
                            imageOffsetY = oy
                        )
                    )
                }
                pendingAdjustUri = null
                pendingAdjustItemId = null
            }
        )
    }

    if (showTextDialog) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text("Add Text Sticker") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("\u25CF") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (text.isNotBlank()) {
                        store.addCanvasItem(CanvasItem(0, CanvasItemType.TEXT_STICKER, text.trim()))
                    }
                    showTextDialog = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showTextDialog = false }) { Text("Cancel") } }
        )
    }

    if (showStickerDialog) {
        val emojis = listOf(
            "\uD83D\uDE00", "\uD83D\uDE02", "\uD83E\uDD70", "\uD83D\uDE0D", "\uD83E\uDD29", "\uD83D\uDE0E", "\uD83E\uDD73", "\uD83D\uDE2D", "\uD83E\uDD2F", "\uD83E\uDD17",
            "\u2764\uFE0F", "\uD83D\uDC96", "\uD83E\uDDE1", "\uD83D\uDC9B", "\uD83D\uDC9A", "\uD83D\uDC99", "\uD83D\uDC9C", "\uD83E\uDD0D", "\uD83D\uDC94", "\u2763\uFE0F",
            "\u2728", "\uD83D\uDD25", "\uD83C\uDF89", "\uD83C\uDF8A", "\uD83C\uDF88", "\uD83C\uDF81", "\uD83C\uDFC6", "\u2B50", "\uD83C\uDF1F", "\uD83D\uDCAB",
            "\uD83D\uDCF8", "\uD83C\uDFA5", "\uD83C\uDFB5", "\uD83C\uDFB6", "\uD83C\uDFA8", "\u2708\uFE0F", "\uD83D\uDE97", "\uD83C\uDFD6\uFE0F", "\uD83C\uDFDC\uFE0F", "\uD83C\uDFD5\uFE0F",
            "\uD83C\uDF19", "\u2600\uFE0F", "\uD83C\uDF08", "\uD83C\uDF38", "\uD83C\uDF3B", "\uD83C\uDF39", "\uD83C\uDF40", "\uD83E\uDD8B", "\uD83D\uDC3E", "\uD83C\uDF0A",
            "\u2615", "\uD83C\uDF55", "\uD83C\uDF54", "\uD83C\uDF70", "\uD83C\uDF66", "\uD83C\uDF69", "\uD83C\uDF53", "\uD83E\uDD42", "\uD83C\uDF7F", "\uD83C\uDF6B",
            "\uD83D\uDC4D", "\uD83D\uDC4F", "\uD83D\uDE4C", "\uD83E\uDEF6", "\uD83E\uDD1D", "\u270C\uFE0F", "\uD83E\uDD1E", "\uD83D\uDE4F", "\uD83D\uDCAA", "\uD83D\uDC40"
        )
        AlertDialog(
            onDismissRequest = { showStickerDialog = false },
            title = { Text("Emoji Stickers") },
            text = {
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(5),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(emojis.size) { idx ->
                        val emoji = emojis[idx]
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                .clickable {
                                    store.addCanvasItem(CanvasItem(0, CanvasItemType.EMOJI_STICKER, emoji))
                                    showStickerDialog = false
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(emoji, style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showStickerDialog = false }) { Text("Close") } }
        )
    }

    if (showDoodleDialog) {
        DoodleDialog(
            onDismiss = { showDoodleDialog = false },
            onSave = { strokes ->
                store.addCanvasItem(
                    CanvasItem(0, CanvasItemType.DOODLE, "Doodle", doodleStrokes = strokes)
                )
                showDoodleDialog = false
            }
        )
    }

    if (showConnectionDialog && items.size >= 2) {
        ConnectionEditorDialog(
            items = items,
            onDismiss = { showConnectionDialog = false },
            onCreate = { fromId, toId, style, curve ->
                store.addConnection(fromId, toId, style, curve)
                showConnectionDialog = false
            }
        )
    }
}

@Composable
private fun CanvasItemView(
    item: CanvasItem,
    isUploading: Boolean = false,
    onTouchStart: () -> Unit,
    onTransform: (dx: Float, dy: Float, scale: Float, rotation: Float) -> Unit,
    onDetachSticker: (stickerId: Int) -> Unit = {},
    onUpdateBorder: (PolaroidBorder) -> Unit = {},
    onUpdateFilter: (PhotoFilter) -> Unit = {},
    onToggleReaction: (String) -> Unit = {},
    onReact: (String) -> Unit,
    onDelete: () -> Unit,
    onReport: () -> Unit,
    onBlockUser: () -> Unit = {},
    onEditCaption: (String) -> Unit = {},
    onAdjustPhoto: () -> Unit = {}
) {
    val context = LocalContext.current
    val bitmap: ImageBitmap? = remember(item.imageUri) {
        item.imageUri?.let { uri ->
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it)
                } ?: return@let null
                val orientation = context.contentResolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
                val matrix = Matrix()
                when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                    ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> {
                        matrix.postRotate(90f)
                        matrix.postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_TRANSVERSE -> {
                        matrix.postRotate(270f)
                        matrix.postScale(-1f, 1f)
                    }
                }
                val fixed = if (!matrix.isIdentity) {
                    Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                } else {
                    raw
                }
                fixed.asImageBitmap()
            }.getOrNull()
        }
    }

    var showLongPressMenu by remember { mutableStateOf(false) }
    var showCaptionDialog by remember { mutableStateOf(false) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val lpScope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .offset { IntOffset(item.x.roundToInt(), item.y.roundToInt()) }
            .graphicsLayer(scaleX = item.scale, scaleY = item.scale, rotationZ = item.rotation)
            .pointerInput(item.id) {
                awaitPointerEventScope {
                    var downPos = Offset.Zero
                    var lpJob: kotlinx.coroutines.Job? = null
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && !it.previousPressed }) {
                            onTouchStart()
                            lpJob?.cancel()
                            if (event.changes.size == 1) {
                                downPos = event.changes[0].position
                                lpJob = lpScope.launch {
                                    kotlinx.coroutines.delay(maxOf(viewConfiguration.longPressTimeoutMillis, 550L))
                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                    showLongPressMenu = true
                                }
                            }
                        } else if (event.changes.size != 1 || event.changes.none { it.pressed }) {
                            lpJob?.cancel()
                            lpJob = null
                        } else {
                            val moved = (event.changes[0].position - downPos).getDistance()
                            if (moved > viewConfiguration.touchSlop) {
                                lpJob?.cancel()
                                lpJob = null
                            }
                        }
                    }
                }
            }
            .width(210.dp)
    ) {
        var menuCategory by remember { mutableStateOf<String?>(null) }
        if (isUploading) {
            androidx.compose.material3.Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.65f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .zIndex(10f)
            ) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier
                        .padding(4.dp)
                        .size(16.dp),
                    strokeWidth = 2.dp,
                    color = Color.White
                )
            }
        }
        androidx.compose.material3.DropdownMenu(
            expanded = showLongPressMenu,
            onDismissRequest = {
                showLongPressMenu = false
                menuCategory = null
            }
        ) {
            when (menuCategory) {
                "border" -> {
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("\u2190 Back") },
                        onClick = { menuCategory = null }
                    )
                    PolaroidBorder.entries.forEach { border ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text((if (item.border == border) "\u2713 " else "") + border.label) },
                            onClick = {
                                showLongPressMenu = false
                                menuCategory = null
                                onUpdateBorder(border)
                            }
                        )
                    }
                }
                "filter" -> {
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("\u2190 Back") },
                        onClick = { menuCategory = null }
                    )
                    PhotoFilter.entries.forEach { filter ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text((if (item.filter == filter) "\u2713 " else "") + filter.label) },
                            onClick = {
                                showLongPressMenu = false
                                menuCategory = null
                                onUpdateFilter(filter)
                            }
                        )
                    }
                }
                else -> {
                    if (item.type == CanvasItemType.POLAROID && item.imageUri != null) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Adjust Photo") },
                            onClick = {
                                showLongPressMenu = false
                                menuCategory = null
                                onAdjustPhoto()
                            }
                        )
                        val saveCtx = androidx.compose.ui.platform.LocalContext.current
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Save to Gallery") },
                            onClick = {
                                showLongPressMenu = false
                                menuCategory = null
                                val uriToSave = item.imageUri
                                if (uriToSave != null) {
                                    kotlin.concurrent.thread {
                                        runCatching {
                                            val bytes = saveCtx.contentResolver.openInputStream(uriToSave)?.use { it.readBytes() } ?: return@runCatching
                                            val values = android.content.ContentValues().apply {
                                                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "mitrava_${item.id}_${System.currentTimeMillis()}.jpg")
                                                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                                                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_PICTURES}/Mitrava")
                                                }
                                            }
                                            val outUri = saveCtx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching
                                            saveCtx.contentResolver.openOutputStream(outUri)?.use { it.write(bytes) }
                                        }
                                    }
                                }
                            }
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("\u2764\uFE0F", "\uD83D\uDE02", "\uD83D\uDD25", "\uD83D\uDE0D", "\uD83D\uDC4D").forEach { emoji ->
                            Text(
                                text = emoji,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier
                                    .clickable {
                                        showLongPressMenu = false
                                        menuCategory = null
                                        onToggleReaction(emoji)
                                    }
                                    .padding(4.dp)
                            )
                        }
                    }
                    if (item.type == CanvasItemType.POLAROID) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Border (${item.border.label}) \u25B8") },
                            onClick = { menuCategory = "border" }
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Filter (${item.filter.label}) \u25B8") },
                            onClick = { menuCategory = "filter" }
                        )
                    }
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Rotate 90\u00B0") },
                        onClick = {
                            showLongPressMenu = false
                            menuCategory = null
                            onTransform(0f, 0f, 1f, 90f)
                        }
                    )
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Report") },
                        onClick = {
                            showLongPressMenu = false
                            menuCategory = null
                            onReport()
                        }
                    )
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            showLongPressMenu = false
                            menuCategory = null
                            onDelete()
                        }
                    )
                }
            }
        }
        if (item.type == CanvasItemType.EMOJI_STICKER) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = item.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(160.dp)
                )
            } else {
                Text(item.title, style = MaterialTheme.typography.displayLarge)
            }
            return@Box
        }
        if (item.type == CanvasItemType.DOODLE) {
            Canvas(modifier = Modifier.size(180.dp, 120.dp)) {
                item.doodleStrokes.forEach { stroke ->
                    if (stroke.points.size > 1) {
                        val path = Path().apply {
                            moveTo(stroke.points.first().x, stroke.points.first().y)
                            stroke.points.drop(1).forEach { lineTo(it.x, it.y) }
                        }
                        drawPath(path, stroke.color, style = Stroke(stroke.strokeWidth))
                    }
                }
            }
            return@Box
        }

        if (item.type == CanvasItemType.TEXT_STICKER) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (item.title.isNotBlank()) {
                    Text(item.title, color = Color.White, style = MaterialTheme.typography.titleMedium)
                }
                if (item.body.isNotBlank()) {
                    Text(item.body, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
                }
            }
            return@Box
        }

        val bgColor = if (item.type == CanvasItemType.POLAROID) item.border.color else MaterialTheme.colorScheme.surface
        val fgColor = if (item.type == CanvasItemType.POLAROID) item.border.textColor else MaterialTheme.colorScheme.onSurface

        Card(
            colors = CardDefaults.cardColors(containerColor = bgColor),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
            shape = if (item.type == CanvasItemType.POLAROID) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(8.dp)
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (item.type) {
                    CanvasItemType.POLAROID -> {
                        if (bitmap != null) {
                            val displayBitmap = remember(bitmap, item.filter) {
                                if (item.filter == PhotoFilter.CARTOON || item.filter == PhotoFilter.SKETCH) {
                                    applyBitmapFilter(bitmap.asAndroidBitmap(), item.filter).asImageBitmap()
                                } else {
                                    bitmap
                                }
                            }
                            Image(
                                bitmap = displayBitmap,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                alignment = Alignment.TopCenter,
                                colorFilter = if (item.filter == PhotoFilter.CARTOON || item.filter == PhotoFilter.SKETCH) null else photoColorFilter(item.filter),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .background(Color(0xFFE5E7EB)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Polaroid (${item.filter.label})", color = Color(0xFF4B5563))
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable { showCaptionDialog = true }
                                .padding(top = 10.dp, bottom = 14.dp)
                        ) {
                            if (item.title.isNotBlank()) {
                                Text(
                                    item.title,
                                    color = fgColor,
                                    fontStyle = FontStyle.Italic,
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                        }
                        if (showCaptionDialog) {
                            var draft by remember(item.title) { mutableStateOf(item.title) }
                            AlertDialog(
                                onDismissRequest = { showCaptionDialog = false },
                                title = { Text("Edit Polaroid Caption") },
                                text = {
                                    OutlinedTextField(
                                        value = draft,
                                        onValueChange = { draft = it },
                                        label = { Text("\u25CF") },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                },
                                confirmButton = {
                                    Button(onClick = {
                                        onEditCaption(draft)
                                        showCaptionDialog = false
                                    }) { Text("Save") }
                                },
                                dismissButton = {
                                    TextButton(onClick = { showCaptionDialog = false }) { Text("Cancel") }
                                }
                            )
                        }
                    }
                    CanvasItemType.EMOJI_STICKER -> {
                        Text(item.title, style = MaterialTheme.typography.displayMedium)
                    }
                    CanvasItemType.DOODLE -> {
                        Canvas(modifier = Modifier.fillMaxWidth().height(90.dp)) {
                            item.doodleStrokes.forEach { stroke ->
                                if (stroke.points.size > 1) {
                                    val path = Path().apply {
                                        moveTo(stroke.points.first().x, stroke.points.first().y)
                                        stroke.points.drop(1).forEach { lineTo(it.x, it.y) }
                                    }
                                    drawPath(path, stroke.color, style = Stroke(stroke.strokeWidth))
                                }
                            }
                        }
                    }
                    CanvasItemType.AUDIO_NOTE -> {
                        var isPlaying by remember { mutableStateOf(false) }
                        val mediaPlayer = remember { android.media.MediaPlayer() }
                        val infiniteTransition = androidx.compose.animation.core.rememberInfiniteTransition(label = "tape")
                        val reelAngle by infiniteTransition.animateFloat(
                            initialValue = 0f,
                            targetValue = 360f,
                            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                                animation = androidx.compose.animation.core.tween(1800, easing = androidx.compose.animation.core.LinearEasing)
                            ),
                            label = "reel"
                        )
                        androidx.compose.runtime.DisposableEffect(Unit) {
                            onDispose {
                                runCatching { mediaPlayer.release() }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFFF5EFE6), RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                item.title,
                                color = Color(0xFF3E2723),
                                style = MaterialTheme.typography.labelLarge
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFFE2D5C3), RoundedCornerShape(6.dp))
                                    .padding(vertical = 8.dp, horizontal = 16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "\u25C9",
                                    color = Color(0xFF3E2723),
                                    style = MaterialTheme.typography.headlineSmall,
                                    modifier = Modifier.graphicsLayer(rotationZ = if (isPlaying) reelAngle else 0f)
                                )
                                Box(
                                    modifier = Modifier
                                        .width(56.dp)
                                        .height(14.dp)
                                        .background(Color(0xFF8D6E63), RoundedCornerShape(3.dp))
                                )
                                Text(
                                    "\u25C9",
                                    color = Color(0xFF3E2723),
                                    style = MaterialTheme.typography.headlineSmall,
                                    modifier = Modifier.graphicsLayer(rotationZ = if (isPlaying) reelAngle else 0f)
                                )
                            }
                            Button(
                                onClick = {
                                    val uri = item.imageUri ?: return@Button
                                    if (isPlaying) {
                                        runCatching { mediaPlayer.stop(); mediaPlayer.reset() }
                                        isPlaying = false
                                    } else {
                                        runCatching {
                                            mediaPlayer.reset()
                                            mediaPlayer.setDataSource(context, uri)
                                            mediaPlayer.setOnCompletionListener { isPlaying = false }
                                            mediaPlayer.prepare()
                                            mediaPlayer.start()
                                            isPlaying = true
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (isPlaying) "\u23F9 Stop Tape" else "\u25B6 Play Tape")
                            }
                        }
                    }
                    CanvasItemType.VIDEO_NOTE -> {
                        var isPlaying by remember { mutableStateOf(false) }
                        var isMinimized by remember { mutableStateOf(false) }
                        var isFullscreen by remember { mutableStateOf(false) }
                        val videoPlayer = remember { android.media.MediaPlayer() }
                        androidx.compose.runtime.DisposableEffect(Unit) {
                            onDispose {
                                runCatching { videoPlayer.release() }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(item.title, color = fgColor, style = MaterialTheme.typography.titleSmall)
                            Row {
                                TextButton(onClick = { isMinimized = !isMinimized }) {
                                    Text(if (isMinimized) "Expand" else "Min")
                                }
                                TextButton(onClick = { isFullscreen = true }) {
                                    Text("\u26F6")
                                }
                            }
                        }
                        if (!isMinimized && item.imageUri != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .background(Color.Black)
                                    .clip(androidx.compose.ui.graphics.RectangleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                androidx.compose.ui.viewinterop.AndroidView(
                                    factory = { ctx ->
                                        android.view.TextureView(ctx).apply {
                                            surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                                                override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                                                    runCatching {
                                                        videoPlayer.reset()
                                                        videoPlayer.setDataSource(ctx, item.imageUri)
                                                        videoPlayer.setSurface(android.view.Surface(st))
                                                        videoPlayer.setOnVideoSizeChangedListener { _, vw, vh ->
                                                            if (vw > 0 && vh > 0 && w > 0 && h > 0) {
                                                                val scaleX = w.toFloat() / vw.toFloat()
                                                                val scaleY = h.toFloat() / vh.toFloat()
                                                                val maxScale = maxOf(scaleX, scaleY)
                                                                val sx = (maxScale * vw) / w
                                                                val sy = (maxScale * vh) / h
                                                                val m = android.graphics.Matrix()
                                                                m.setScale(sx, sy, w / 2f, h / 2f)
                                                                setTransform(m)
                                                            }
                                                        }
                                                        videoPlayer.setOnCompletionListener { isPlaying = false }
                                                        videoPlayer.prepareAsync()
                                                    }
                                                }
                                                override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {}
                                                override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean = true
                                                override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Button(
                                onClick = {
                                    if (isPlaying) {
                                        runCatching { videoPlayer.pause() }
                                        isPlaying = false
                                    } else {
                                        runCatching { videoPlayer.start() }
                                        isPlaying = true
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (isPlaying) "\u23F8 Pause" else "\u25B6 Play Video")
                            }
                        }
                        if (isFullscreen && item.imageUri != null) {
                            androidx.compose.ui.window.Dialog(
                                onDismissRequest = { isFullscreen = false }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.ui.viewinterop.AndroidView(
                                        factory = { ctx ->
                                            android.widget.VideoView(ctx).apply {
                                                setVideoURI(item.imageUri)
                                                start()
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Button(
                                        onClick = { isFullscreen = false },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(16.dp)
                                    ) { Text("Close") }
                                }
                            }
                        }
                    }
                    else -> {
                    if (item.type == CanvasItemType.POLAROID && item.imageUri != null) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Adjust Photo") },
                            onClick = {
                                showLongPressMenu = false
                                menuCategory = null
                                onAdjustPhoto()
                            }
                        )
                        val saveCtx = androidx.compose.ui.platform.LocalContext.current
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Save to Gallery") },
                            onClick = {
                                showLongPressMenu = false
                                menuCategory = null
                                val uriToSave = item.imageUri
                                if (uriToSave != null) {
                                    kotlin.concurrent.thread {
                                        runCatching {
                                            val bytes = saveCtx.contentResolver.openInputStream(uriToSave)?.use { it.readBytes() } ?: return@runCatching
                                            val values = android.content.ContentValues().apply {
                                                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "mitrava_${item.id}_${System.currentTimeMillis()}.jpg")
                                                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                                                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_PICTURES}/Mitrava")
                                                }
                                            }
                                            val outUri = saveCtx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching
                                            saveCtx.contentResolver.openOutputStream(outUri)?.use { it.write(bytes) }
                                        }
                                    }
                                }
                            }
                        )
                    }
                        if (item.title.isNotBlank()) {
                            Text(item.title, color = fgColor, style = MaterialTheme.typography.titleSmall)
                        }
                        if (item.body.isNotBlank()) {
                            Text(item.body, color = fgColor.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (item.reactions.isNotEmpty()) {
                    var reactionDetailEmoji by remember { mutableStateOf<String?>(null) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        item.reactions.entries.filter { it.value > 0 }.forEach { (emoji, count) ->
                            androidx.compose.material3.Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                                modifier = Modifier.clickable { reactionDetailEmoji = emoji }
                            ) {
                                Text(
                                    text = "$emoji $count",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    reactionDetailEmoji?.let { emoji ->
                        val who = item.reactionUsers[emoji].orEmpty()
                        AlertDialog(
                            onDismissRequest = { reactionDetailEmoji = null },
                            title = { Text("$emoji Reactions") },
                            text = {
                                Text(
                                    if (who.isEmpty()) "No details available."
                                    else who.joinToString("\n") { "\u2022 $it" }
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    onToggleReaction(emoji)
                                    reactionDetailEmoji = null
                                }) { Text("Toggle Mine") }
                            },
                            dismissButton = {
                                TextButton(onClick = { reactionDetailEmoji = null }) { Text("Close") }
                            }
                        )
                    }
                }
            }
        }
        item.attachedStickers.forEach { sticker ->
            Box(
                modifier = Modifier
                    .offset { IntOffset(sticker.x.roundToInt(), sticker.y.roundToInt()) }
                    .graphicsLayer(
                        scaleX = sticker.scale,
                        scaleY = sticker.scale,
                        rotationZ = sticker.rotation
                    )
                    .clickable { onDetachSticker(sticker.id) }
            ) {
                when (sticker.type) {
                    CanvasItemType.EMOJI_STICKER -> {
                        Text(sticker.title, style = MaterialTheme.typography.displayLarge)
                    }
                    CanvasItemType.DOODLE -> {
                        Canvas(modifier = Modifier.size(180.dp, 120.dp)) {
                            sticker.doodleStrokes.forEach { stroke ->
                                if (stroke.points.size > 1) {
                                    val path = Path().apply {
                                        moveTo(stroke.points.first().x, stroke.points.first().y)
                                        stroke.points.drop(1).forEach { lineTo(it.x, it.y) }
                                    }
                                    drawPath(path, stroke.color, style = Stroke(stroke.strokeWidth))
                                }
                            }
                        }
                    }
                    CanvasItemType.TEXT_STICKER -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (sticker.title.isNotBlank()) {
                                Text(sticker.title, color = Color.White, style = MaterialTheme.typography.titleMedium)
                            }
                            if (sticker.body.isNotBlank()) {
                                Text(sticker.body, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    CanvasItemType.AUDIO_NOTE -> {
                        var isPlaying by remember { mutableStateOf(false) }
                        val mediaPlayer = remember { android.media.MediaPlayer() }
                        val infiniteTransition = androidx.compose.animation.core.rememberInfiniteTransition(label = "tape")
                        val reelAngle by infiniteTransition.animateFloat(
                            initialValue = 0f,
                            targetValue = 360f,
                            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                                animation = androidx.compose.animation.core.tween(1800, easing = androidx.compose.animation.core.LinearEasing)
                            ),
                            label = "reel"
                        )
                        androidx.compose.runtime.DisposableEffect(Unit) {
                            onDispose {
                                runCatching { mediaPlayer.release() }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFFF5EFE6), RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                item.title,
                                color = Color(0xFF3E2723),
                                style = MaterialTheme.typography.labelLarge
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFFE2D5C3), RoundedCornerShape(6.dp))
                                    .padding(vertical = 8.dp, horizontal = 16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "\u25C9",
                                    color = Color(0xFF3E2723),
                                    style = MaterialTheme.typography.headlineSmall,
                                    modifier = Modifier.graphicsLayer(rotationZ = if (isPlaying) reelAngle else 0f)
                                )
                                Box(
                                    modifier = Modifier
                                        .width(56.dp)
                                        .height(14.dp)
                                        .background(Color(0xFF8D6E63), RoundedCornerShape(3.dp))
                                )
                                Text(
                                    "\u25C9",
                                    color = Color(0xFF3E2723),
                                    style = MaterialTheme.typography.headlineSmall,
                                    modifier = Modifier.graphicsLayer(rotationZ = if (isPlaying) reelAngle else 0f)
                                )
                            }
                            Button(
                                onClick = {
                                    val uri = item.imageUri ?: return@Button
                                    if (isPlaying) {
                                        runCatching { mediaPlayer.stop(); mediaPlayer.reset() }
                                        isPlaying = false
                                    } else {
                                        runCatching {
                                            mediaPlayer.reset()
                                            mediaPlayer.setDataSource(context, uri)
                                            mediaPlayer.setOnCompletionListener { isPlaying = false }
                                            mediaPlayer.prepare()
                                            mediaPlayer.start()
                                            isPlaying = true
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (isPlaying) "\u23F9 Stop Tape" else "\u25B6 Play Tape")
                            }
                        }
                    }
                    CanvasItemType.VIDEO_NOTE -> {
                        var isPlaying by remember { mutableStateOf(false) }
                        var isMinimized by remember { mutableStateOf(false) }
                        var isFullscreen by remember { mutableStateOf(false) }
                        val videoPlayer = remember { android.media.MediaPlayer() }
                        androidx.compose.runtime.DisposableEffect(Unit) {
                            onDispose {
                                runCatching { videoPlayer.release() }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(item.title, color = fgColor, style = MaterialTheme.typography.titleSmall)
                            Row {
                                TextButton(onClick = { isMinimized = !isMinimized }) {
                                    Text(if (isMinimized) "Expand" else "Min")
                                }
                                TextButton(onClick = { isFullscreen = true }) {
                                    Text("\u26F6")
                                }
                            }
                        }
                        if (!isMinimized && item.imageUri != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .background(Color.Black)
                                    .clip(androidx.compose.ui.graphics.RectangleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                androidx.compose.ui.viewinterop.AndroidView(
                                    factory = { ctx ->
                                        android.view.TextureView(ctx).apply {
                                            surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                                                override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                                                    runCatching {
                                                        videoPlayer.reset()
                                                        videoPlayer.setDataSource(ctx, item.imageUri)
                                                        videoPlayer.setSurface(android.view.Surface(st))
                                                        videoPlayer.setOnVideoSizeChangedListener { _, vw, vh ->
                                                            if (vw > 0 && vh > 0 && w > 0 && h > 0) {
                                                                val scaleX = w.toFloat() / vw.toFloat()
                                                                val scaleY = h.toFloat() / vh.toFloat()
                                                                val maxScale = maxOf(scaleX, scaleY)
                                                                val sx = (maxScale * vw) / w
                                                                val sy = (maxScale * vh) / h
                                                                val m = android.graphics.Matrix()
                                                                m.setScale(sx, sy, w / 2f, h / 2f)
                                                                setTransform(m)
                                                            }
                                                        }
                                                        videoPlayer.setOnCompletionListener { isPlaying = false }
                                                        videoPlayer.prepareAsync()
                                                    }
                                                }
                                                override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {}
                                                override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean = true
                                                override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Button(
                                onClick = {
                                    if (isPlaying) {
                                        runCatching { videoPlayer.pause() }
                                        isPlaying = false
                                    } else {
                                        runCatching { videoPlayer.start() }
                                        isPlaying = true
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (isPlaying) "\u23F8 Pause" else "\u25B6 Play Video")
                            }
                        }
                        if (isFullscreen && item.imageUri != null) {
                            androidx.compose.ui.window.Dialog(
                                onDismissRequest = { isFullscreen = false }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.ui.viewinterop.AndroidView(
                                        factory = { ctx ->
                                            android.widget.VideoView(ctx).apply {
                                                setVideoURI(item.imageUri)
                                                start()
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Button(
                                        onClick = { isFullscreen = false },
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(16.dp)
                                    ) { Text("Close") }
                                }
                            }
                        }
                    }
                    else -> {
                    if (item.type == CanvasItemType.POLAROID && item.imageUri != null) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Adjust Photo") },
                            onClick = {
                                showLongPressMenu = false
                                menuCategory = null
                                onAdjustPhoto()
                            }
                        )
                        val saveCtx = androidx.compose.ui.platform.LocalContext.current
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Save to Gallery") },
                            onClick = {
                                showLongPressMenu = false
                                menuCategory = null
                                val uriToSave = item.imageUri
                                if (uriToSave != null) {
                                    kotlin.concurrent.thread {
                                        runCatching {
                                            val bytes = saveCtx.contentResolver.openInputStream(uriToSave)?.use { it.readBytes() } ?: return@runCatching
                                            val values = android.content.ContentValues().apply {
                                                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "mitrava_${item.id}_${System.currentTimeMillis()}.jpg")
                                                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                                                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_PICTURES}/Mitrava")
                                                }
                                            }
                                            val outUri = saveCtx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching
                                            saveCtx.contentResolver.openOutputStream(outUri)?.use { it.write(bytes) }
                                        }
                                    }
                                }
                            }
                        )
                    }}
                }
            }
        }
    }
}

private fun trimTransparentMargins(fg: Bitmap): Bitmap {
    var minX = fg.width
    var minY = fg.height
    var maxX = -1
    var maxY = -1
    val pixels = IntArray(fg.width * fg.height)
    fg.getPixels(pixels, 0, fg.width, 0, 0, fg.width, fg.height)
    for (y in 0 until fg.height) {
        val rowOffset = y * fg.width
        for (x in 0 until fg.width) {
            val alpha = (pixels[rowOffset + x] ushr 24) and 0xFF
            if (alpha > 20) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
    }
    return if (maxX >= minX && maxY >= minY) {
        Bitmap.createBitmap(fg, minX, minY, maxX - minX + 1, maxY - minY + 1)
    } else {
        fg
    }
}

private data class FlyingEmoji(
    val id: Long,
    val emoji: String,
    val xFraction: Float,
    val delayMs: Int,
    val driftX: Float
)

private fun photoColorFilter(filter: PhotoFilter): ColorFilter? = when (filter) {
    PhotoFilter.NORMAL -> null
    PhotoFilter.BW -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    PhotoFilter.WARM -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        1.25f, 0f, 0f, 0f, 25f,
        0f, 1.05f, 0f, 0f, 10f,
        0f, 0f, 0.70f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )))
    PhotoFilter.COOL -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        0.75f, 0f, 0f, 0f, 0f,
        0f, 1.0f, 0f, 0f, 10f,
        0f, 0f, 1.30f, 0f, 25f,
        0f, 0f, 0f, 1f, 0f
    )))
    PhotoFilter.SEPIA -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        0.393f, 0.769f, 0.189f, 0f, 15f,
        0.349f, 0.686f, 0.168f, 0f, 5f,
        0.272f, 0.534f, 0.131f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )))
    PhotoFilter.CARTOON -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        1.85f, -0.35f, -0.35f, 0f, -20f,
        -0.35f, 1.85f, -0.35f, 0f, -20f,
        -0.35f, -0.35f, 1.85f, 0f, -20f,
        0f, 0f, 0f, 1f, 0f
    )))
    PhotoFilter.SKETCH -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        0.9f, 1.77f, 0.33f, 0f, -180f,
        0.9f, 1.77f, 0.33f, 0f, -180f,
        0.9f, 1.77f, 0.33f, 0f, -180f,
        0f, 0f, 0f, 1f, 0f
    )))
}

private fun applyBitmapFilter(src: android.graphics.Bitmap, filter: PhotoFilter): android.graphics.Bitmap {
    val maxDim = 480
    val scale = minOf(1f, maxDim.toFloat() / maxOf(src.width, src.height).coerceAtLeast(1))
    val w = (src.width * scale).toInt().coerceAtLeast(1)
    val h = (src.height * scale).toInt().coerceAtLeast(1)
    val scaled = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(src, w, h, true) else src
    val pixels = IntArray(w * h)
    scaled.getPixels(pixels, 0, w, 0, 0, w, h)
    val out = IntArray(w * h)

    if (filter == PhotoFilter.SKETCH) {
        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            gray[i] = (0.299f * r + 0.587f * g + 0.114f * b).toInt().coerceIn(0, 255)
        }
        // Horizontal + vertical separable box blur (radius 5) on inverted gray for smooth pencil sketch
        val radius = 5
        val inv = IntArray(w * h) { 255 - gray[it] }
        val tmp = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sum = 0
                var count = 0
                for (dx in -radius..radius) {
                    val nx = (x + dx).coerceIn(0, w - 1)
                    sum += inv[row + nx]
                    count++
                }
                tmp[row + x] = sum / count
            }
        }
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sum = 0
                var count = 0
                for (dy in -radius..radius) {
                    val ny = (y + dy).coerceIn(0, h - 1)
                    sum += tmp[ny * w + x]
                    count++
                }
                val invBlur = sum / count
                val base = gray[y * w + x]
                val dodge = if (invBlur >= 255) 255 else ((base * 255) / (255 - invBlur)).coerceIn(0, 255)
                // Blend with grayscale midtones so paper isn't blown out and pencil is soft graphite
                val blended = (0.72f * dodge + 0.28f * base).toInt().coerceIn(38, 248)
                out[y * w + x] = (0xFF shl 24) or (blended shl 16) or (blended shl 8) or blended
            }
        }
    } else if (filter == PhotoFilter.CARTOON) {
        // 1) Smooth colors (3x3) for flat cel-shaded regions
        val smoothR = IntArray(w * h)
        val smoothG = IntArray(w * h)
        val smoothB = IntArray(w * h)
        val gray = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                for (dy in -1..1) {
                    val ny = (y + dy).coerceIn(0, h - 1)
                    for (dx in -1..1) {
                        val nx = (x + dx).coerceIn(0, w - 1)
                        val p = pixels[ny * w + nx]
                        sr += (p shr 16) and 0xFF
                        sg += (p shr 8) and 0xFF
                        sb += p and 0xFF
                        cnt++
                    }
                }
                val idx = y * w + x
                val r = sr / cnt
                val g = sg / cnt
                val b = sb / cnt
                smoothR[idx] = r
                smoothG[idx] = g
                smoothB[idx] = b
                gray[idx] = (0.299f * r + 0.587f * g + 0.114f * b).toInt()
            }
        }
        // 2) Sobel edge detection on smoothed gray + quantized vibrant colors
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val xm = (x - 1).coerceAtLeast(0)
                val xp = (x + 1).coerceAtMost(w - 1)
                val ym = (y - 1).coerceAtLeast(0)
                val yp = (y + 1).coerceAtMost(h - 1)
                val gx = -gray[ym * w + xm] + gray[ym * w + xp] -
                    2 * gray[y * w + xm] + 2 * gray[y * w + xp] -
                    gray[yp * w + xm] + gray[yp * w + xp]
                val gy = -gray[ym * w + xm] - 2 * gray[ym * w + x] - gray[ym * w + xp] +
                    gray[yp * w + xm] + 2 * gray[yp * w + x] + gray[yp * w + xp]
                val edge = kotlin.math.abs(gx) + kotlin.math.abs(gy)
                if (edge > 140) {
                    out[idx] = 0xFF141414.toInt()
                } else {
                    val r = ((smoothR[idx] / 42) * 42 + 21).coerceIn(0, 255)
                    val g = ((smoothG[idx] / 42) * 42 + 21).coerceIn(0, 255)
                    val b = ((smoothB[idx] / 42) * 42 + 21).coerceIn(0, 255)
                    out[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
    } else {
        return scaled
    }

    return android.graphics.Bitmap.createBitmap(out, w, h, android.graphics.Bitmap.Config.ARGB_8888)
}

@Composable
private fun DoodleDialog(
    onDismiss: () -> Unit,
    onSave: (List<DoodleStroke>) -> Unit
) {
    val strokes = remember { mutableStateListOf<DoodleStroke>() }
    var currentPoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var brushColor by remember { mutableStateOf(Color(0xFF22D3EE)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Doodle Canvas") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(Color(0xFF22D3EE), Color(0xFFF43F5E), Color(0xFFFBBF24), Color.White).forEach { c ->
                        FilterChip(selected = brushColor == c, onClick = { brushColor = c }, label = { Text("â—", color = c) })
                    }
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .background(Color(0xFF111827), RoundedCornerShape(8.dp))
                        .pointerInput(brushColor) {
                            detectDragGestures(
                                onDragStart = { offset -> currentPoints = listOf(offset) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    currentPoints = currentPoints + change.position
                                },
                                onDragEnd = {
                                    if (currentPoints.size > 1) {
                                        strokes.add(DoodleStroke(currentPoints, brushColor, 6f))
                                    }
                                    currentPoints = emptyList()
                                }
                            )
                        }
                ) {
                    (strokes + listOf(DoodleStroke(currentPoints, brushColor, 6f))).forEach { stroke ->
                        if (stroke.points.size > 1) {
                            val path = Path().apply {
                                moveTo(stroke.points.first().x, stroke.points.first().y)
                                stroke.points.drop(1).forEach { lineTo(it.x, it.y) }
                            }
                            drawPath(path, stroke.color, style = Stroke(stroke.strokeWidth, cap = StrokeCap.Round))
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(strokes.toList()) }) { Text("Add Doodle") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ConnectionEditorDialog(
    items: List<CanvasItem>,
    onDismiss: () -> Unit,
    onCreate: (fromId: Int, toId: Int, style: ConnectionStyle, curve: Float) -> Unit
) {
    var selectedStyle by remember { mutableStateOf(ConnectionStyle.NEON) }
    var curveOffset by remember { mutableFloatStateOf(70f) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bezier Connection Editor") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Connect '${items[0].title}' \u2192 '${items[1].title}'")
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ConnectionStyle.entries.forEach { style ->
                        FilterChip(
                            selected = selectedStyle == style,
                            onClick = { selectedStyle = style },
                            label = { Text(style.label) }
                        )
                    }
                }
                Text("Bezier Curve: ${curveOffset.roundToInt()}px")
                Slider(value = curveOffset, onValueChange = { curveOffset = it }, valueRange = -150f..150f)
            }
        },
        confirmButton = {
            Button(onClick = { onCreate(items[0].id, items[1].id, selectedStyle, curveOffset) }) {
                Text("Connect")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun PhotoAdjustDialog(
    uri: android.net.Uri,
    onDismiss: () -> Unit,
    onConfirm: (caption: String, filter: PhotoFilter, border: PolaroidBorder, zoom: Float, rotation: Float, offsetX: Float, offsetY: Float) -> Unit
) {
    val context = LocalContext.current
    val bitmap = remember(uri) { loadOrientedBitmap(context, uri) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var rotation by remember { mutableFloatStateOf(0f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var filter by remember { mutableStateOf(PhotoFilter.NORMAL) }
    var border by remember { mutableStateOf(PolaroidBorder.CLASSIC) }
    var caption by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adjust & Crop Photo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 320.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black)
                        .pointerInput(Unit) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                offsetX += drag.x
                                offsetY += drag.y
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = "Preview",
                            contentScale = ContentScale.Fit,
                            colorFilter = photoColorFilter(filter),
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = zoom,
                                    scaleY = zoom,
                                    rotationZ = rotation,
                                    translationX = offsetX,
                                    translationY = offsetY
                                )
                        )
                    }
                }
                Text("Crop Zoom: ${"%.1f".format(zoom)}x", style = MaterialTheme.typography.labelSmall)
                Slider(value = zoom, onValueChange = { zoom = it }, valueRange = 1f..3f)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(onClick = { rotation = (rotation + 90f) % 360f }) {
                        Text("Rotate ${rotation.toInt()}\u00B0")
                    }
                    PhotoFilter.entries.forEach { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PolaroidBorder.entries.forEach { b ->
                        FilterChip(selected = border == b, onClick = { border = b }, label = { Text(b.label) })
                    }
                }
                OutlinedTextField(
                    value = caption,
                    onValueChange = { caption = it },
                    label = { Text("\u25CF") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(caption, filter, border, zoom, rotation, offsetX, offsetY) }) {
                Text("Apply")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
