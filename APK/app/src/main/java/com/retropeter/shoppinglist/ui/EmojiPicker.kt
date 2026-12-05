package com.retropeter.shoppinglist.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.retropeter.shoppinglist.EmojiCatalog
import com.retropeter.shoppinglist.EmojiData
import com.retropeter.shoppinglist.EmojiEntry
import com.retropeter.shoppinglist.R
import com.retropeter.shoppinglist.SettingsStore

/** [text] inserted at the cursor (replacing a selection), cursor behind it. */
internal fun TextFieldValue.insert(text: String): TextFieldValue {
    val start = selection.min
    return TextFieldValue(this.text.replaceRange(start, selection.max, text), TextRange(start + text.length))
}

/** Smiley button for a text field's leading icon; opens the [EmojiPicker]. */
@Composable
internal fun EmojiButton(onPick: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(painterResource(R.drawable.ic_emoji), contentDescription = stringResource(R.string.emoji_open))
    }
    if (open) {
        EmojiPicker(
            onPick = {
                open = false
                onPick(it)
            },
            onDismiss = { open = false },
        )
    }
}

private const val RECENT = "recent"

/** Tab icon per group key (recently used first, then emoji-test.txt order). */
private val groupIcons = mapOf(
    RECENT to "🕘", "food" to "🍔", "smileys" to "😀", "people" to "👋", "nature" to "🐻",
    "travel" to "🚗", "activities" to "⚽", "objects" to "💡", "symbols" to "❤️", "flags" to "🏁",
)

private fun groupLabel(key: String): Int = when (key) {
    RECENT -> R.string.emoji_group_recent
    "food" -> R.string.emoji_group_food
    "smileys" -> R.string.emoji_group_smileys
    "people" -> R.string.emoji_group_people
    "nature" -> R.string.emoji_group_nature
    "travel" -> R.string.emoji_group_travel
    "activities" -> R.string.emoji_group_activities
    "objects" -> R.string.emoji_group_objects
    "symbols" -> R.string.emoji_group_symbols
    else -> R.string.emoji_group_flags
}

/**
 * Emoji picker with search (English and German names/keywords), groups
 * as tabs - food first, it is a shopping list - and the recently used ones.
 */
@Composable
internal fun EmojiPicker(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore(context.applicationContext) }
    val data by produceState<EmojiData?>(initialValue = null) {
        value = EmojiCatalog.load(context.applicationContext)
    }
    var query by rememberSaveable { mutableStateOf("") }
    val recent = remember { store.recentEmojis }
    val groups = remember(data) {
        val loaded = data?.groups.orEmpty()
        listOfNotNull(RECENT.takeIf { recent.isNotEmpty() }) + loaded.sortedBy { if (it == "food") 0 else 1 }
    }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = group ?: groups.firstOrNull()
    val german = LocalConfiguration.current.locales[0].language == "de"

    val shown: List<EmojiEntry> = remember(data, query, selected) {
        val all = data?.emojis.orEmpty()
        when {
            query.isNotBlank() -> EmojiCatalog.search(all, query)
            selected == RECENT -> recent.mapNotNull { e -> all.firstOrNull { it.e == e } }
            else -> all.filter { it.g == selected }
        }
    }
    val pick = { entry: EmojiEntry ->
        store.addRecentEmoji(entry.e)
        onPick(entry.e)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.75f),
        ) {
            Column(
                modifier = Modifier.padding(top = 16.dp, start = 16.dp, end = 16.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.emoji_search)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (query.isBlank()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(groups, key = { it }) { key ->
                            val label = stringResource(groupLabel(key))
                            FilterChip(
                                selected = key == selected,
                                onClick = { group = key },
                                label = { Text(groupIcons[key].orEmpty(), fontSize = 18.sp) },
                                modifier = Modifier.semantics { contentDescription = label },
                            )
                        }
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        data == null -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        shown.isEmpty() -> Text(
                            stringResource(R.string.emoji_none),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center),
                        )
                        else -> LazyVerticalGrid(columns = GridCells.Adaptive(48.dp), modifier = Modifier.fillMaxSize()) {
                            items(shown, key = { it.e }) { entry ->
                                val name = if (german && entry.de.isNotEmpty()) entry.de else entry.en
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .clickable(onClickLabel = name) { pick(entry) }
                                        .semantics { contentDescription = name },
                                ) {
                                    Text(entry.e, fontSize = 28.sp)
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        }
    }
}
