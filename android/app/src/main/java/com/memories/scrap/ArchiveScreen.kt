package com.memories.scrap

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun ArchiveScreen(
    store: MitravaStore,
    modifier: Modifier = Modifier
) {
    var selectedType by remember { mutableStateOf<CanvasItemType?>(null) }
    var viewingItem by remember { mutableStateOf<CanvasItem?>(null) }

    val allItems = store.itemsForActiveSpace()
    val filtered = if (selectedType == null) allItems else allItems.filter { it.type == selectedType }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Scrapbook & Archive (${store.activeSpace().name})", style = MaterialTheme.typography.titleMedium)

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = selectedType == null,
                onClick = { selectedType = null },
                label = { Text("All (${allItems.size})") }
            )
            CanvasItemType.entries.forEach { type ->
                FilterChip(
                    selected = selectedType == type,
                    onClick = { selectedType = type },
                    label = { Text(type.name.replace('_', ' ')) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(filtered, key = { it.id }) { item ->
                Card(
                    onClick = { viewingItem = item },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${item.type.name} • ${item.title}", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "By ${item.author} • ${item.timestamp}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    viewingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { viewingItem = null },
            title = { Text(item.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Type: ${item.type.name}")
                    Text("Author: ${item.author}")
                    if (item.body.isNotBlank()) Text("Details: ${item.body}")
                    if (item.type == CanvasItemType.POLAROID) {
                        Text("Border: ${item.border.label} • Filter: ${item.filter.label}")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingItem = null }) { Text("Close") }
            }
        )
    }
}
