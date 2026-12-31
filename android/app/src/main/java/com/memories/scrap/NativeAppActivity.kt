package com.memories.scrap

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Pure native Jetpack Compose (Material 3) entry point — zero Capacitor/Cordova/WebView.
 */
class NativeAppActivity : ComponentActivity() {
    private var pendingDeepLinkCode by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(android.graphics.Color.parseColor("#0B3D3A"))
        createNotificationChannel()
        extractDeepLink(intent)
        setContent {
            MitravaNativeRoot(
                deepLinkCode = pendingDeepLinkCode,
                onDeepLinkHandled = { pendingDeepLinkCode = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        extractDeepLink(intent)
    }

    private fun extractDeepLink(intent: Intent?) {
        val data = intent?.data ?: return
        val code = data.getQueryParameter("code") ?: data.lastPathSegment
        if (!code.isNullOrBlank()) {
            pendingDeepLinkCode = code
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "mitrava_push",
                "Mitrava Notifications",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MitravaNativeRoot(
    deepLinkCode: String? = null,
    onDeepLinkHandled: () -> Unit = {}
) {
    val context = LocalContext.current
    val store = remember { MitravaStore(context) }
    var route by remember {
        mutableStateOf(if (store.hasValidSession) NativeRoute.SPACES else NativeRoute.GATEWAY)
    }

    LaunchedEffect(Unit) {
        store.refreshRemoteConfig()
        if (store.hasValidSession) {
            MitravaBackend.refreshAuth(store.pbAuthToken) { valid ->
                if (valid) {
                    store.loadRoomsFromPocketBase()
                } else {
                    store.clearAllAuthCache()
                    route = NativeRoute.GATEWAY
                }
            }
        }
    }

    LaunchedEffect(deepLinkCode) {
        if (!deepLinkCode.isNullOrBlank()) {
            store.lastDeepLinkCode = deepLinkCode
            store.joinSpaceByCode(deepLinkCode)
            route = NativeRoute.CANVAS
            onDeepLinkHandled()
        }
    }

    var showTourDialog by remember { mutableStateOf(false) }

    BackHandler(enabled = route != NativeRoute.GATEWAY && route != NativeRoute.SPACES) {
        route = when (route) {
            NativeRoute.CAMERA, NativeRoute.ARCHIVE -> NativeRoute.CANVAS
            NativeRoute.CANVAS, NativeRoute.SETTINGS -> NativeRoute.SPACES
            else -> NativeRoute.SPACES
        }
    }

    val colorScheme = darkColorScheme(
        primary = Color(0xFF38BDF8),
        onPrimary = Color(0xFF001E2B),
        primaryContainer = Color(0xFF0C4A6E),
        onPrimaryContainer = Color(0xFFE0F2FE),
        secondary = Color(0xFFA78BFA),
        onSecondary = Color(0xFF1E1038),
        background = Color(0xFF0B0E14),
        onBackground = Color(0xFFF1F5F9),
        surface = Color(0xFF131822),
        onSurface = Color(0xFFF1F5F9),
        surfaceVariant = Color(0xFF1E2634),
        onSurfaceVariant = Color(0xFF94A3B8),
        outline = Color(0xFF334155)
    )

    MaterialTheme(colorScheme = colorScheme) {
        Scaffold(
            topBar = {
                if (route != NativeRoute.GATEWAY) {
                    TopAppBar(
                        title = {
                            if (route == NativeRoute.SPACES) {
                                val context = androidx.compose.ui.platform.LocalContext.current
                                val userBitmap = androidx.compose.runtime.remember<androidx.compose.ui.graphics.ImageBitmap?>(store.userPhotoUri) {
                                    store.userPhotoUri?.let { loadOrientedBitmap(context, it) }
                                }
                                val displayName = store.userName.ifBlank { "Guest" }
                                androidx.compose.foundation.layout.Row(
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)
                                ) {
                                    androidx.compose.foundation.layout.Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(androidx.compose.foundation.shape.CircleShape)
                                            .background(androidx.compose.material3.MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = androidx.compose.ui.Alignment.Center
                                    ) {
                                        if (userBitmap != null) {
                                            androidx.compose.foundation.Image(
                                                bitmap = userBitmap,
                                                contentDescription = "Profile",
                                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Text(
                                                displayName.take(1).uppercase(),
                                                style = androidx.compose.material3.MaterialTheme.typography.titleSmall
                                            )
                                        }
                                    }
                                    Text(
                                        "Welcome, $displayName",
                                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium
                                    )
                                }
                            } else {
                                Text(
                                    when (route) {
                                        NativeRoute.GATEWAY -> ""
                                        NativeRoute.SPACES -> ""
                                        NativeRoute.CANVAS -> store.activeSpace().name
                                        NativeRoute.CAMERA -> "CameraX"
                                        NativeRoute.ARCHIVE -> "Archive"
                                        NativeRoute.SETTINGS -> "Settings"
                                    }
                                )
                            }
                        },
                        actions = {
                            var showMenu by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                            androidx.compose.foundation.layout.Box {
                                androidx.compose.material3.IconButton(onClick = { showMenu = true }) {
                                    androidx.compose.material3.Icon(
                                        imageVector = androidx.compose.material.icons.Icons.Default.Settings,
                                        contentDescription = "Menu"
                                    )
                                }
                                androidx.compose.material3.DropdownMenu(
                                    expanded = showMenu,
                                    onDismissRequest = { showMenu = false },
                                    containerColor = Color(0xFF1E2634),
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF334155))
                                ) {
                                    if (route != NativeRoute.SETTINGS) {
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Settings") },
                                            onClick = {
                                                showMenu = false
                                                route = NativeRoute.SETTINGS
                                            }
                                        )
                                    }
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text("Tour") },
                                        onClick = {
                                            showMenu = false
                                            showTourDialog = true
                                        }
                                    )
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text("Logout") },
                                        onClick = {
                                            showMenu = false
                                            store.signOut()
                                            route = NativeRoute.GATEWAY
                                        }
                                    )
                                }
                            }
                        }
                    )
                }
            },
            bottomBar = {
                if (route != NativeRoute.GATEWAY && route != NativeRoute.SPACES) {
                    NavigationBar {
                        listOf(
                            NativeRoute.SPACES to "Boards",
                            NativeRoute.CAMERA to "Camera",
                            NativeRoute.SETTINGS to "Settings"
                        ).forEach { (tabRoute, label) ->
                            NavigationBarItem(
                                selected = route == tabRoute,
                                onClick = { route = tabRoute },
                                icon = { Text(label.take(1)) },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }
        ) { padding ->
            when (route) {
                NativeRoute.GATEWAY -> GatewayScreen(
                    store = store,
                    onEnterSpaces = { route = NativeRoute.SPACES },
                    onOpenCameraScanner = { route = NativeRoute.CAMERA },
                    modifier = Modifier.padding(padding)
                )
                NativeRoute.SPACES -> SpacesScreen(
                    store = store,
                    onOpenSpace = { spaceId ->
                        val target = store.spaces.firstOrNull { it.id == spaceId }
                        val blocked = target != null && store.isCurrentUserBlockedInSpace(target)
                        android.util.Log.d("MitravaBlock", "NativeAppActivity onOpenSpace=$spaceId targetFound=${target != null} blocked=$blocked")
                        if (!blocked) {
                            store.activeSpaceId = spaceId
                            route = NativeRoute.CANVAS
                        }
                    },
                    modifier = Modifier.padding(padding)
                )
                NativeRoute.CANVAS -> {
                    val active = store.activeSpace()
                    if (store.isCurrentUserBlockedInSpace(active)) {
                        androidx.compose.runtime.LaunchedEffect(active.id, active.blockedMembers) {
                            route = NativeRoute.SPACES
                        }
                    } else {
                        CanvasScreen(
                            store = store,
                            onOpenCamera = { route = NativeRoute.CAMERA },
                            modifier = Modifier.padding(padding)
                        )
                    }
                }
                NativeRoute.CAMERA -> CameraScreen(
                    store = store,
                    onDone = { route = NativeRoute.CANVAS },
                    modifier = Modifier.padding(padding)
                )
                NativeRoute.ARCHIVE -> ArchiveScreen(
                    store = store,
                    modifier = Modifier.padding(padding)
                )
                NativeRoute.SETTINGS -> SettingsScreen(
                    store = store,
                    onAccountDeleted = { route = NativeRoute.GATEWAY },
                    modifier = Modifier.padding(padding)
                )
            }
        }
    }

    if (showTourDialog) {
        val steps = listOf(
            "1. Spaces: Create or join encrypted scrapbook rooms with your squad.",
            "2. Canvas: Pan, zoom, drag, scale, and rotate Polaroids, stickers, doodles, and audio/video notes.",
            "3. Connections: Link memories with Streetlight, Neon, Heartbeat, or Balloon Bezier curves.",
            "4. CameraX & Archive: Snap filtered Polaroids and browse your timeline anytime."
        )
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showTourDialog = false },
            title = { Text("Mitrava Quick Tour") },
            text = {
                androidx.compose.foundation.layout.Column(
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                ) {
                    steps.forEach { Text(it, style = androidx.compose.material3.MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTourDialog = false }) { Text("Got it") }
            }
        )
    }
}
