package org.gospelhymns.jukebox.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.gospelhymns.jukebox.AudioMix
import org.gospelhymns.jukebox.LyricMode
import org.gospelhymns.jukebox.MainViewModel
import org.gospelhymns.jukebox.PlayerUiState
import org.gospelhymns.jukebox.data.HymnDetail
import org.gospelhymns.jukebox.data.PersonCredit
import org.gospelhymns.jukebox.data.SOURCE_HYMNAL
import org.gospelhymns.jukebox.data.SOURCE_UNKNOWN
import org.gospelhymns.jukebox.data.Stanza

@Composable
fun PlayerScreen(
    vm: MainViewModel,
    state: PlayerUiState,
    onAuthor: (String) -> Unit,
    onBackToCategory: () -> Unit,
    onBackToAuthor: () -> Unit,
    onOpenCategory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var about by rememberSaveable { mutableStateOf(false) }
    var playerExpanded by rememberSaveable { mutableStateOf(false) }
    var lyricScale by rememberSaveable { mutableFloatStateOf(2f) }
    var tagging by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = vm.returnToAuthor.value != null) { onBackToAuthor() }
    BackHandler(enabled = vm.returnToAuthor.value == null && vm.returnToCategory.value) { onBackToCategory() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Zh.appName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenSettings) { Text(Zh.settings) }
            IconButton(onClick = { about = true }) {
                Icon(Icons.Filled.Info, contentDescription = Zh.about)
            }
        }
        vm.returnToAuthor.value?.let { author ->
            TextButton(onClick = onBackToAuthor, contentPadding = PaddingValues(0.dp)) {
                Text("← ${Zh.backToAuthor}：${vm.displayName(author)}")
            }
        }
        if (vm.returnToCategory.value && vm.returnToAuthor.value == null) {
            val place = vm.catalog.place(state.number)
            TextButton(onClick = onBackToCategory, contentPadding = PaddingValues(0.dp)) {
                Text("← ${Zh.backToCategory}：${place?.category ?: ""}")
            }
        }
        CompactPlayer(vm, state, playerExpanded, onToggle = { playerExpanded = !playerExpanded }, onTags = { tagging = true })
        if (playerExpanded) {
            Header(vm, state, onAuthor, onOpenCategory)
            NumberField(vm, state)
        }
        Text(Zh.lyricsPanel, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
        ModeRow(state.lyricMode, lyricScale, vm::setLyricMode, { lyricScale = (lyricScale - 0.25f).coerceIn(1f, 3f) }, { lyricScale = (lyricScale + 0.25f).coerceIn(1f, 3f) })
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
        ) {
            LyricsBody(state, lyricScale)
            BioBlock(vm, state.hymn, onAuthor)
        }
    }
    if (about) {
        AlertDialog(
            onDismissRequest = { about = false },
            title = { Text(Zh.about) },
            text = { Text(Zh.aboutBody) },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearCache()
                    about = false
                }) { Text(Zh.clearCache) }
            },
            dismissButton = { TextButton(onClick = { about = false }) { Text(Zh.back) } },
        )
    }
    if (tagging) {
        TagEditor(vm, state.number) { tagging = false }
    }
}

@Composable
private fun Header(vm: MainViewModel, state: PlayerUiState, onAuthor: (String) -> Unit, onOpenCategory: () -> Unit) {
    val hymn = state.hymn?.takeIf { it.number == state.number }
    val place = vm.catalog.place(state.number)
    Text("第 ${state.number} 首", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Text(
        hymn?.chineseTitle?.ifBlank { "第 ${state.number} 首" } ?: "第 ${state.number} 首",
        style = MaterialTheme.typography.headlineMedium,
    )
    if (!hymn?.englishTitle.isNullOrBlank()) {
        Text(
            hymn?.englishTitle.orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            fontStyle = FontStyle.Italic,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (place != null) {
        TextButton(onClick = onOpenCategory, contentPadding = PaddingValues(0.dp)) {
            Text("${Zh.categoryLabel}　${place.category} · ${place.subcategory}")
        }
    }
    val credits = hymn ?: run {
        val credit = vm.catalog.credit(state.number)
        credit?.let {
            HymnDetail(number = state.number, lyricists = it.lyricists, composers = it.composers)
        }
    }
    if (credits != null) {
        CreditLine(vm, Zh.lyricist, credits.lyricists, onAuthor)
        CreditLine(vm, Zh.composer, credits.composers, onAuthor)
        val filled = (credits.lyricists + credits.composers).any { it.source != SOURCE_HYMNAL && it.source != SOURCE_UNKNOWN }
        if (filled) {
            Text(Zh.filled, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
    }
}

@Composable
private fun CreditLine(vm: MainViewModel, label: String, people: List<PersonCredit>, onAuthor: (String) -> Unit) {
    if (people.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        people.forEachIndexed { index, person ->
            TextButton(
                onClick = { onAuthor(vm.catalog.author(person.name)?.name ?: person.name) },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
            ) {
                Text(vm.displayName(person.name) + if (person.years.isNullOrBlank()) "" else "（${person.years}）")
            }
            if (index != people.lastIndex) Text("、")
        }
    }
}

@Composable
private fun CompactPlayer(vm: MainViewModel, state: PlayerUiState, expanded: Boolean, onToggle: () -> Unit, onTags: () -> Unit) {
    val hymn = state.hymn?.takeIf { it.number == state.number }
    val title = hymn?.chineseTitle?.ifBlank { null } ?: "第 ${state.number} 首"
    val favorite = vm.library.value.isFavorite(state.number)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, modifier = Modifier.weight(1f))
        IconButton(onClick = { vm.toggleFavorite(state.number) }) {
            Icon(
                if (favorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                contentDescription = Zh.favorites,
            )
        }
        TextButton(onClick = { onTags() }) { Text(Zh.tags) }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = vm::previous) { Icon(Icons.Filled.SkipPrevious, contentDescription = Zh.prev) }
        IconButton(onClick = vm::togglePlay, enabled = !state.loading) {
            Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (state.isPlaying) Zh.pause else Zh.play)
        }
        IconButton(onClick = vm::next) { Icon(Icons.Filled.SkipNext, contentDescription = Zh.next) }
        IconButton(onClick = onToggle) {
            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = if (expanded) Zh.collapsePlayer else Zh.expandPlayer)
        }
    }
    AudioChoice(vm, state)
    val duration = state.durationMs.coerceAtLeast(0L)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime(state.positionMs), style = MaterialTheme.typography.bodySmall)
        Text(formatTime(state.durationMs), style = MaterialTheme.typography.bodySmall)
    }
    if (duration > 0L) {
        Slider(
            value = state.positionMs.coerceIn(0L, duration).toFloat(),
            onValueChange = { vm.onSeek(it.toLong()) },
            onValueChangeFinished = vm::finishSeek,
            valueRange = 0f..duration.toFloat(),
        )
    } else if (state.loading || state.isPlaying) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
    }
    state.error?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun NumberField(vm: MainViewModel, state: PlayerUiState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = state.numberInput,
            onValueChange = vm::onNumberInput,
            modifier = Modifier.weight(1f),
            singleLine = true,
            label = { Text(Zh.number) },
            placeholder = { Text(Zh.numberHint) },
        )
        TextButton(onClick = { vm.submitNumber(autoplay = true) }) { Text(Zh.go) }
    }
}

@Composable
private fun AudioChoice(vm: MainViewModel, state: PlayerUiState) {
    val hymn = state.hymn?.takeIf { it.number == state.number } ?: return
    if (hymn.vocal() == null && hymn.instrumental() == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(
            selected = state.audioMix == AudioMix.Vocal,
            onClick = { vm.setAudioMix(AudioMix.Vocal) },
            enabled = hymn.vocal() != null,
            label = { Text(Zh.vocal) },
        )
        FilterChip(
            selected = state.audioMix == AudioMix.Instrumental,
            onClick = { vm.setAudioMix(AudioMix.Instrumental) },
            enabled = hymn.instrumental() != null,
            label = { Text(Zh.instrumental) },
        )
        Text(
            "${Zh.nowPlaying}：${if (state.audioMix == AudioMix.Vocal && hymn.vocal() != null) Zh.vocal else Zh.instrumental}",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    state.mixNote?.let {
        Text(it, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModeRow(mode: LyricMode, scale: Float, onMode: (LyricMode) -> Unit, onSmaller: () -> Unit, onLarger: () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ModeChip(Zh.chinese, mode == LyricMode.Chinese) { onMode(LyricMode.Chinese) }
        ModeChip(Zh.english, mode == LyricMode.English) { onMode(LyricMode.English) }
        ModeChip(Zh.bilingual, mode == LyricMode.Both) { onMode(LyricMode.Both) }
        TextButton(onClick = onSmaller, enabled = scale > 1f) { Text("A−", style = MaterialTheme.typography.bodyMedium) }
        TextButton(onClick = onLarger, enabled = scale < 3f) { Text("A+", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

@Composable
private fun lyricTextStyle(scale: Float): TextStyle {
    val base = MaterialTheme.typography.bodyLarge
    return base.copy(fontSize = base.fontSize * scale.toDouble(), lineHeight = base.lineHeight * scale.toDouble())
}

@Composable
private fun lyricLabelStyle(scale: Float): TextStyle {
    val base = MaterialTheme.typography.labelLarge
    return base.copy(fontSize = base.fontSize * scale.toDouble(), lineHeight = base.lineHeight * scale.toDouble())
}

@Composable
private fun LyricsBody(state: PlayerUiState, scale: Float) {
    val style = lyricTextStyle(scale)
    val labels = lyricLabelStyle(scale)
    val hymn = state.hymn?.takeIf { it.number == state.number }
    if (state.loading && hymn == null) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 24.dp)) {
            CircularProgressIndicator()
            Text(Zh.loading, modifier = Modifier.padding(start = 12.dp), style = style)
        }
        return
    }
    if (hymn == null) {
        Text(Zh.loadPrompt, modifier = Modifier.padding(vertical = 12.dp), style = style)
        return
    }
    when (state.lyricMode) {
        LyricMode.Chinese -> StanzaList(hymn.chineseStanzas, Zh.noChinese, style, labels)
        LyricMode.English -> StanzaList(hymn.englishStanzas, Zh.noEnglish, style, labels)
        LyricMode.Both -> Bilingual(hymn, style, labels)
    }
}

@Composable
private fun Bilingual(hymn: HymnDetail, style: TextStyle, labels: TextStyle) {
    val count = maxOf(hymn.chineseStanzas.size, hymn.englishStanzas.size)
    if (count == 0) {
        Text(Zh.noChinese, style = style)
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < 480.dp
        Column(Modifier.fillMaxWidth()) {
            if (stack) {
                for (index in 0 until count) {
                    val zh = hymn.chineseStanzas.getOrNull(index)
                    val en = hymn.englishStanzas.getOrNull(index)
                    Text(zh?.label ?: en?.label ?: "", style = labels, modifier = Modifier.padding(top = 12.dp))
                    Text(Zh.chinese, color = MaterialTheme.colorScheme.primary, style = labels)
                    LyricBlock(zh?.lines?.joinToString("\n") ?: Zh.emptySide, style)
                    Text(Zh.english, color = MaterialTheme.colorScheme.primary, style = labels, modifier = Modifier.padding(top = 4.dp))
                    LyricBlock(en?.lines?.joinToString("\n") ?: Zh.emptySide, style)
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(Zh.chinese, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.primary, style = labels)
                    Text(Zh.english, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.primary, style = labels)
                }
                for (index in 0 until count) {
                    val zh = hymn.chineseStanzas.getOrNull(index)
                    val en = hymn.englishStanzas.getOrNull(index)
                    Text(zh?.label ?: en?.label ?: "", style = labels, modifier = Modifier.padding(top = 12.dp))
                    Row(Modifier.fillMaxWidth()) {
                        LyricBlock(zh?.lines?.joinToString("\n") ?: Zh.emptySide, style, Modifier.weight(1f).padding(end = 12.dp))
                        LyricBlock(en?.lines?.joinToString("\n") ?: Zh.emptySide, style, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricBlock(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    Text(text, style = style, modifier = modifier.fillMaxWidth(), textAlign = TextAlign.Start)
}

@Composable
private fun StanzaList(stanzas: List<Stanza>, empty: String, style: TextStyle, labels: TextStyle) {
    if (stanzas.isEmpty()) {
        Text(empty, modifier = Modifier.padding(vertical = 8.dp), style = style)
        return
    }
    stanzas.forEach { stanza ->
        Text(stanza.label, style = labels, modifier = Modifier.padding(top = 12.dp))
        LyricBlock(stanza.lines.joinToString("\n"), style)
    }
}

@Composable
private fun BioBlock(vm: MainViewModel, hymn: HymnDetail?, onAuthor: (String) -> Unit) {
    if (hymn == null) return
    val people = (hymn.lyricists + hymn.composers).distinctBy { it.name }
    if (people.isEmpty()) return
    Text(Zh.bio, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp))
    people.forEach { person ->
        TextButton(onClick = { onAuthor(person.name) }) { Text(person.label()) }
        Text(vm.catalog.bio(person.name), style = MaterialTheme.typography.bodyMedium)
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000L)
    return "%d:%02d".format(total / 60L, total % 60L)
}
