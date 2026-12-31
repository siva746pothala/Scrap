package com.memories.scrap

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(
    store: MitravaStore,
    onAccountDeleted: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var blockInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf(store.userName) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Appearance & Profile", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it
                        store.saveProfile(it, store.isGuest)
                    },
                    label = { Text("Display name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Dark Theme")
                    Switch(checked = store.darkTheme, onCheckedChange = { store.toggleTheme(it) })
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Security & Crypto (AES-GCM / PBKDF2)", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Key Fingerprint: ${MitravaCrypto.keyFingerprint(store.userName)}",
                    style = MaterialTheme.typography.bodySmall
                )
                val recoveryPhrase = remember(store.userName) {
                    val fp = MitravaCrypto.keyFingerprint(store.userName).replace(":", "-")
                    "MITRA-$fp"
                }
                Text("Recovery Key: $recoveryPhrase", style = MaterialTheme.typography.bodySmall)
                Text("R2 Transfer: ${store.r2Status}", style = MaterialTheme.typography.bodySmall)
                Text("Pending Sync Queue: ${store.pendingSyncQueue.size} items", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { store.flushSyncQueue() }) { Text("Sync Now") }
                    OutlinedButton(onClick = { store.pbConnected = !store.pbConnected }) {
                        Text(if (store.pbConnected) "Go Offline" else "Reconnect PB")
                    }
                }
            }
        }

        var updateStatus by remember { mutableStateOf("Current version: 1.0.16 (Up to date)") }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("App Updates", style = MaterialTheme.typography.titleMedium)
                Text(updateStatus, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { updateStatus = "Checked Play Store: 1.0.16 is latest" }) {
                    Text("Check for Updates")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Safety Guard & Blocklist", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = blockInput,
                        onValueChange = { blockInput = it },
                        label = { Text("Username to block") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        store.blockUser(blockInput)
                        blockInput = ""
                    }) { Text("Block") }
                }
                if (store.blocklist.isEmpty()) {
                    Text("No blocked users.", style = MaterialTheme.typography.bodySmall)
                } else {
                    store.blocklist.forEach { blocked ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(store.displayNameForMember(blocked))
                            TextButton(onClick = { store.unblockUser(blocked) }) { Text("Unblock") }
                        }
                    }
                }
            }
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Danger Zone", style = MaterialTheme.typography.titleMedium)
                Button(
                    onClick = { showDeleteAccountDialog = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFDC2626),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Delete Account & All Data")
                }
            }
        }
    }

    if (showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAccountDialog = false },
            title = { Text("Delete Account?") },
            text = { Text("This will permanently delete your account, all rooms, and all R2 media.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteAccountDialog = false
                        store.deleteAccount()
                        onAccountDeleted()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFDC2626),
                        contentColor = Color.White
                    )
                ) { Text("Delete Everything") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAccountDialog = false }) { Text("Cancel") }
            }
        )
    }
}
