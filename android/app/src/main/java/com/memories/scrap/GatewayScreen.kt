package com.memories.scrap

import androidx.compose.ui.graphics.asImageBitmap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class AuthTab(val label: String) {
    REGISTER("Create Account"),
    SIGN_IN("Sign In")
}

private val NeonGreen = Color(0xFF39FF14)

@Composable
fun GatewayScreen(
    store: MitravaStore,
    onEnterSpaces: () -> Unit,
    onOpenCameraScanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    var authTab by remember { mutableStateOf(AuthTab.SIGN_IN) }
    var nameInput by remember { mutableStateOf(store.userName) }
    var usernameInput by remember { mutableStateOf("") }
    var emailInput by remember { mutableStateOf(store.userEmail) }
    var passwordInput by remember { mutableStateOf("") }
    var areaInput by remember { mutableStateOf("") }
    var areaSuggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var authStatus by remember { mutableStateOf("") }
    val focusManager = LocalFocusManager.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "MITRAVA",
            style = MaterialTheme.typography.displaySmall.copy(
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 4.sp
            )
        )
        Spacer(Modifier.height(16.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = authTab.label.uppercase(),
                    color = NeonGreen,
                    style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 2.sp),
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AuthTab.entries.forEach { tab ->
                        FilterChip(
                            selected = authTab == tab,
                            onClick = { authTab = tab; authStatus = "" },
                            label = { Text(tab.label) }
                        )
                    }
                }

                when (authTab) {
                    AuthTab.SIGN_IN -> {
                        OutlinedTextField(
                            value = emailInput,
                            onValueChange = { emailInput = it },
                            label = { Text("EMAIL") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text("PASSWORD") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                authStatus = "Signing in..."
                                MitravaBackend.signInWithPassword(emailInput.trim(), passwordInput) { ok, msg, token, uid ->
                                    authStatus = msg
                                    if (ok && token != null) {
                                        store.saveProfile(
                                            name = nameInput.ifBlank { emailInput.substringBefore("@") },
                                            guest = false,
                                            email = emailInput,
                                            token = token,
                                            id = uid ?: ""
                                        )
                                        store.loadRoomsFromPocketBase()
                                        onEnterSpaces()
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = Color.Black),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("UNLOCK & ENTER", fontWeight = FontWeight.Bold) }
                    }

                    AuthTab.REGISTER -> {
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it },
                            label = { Text("YOUR NAME") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = usernameInput,
                            onValueChange = { usernameInput = it },
                            label = { Text("USERNAME") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = emailInput,
                            onValueChange = { emailInput = it },
                            label = { Text("EMAIL") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text("PASSWORD") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = areaInput,
                            onValueChange = { q ->
                                areaInput = q
                                if (q.trim().length >= 2) {
                                    MitravaBackend.fetchAreas(q.trim()) { results ->
                                        areaSuggestions = results
                                    }
                                } else {
                                    areaSuggestions = emptyList()
                                }
                            },
                            label = { Text("ENTER AREA") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (areaSuggestions.isNotEmpty()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                areaSuggestions.forEach { area ->
                                    FilterChip(
                                        selected = areaInput == area,
                                        onClick = {
                                            areaInput = area
                                            areaSuggestions = emptyList()
                                        },
                                        label = { Text(area) }
                                    )
                                }
                            }
                        }
                        Button(
                            onClick = {
                                val user = usernameInput.ifBlank { nameInput }.trim()
                                authStatus = "Creating account..."
                                MitravaBackend.registerUser(user, emailInput.trim(), passwordInput) { ok, msg ->
                                    authStatus = msg
                                    if (ok) authTab = AuthTab.SIGN_IN
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = Color.Black),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("CREATE ACCOUNT", fontWeight = FontWeight.Bold) }
                    }
                }

                if (authStatus.isNotBlank()) {
                    Text(
                        authStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                TextButton(
                    onClick = {
                        authTab = if (authTab == AuthTab.SIGN_IN) AuthTab.REGISTER else AuthTab.SIGN_IN
                        authStatus = ""
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        if (authTab == AuthTab.SIGN_IN) "New here? Create Account"
                        else "Already have an account? Sign In",
                        color = NeonGreen
                    )
                }
            }
        }
    }
}

@Composable
fun QrMatrixPreview(seed: String, modifier: Modifier = Modifier) {
    val qrBitmap = remember(seed) {
        runCatching {
            val size = 512
            val bitMatrix = com.google.zxing.qrcode.QRCodeWriter().encode(
                seed,
                com.google.zxing.BarcodeFormat.QR_CODE,
                size,
                size
            )
            val pixels = IntArray(size * size)
            for (y in 0 until size) {
                val offset = y * size
                for (x in 0 until size) {
                    pixels[offset + x] = if (bitMatrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                }
            }
            android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, size, 0, 0, size, size)
            }.asImageBitmap()
        }.getOrNull()
    }
    if (qrBitmap != null) {
        androidx.compose.foundation.Image(
            bitmap = qrBitmap,
            contentDescription = "QR Code",
            modifier = modifier
                .size(240.dp)
                .background(Color.White, RoundedCornerShape(12.dp))
                .padding(12.dp)
        )
    }
}
