package org.gospelhymns.jukebox.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import org.gospelhymns.jukebox.MainViewModel

@Composable
fun FavoritesScreen(vm: MainViewModel, onOpen: (Int) -> Unit) {
    val library = vm.library.value
    var filter by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    val shown = library.favorites.filter { fav -> filter == null || filter in fav.tagIds }
    Column(Modifier.fillMaxSize()) {
        Text(Zh.favorites, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp))
        OfflineBanner(vm)
        TextButton(
            onClick = { vm.downloadNumbers(shown.map { it.number }) },
            modifier = Modifier.padding(horizontal = 16.dp),
        ) { Text(Zh.downloadAll) }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text(Zh.allTags) })
            library.tags.forEach { tag ->
                FilterChip(selected = filter == tag.id, onClick = { filter = tag.id }, label = { Text(tag.name) })
            }
        }
        library.tags.forEach { tag ->
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tag.name, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    renaming = tag.id
                    renameText = tag.name
                }) { Text(Zh.rename) }
                TextButton(onClick = {
                    if (filter == tag.id) filter = null
                    vm.deleteTag(tag.id)
                }) { Text(Zh.delete) }
            }
        }
        if (shown.isEmpty()) {
            Text(Zh.noFavorites, modifier = Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(shown, key = { it.number }) { fav ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(fav.number) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    val title = vm.peekTitle(fav.number)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("第 ${fav.number} 首${if (title.isNullOrBlank()) "" else "  $title"}", style = MaterialTheme.typography.titleMedium)
                        DownloadedMark(vm, fav.number)
                    }
                    Text(vm.peekFirstLine(fav.number) ?: Zh.lyricPending, style = MaterialTheme.typography.bodySmall)
                    val labels = library.tagsFor(fav.number).joinToString("、") { it.name }
                    if (labels.isNotBlank()) {
                        Text(labels, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
                HorizontalDivider()
            }
        }
    }
    renaming?.let { id ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(Zh.rename) },
            text = {
                OutlinedTextField(value = renameText, onValueChange = { renameText = it }, label = { Text(Zh.tagName) })
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.renameTag(id, renameText)
                    renaming = null
                }) { Text(Zh.save) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(Zh.back) } },
        )
    }
}

@Composable
fun TagEditor(vm: MainViewModel, number: Int, onDismiss: () -> Unit) {
    val library = vm.library.value
    var selected by remember { mutableStateOf(library.tagsFor(number).map { it.id }.toSet()) }
    var draft by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${Zh.tags}　第 $number 首") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                library.tags.forEach { tag ->
                    FilterChip(
                        selected = tag.id in selected,
                        onClick = { selected = if (tag.id in selected) selected - tag.id else selected + tag.id },
                        label = { Text(tag.name) },
                    )
                }
                OutlinedTextField(value = draft, onValueChange = { draft = it }, label = { Text(Zh.newTag) }, singleLine = true)
                TextButton(onClick = {
                    val name = draft
                    draft = ""
                    vm.createTag(name) { id -> selected = selected + id }
                }) { Text(Zh.newTag) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (!library.isFavorite(number)) vm.toggleFavorite(number)
                vm.assignTags(number, selected.toList())
                onDismiss()
            }) { Text(Zh.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Zh.back) } },
    )
}
