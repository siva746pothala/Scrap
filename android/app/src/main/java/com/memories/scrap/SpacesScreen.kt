package com.memories.scrap

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ExperimentalGetImage
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpacesScreen(
    store: MitravaStore,
    onOpenSpace: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var showJoinDialog by remember { mutableStateOf(false) }
    var qrSpace by remember { mutableStateOf<SpaceRoom?>(null) }
    var showQrScanner by remember { mutableStateOf(false) }
    var joinErrorMsg by remember { mutableStateOf<String?>(null) }
    var blockedNoticeSpace by remember { mutableStateOf<SpaceRoom?>(null) }
    var editingSpace by remember { mutableStateOf<SpaceRoom?>(null) }
    var photoTargetSpaceId by remember { mutableStateOf<String?>(null) }
    var pendingUserPhotoUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingRoomPhotoUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val context = LocalContext.current

    val userPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pendingUserPhotoUri = uri
        }
    }

    val roomPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && photoTargetSpaceId != null) {
            pendingRoomPhotoUri = uri
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (store.spaces.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "No rooms yet. Create or join a space below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(store.spaces, key = { it.id }) { space ->
                    val isBlocked = store.isCurrentUserBlockedInSpace(space)
                    Card(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                        colors = androidx.compose.material3.CardDefaults.cardColors(
                            containerColor = Color(0xFF1E2634).copy(alpha = 0.88f)
                        ),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            androidx.compose.ui.graphics.Brush.linearGradient(
                                listOf(
                                    Color(0xFF38BDF8).copy(alpha = 0.55f),
                                    Color(0xFF818CF8).copy(alpha = 0.35f)
                                )
                            )
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                android.util.Log.d("MitravaBlock", "SpacesScreen click room=${space.id} (${space.name}) isBlocked=$isBlocked blockedMembers=${space.blockedMembers}")
                                if (isBlocked) blockedNoticeSpace = space
                                else onOpenSpace(space.id)
                            }
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val roomBitmap = remember(space.photoUri) {
                                    space.photoUri?.let { uri ->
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
                                            }
                                            val fixed = if (!matrix.isIdentity) {
                                                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                                            } else raw
                                            fixed.asImageBitmap()
                                        }.getOrNull()
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer)
                                        .clickable(enabled = !isBlocked) {
                                            photoTargetSpaceId = space.id
                                            roomPhotoPicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (roomBitmap != null) {
                                        Image(
                                            bitmap = roomBitmap,
                                            contentDescription = space.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Text(
                                            space.name.take(1).uppercase(),
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 10.dp)
                                ) {
                                    Text(
                                        space.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.clickable(enabled = !isBlocked) { editingSpace = space }
                                    )
                                    Text(
                                        if (space.members.size > 1) "Group Vault" else "Solo Vault",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (isBlocked) {
                                        Text(
                                            "You are blocked from this room",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    if (space.createdDate.isNotBlank()) {
                                        Text(
                                            "Created ${space.createdDate}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                val isCreator = (space.ownerId.isBlank() && space.members.size <= 1 && store.userId.isBlank()) ||
                                    (space.ownerId.isNotBlank() && space.ownerId == store.userId)
                                if (isCreator) {
                                    TextButton(onClick = { qrSpace = space }) {
                                        Text("QR")
                                    }
                                }
                                TextButton(onClick = { store.leaveOrDeleteSpace(space.id) }) {
                                    Text("Leave")
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { showCreateDialog = true },
                modifier = Modifier.weight(1f)
            ) {
                Text("Create Space")
            }
            OutlinedButton(
                onClick = { showJoinDialog = true },
                modifier = Modifier.weight(1f)
            ) {
                Text("Join Space")
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create Space") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Space name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        val room = store.createSpace(name)
                        showCreateDialog = false
                        onOpenSpace(room.id)
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showJoinDialog) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            title = { Text("Join Space") },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("Invite code") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (code.isNotBlank()) {
                        showJoinDialog = false
                        store.joinSpaceByCode(code) { room, err ->
                            if (room != null) onOpenSpace(room.id)
                            else joinErrorMsg = err ?: "Could not join room"
                        }
                    }
                }) { Text("Join") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        showJoinDialog = false
                        showQrScanner = true
                    }) { Text("Scan QR") }
                    TextButton(onClick = { showJoinDialog = false }) { Text("Cancel") }
                }
            }
        )
    }

    editingSpace?.let { space ->
        var newName by remember(space.id) { mutableStateOf(space.name) }
        AlertDialog(
            onDismissRequest = { editingSpace = null },
            title = { Text("Rename Space") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Space name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    store.renameSpace(space.id, newName)
                    editingSpace = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingSpace = null }) { Text("Cancel") }
            }
        )
    }

    if (showQrScanner) {
        InlineQrScannerDialog(
            onDismiss = { showQrScanner = false },
            onScanned = { scanned ->
                showQrScanner = false
                store.joinSpaceByCode(scanned) { room, err ->
                    if (room != null) onOpenSpace(room.id)
                    else joinErrorMsg = err ?: "Could not join room"
                }
            }
        )
    }

    joinErrorMsg?.let { msg ->
        AlertDialog(
            onDismissRequest = { joinErrorMsg = null },
            title = { Text("Join Failed") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = { joinErrorMsg = null }) { Text("OK") }
            }
        )
    }

    blockedNoticeSpace?.let { space ->
        AlertDialog(
            onDismissRequest = { blockedNoticeSpace = null },
            title = { Text("Access Restricted") },
            text = { Text("You are blocked in '${space.name}'. This room cannot be opened until you are unblocked.") },
            confirmButton = {
                TextButton(onClick = { blockedNoticeSpace = null }) { Text("OK") }
            }
        )
    }

    qrSpace?.let { space ->
        AlertDialog(
            onDismissRequest = { qrSpace = null },
            title = { Text("Invite to ${space.name}") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    QrMatrixPreview(seed = space.id)
                    Text("Scan QR to join", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { qrSpace = null }) { Text("Close") }
            }
        )
    }

    val userUri = pendingUserPhotoUri
    if (userUri != null) {
        AvatarAdjustDialog(
            uri = userUri,
            title = "Adjust Profile Photo",
            onDismiss = { pendingUserPhotoUri = null },
            onConfirm = {
                store.updateUserPhoto(userUri)
                pendingUserPhotoUri = null
            }
        )
    }

    val roomUri = pendingRoomPhotoUri
    if (roomUri != null) {
        val targetId = photoTargetSpaceId
        AvatarAdjustDialog(
            uri = roomUri,
            title = "Adjust Room Photo",
            onDismiss = { pendingRoomPhotoUri = null },
            onConfirm = {
                if (targetId != null) store.updateSpacePhoto(targetId, roomUri)
                pendingRoomPhotoUri = null
            }
        )
    }
}

@Composable
private fun AvatarAdjustDialog(
    uri: android.net.Uri,
    title: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val context = LocalContext.current
    val bitmap = remember(uri) { loadOrientedBitmap(context, uri) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var rotation by remember { mutableFloatStateOf(0f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(160.dp)
                        .clip(CircleShape)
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
                            contentDescription = title,
                            contentScale = ContentScale.Crop,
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
                OutlinedButton(onClick = { rotation = (rotation + 90f) % 360f }) {
                    Text("Rotate ${rotation.toInt()}°")
                }
            }
        },
        confirmButton = { Button(onClick = onConfirm) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@androidx.annotation.OptIn(ExperimentalGetImage::class)
@Composable
private fun InlineQrScannerDialog(
    onDismiss: () -> Unit,
    onScanned: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var handled by remember { mutableStateOf(false) }
    var hasCameraPermission by remember {
        mutableStateOf(
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.CAMERA
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(android.Manifest.permission.CAMERA)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scan Space QR") },
        text = {
            if (!hasCameraPermission) {
                Text("Camera permission is required to scan QR codes.")
            } else {
                val previewView = remember { androidx.camera.view.PreviewView(context) }
                androidx.compose.runtime.DisposableEffect(Unit) {
                    val cameraProviderFuture = androidx.camera.lifecycle.ProcessCameraProvider.getInstance(context)
                    val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
                    val options = com.google.mlkit.vision.barcode.BarcodeScannerOptions.Builder()
                        .setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE)
                        .build()
                    val scanner = com.google.mlkit.vision.barcode.BarcodeScanning.getClient(options)
                    var boundProvider: androidx.camera.lifecycle.ProcessCameraProvider? = null
                    cameraProviderFuture.addListener({
                        val provider = cameraProviderFuture.get()
                        boundProvider = provider
                        val preview = androidx.camera.core.Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val analysis = androidx.camera.core.ImageAnalysis.Builder()
                            .setBackpressureStrategy(androidx.camera.core.ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also { ia ->
                                ia.setAnalyzer(executor) { imageProxy ->
                                    val mediaImage = imageProxy.image
                                    if (mediaImage != null && !handled) {
                                        val image = com.google.mlkit.vision.common.InputImage.fromMediaImage(
                                            mediaImage,
                                            imageProxy.imageInfo.rotationDegrees
                                        )
                                        scanner.process(image)
                                            .addOnSuccessListener { barcodes ->
                                                val code = barcodes.firstOrNull()?.rawValue?.trim()
                                                if (!code.isNullOrBlank() && !handled) {
                                                    handled = true
                                                    onScanned(code)
                                                }
                                            }
                                            .addOnCompleteListener { imageProxy.close() }
                                    } else {
                                        imageProxy.close()
                                    }
                                }
                            }
                        runCatching {
                            provider.unbindAll()
                            provider.bindToLifecycle(
                                lifecycleOwner,
                                androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                analysis
                            )
                        }
                    }, androidx.core.content.ContextCompat.getMainExecutor(context))
                    onDispose {
                        runCatching { boundProvider?.unbindAll() }
                        runCatching { executor.shutdown() }
                        runCatching { scanner.close() }
                    }
                }
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { previewView },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
