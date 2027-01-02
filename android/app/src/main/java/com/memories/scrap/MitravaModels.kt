package com.memories.scrap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

enum class NativeRoute {
    GATEWAY,
    SPACES,
    CANVAS,
    CAMERA,
    ARCHIVE,
    SETTINGS
}

enum class PolaroidBorder(val label: String, val color: Color, val textColor: Color) {
    CLASSIC("Classic White", Color.White, Color(0xFF1F2937)),
    VINTAGE("Vintage Cream", Color(0xFFFAF3E0), Color(0xFF3E2723)),
    MIDNIGHT("Midnight", Color(0xFF18181B), Color(0xFFF4F4F5)),
    BLUSH("Pastel Pink", Color(0xFFFCE7F3), Color(0xFF831843))
}

enum class PhotoFilter(val label: String) {
    NORMAL("Normal"),
    WARM("Warm"),
    COOL("Cool"),
    BW("B&W"),
    SEPIA("Sepia"),
    CARTOON("Cartoon"),
    SKETCH("Sketch")
}

enum class ConnectionStyle(val label: String, val color: Color) {
    STREETLIGHT("Streetlight", Color(0xFFFBBF24)),
    NEON("Neon", Color(0xFF22D3EE)),
    HEARTBEAT("Heartbeat", Color(0xFFF43F5E)),
    BALLOON("Balloon", Color(0xFFA78BFA))
}

enum class CanvasItemType {
    POLAROID,
    TEXT_STICKER,
    EMOJI_STICKER,
    DOODLE,
    AUDIO_NOTE,
    VIDEO_NOTE
}

data class DoodleStroke(
    val points: List<Offset>,
    val color: Color,
    val strokeWidth: Float
)

data class CanvasItem(
    val id: Int,
    val type: CanvasItemType,
    val title: String,
    val body: String = "",
    val x: Float = 80f,
    val y: Float = 80f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val innerRotation: Float = 0f,
    val imageUri: Uri? = null,
    val border: PolaroidBorder = PolaroidBorder.CLASSIC,
    val filter: PhotoFilter = PhotoFilter.NORMAL,
    val imageOffsetX: Float = 0f,
    val imageOffsetY: Float = 0f,
    val doodleStrokes: List<DoodleStroke> = emptyList(),
    val attachedStickers: List<CanvasItem> = emptyList(),
    val reactions: Map<String, Int> = emptyMap(),
    val reactionUsers: Map<String, List<String>> = emptyMap(),
    val author: String = "You",
    val timestamp: String = "Just now",
    val dateKey: String = ""
)

/** True for stickers whose content is a picture, so the title is only a label and must not be drawn in its place. */
val CanvasItem.isImageSticker: Boolean
    get() = imageUri != null || type == CanvasItemType.POLAROID ||
        (type == CanvasItemType.EMOJI_STICKER && (title == "AI Cutout" || title == "Sticker"))

data class CanvasConnection(
    val id: Int,
    val fromItemId: Int,
    val toItemId: Int,
    val style: ConnectionStyle,
    val curveOffset: Float = 60f
)

data class SpaceMember(
    val name: String,
    val mood: String,
    val online: Boolean,
    val avatarColor: Color = Color(0xFF0D9488)
)

data class SpaceRoom(
    val id: String,
    val name: String,
    val inviteCode: String,
    val members: List<SpaceMember>,
    val createdDate: String = "",
    val photoUri: Uri? = null,
    val ownerId: String = "",
    val blockedMembers: List<String> = emptyList()
)

data class SyncQueueEntry(
    val id: Int,
    val description: String,
    val status: String
)

private val displayBitmapCache = object : android.util.LruCache<String, ImageBitmap>(
    (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt()
) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4 / 1024
}

/** Decodes off the UI thread at screen-friendly size; returns null until the image is ready. */
@androidx.compose.runtime.Composable
fun rememberDisplayBitmap(context: Context, uri: Uri?): ImageBitmap? {
    val cacheKey = uri?.toString()
    val state = androidx.compose.runtime.remember(cacheKey) {
        androidx.compose.runtime.mutableStateOf(cacheKey?.let { displayBitmapCache.get(it) })
    }
    androidx.compose.runtime.LaunchedEffect(cacheKey) {
        if (uri != null && cacheKey != null && state.value == null) {
            state.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                loadOrientedBitmap(context, uri, maxSide = 1440)?.also { displayBitmapCache.put(cacheKey, it) }
            }
        }
    }
    return state.value
}

fun loadOrientedBitmap(context: Context, uri: Uri, maxSide: Int = Int.MAX_VALUE): ImageBitmap? = runCatching {
    val options = BitmapFactory.Options()
    if (maxSide != Int.MAX_VALUE) {
        options.inJustDecodeBounds = true
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / sample > maxSide) sample *= 2
        options.inSampleSize = sample
        options.inJustDecodeBounds = false
    }
    val raw = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, options)
    } ?: return@runCatching null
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
    } else raw
    fixed.asImageBitmap()
}.getOrNull()
