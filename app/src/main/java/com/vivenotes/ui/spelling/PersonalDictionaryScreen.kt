package com.vivenotes.ui.spelling

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.vivenotes.R
import com.vivenotes.ui.icons.MaterialSymbols
import java.util.Locale
import kotlinx.coroutines.launch

internal object PersonalDictionaryTags {
    const val SCREEN = "personal-dictionary"
    const val BACK = "personal-dictionary-back"
    const val SEARCH = "personal-dictionary-search"
    const val CLEAR_SEARCH = "personal-dictionary-clear-search"
    const val COUNT = "personal-dictionary-count"
    const val LOADING = "personal-dictionary-loading"
    const val EMPTY = "personal-dictionary-empty"
    const val NO_MATCH = "personal-dictionary-no-match"
    fun row(word: String) = "personal-dictionary-word-$word"
    fun remove(word: String) = "personal-dictionary-remove-$word"
}

/** The words a [query] finds: those containing it, ignoring case and the apostrophe's shape. */
internal fun List<String>.matching(query: String): List<String> {
    val needle = query.trim().replace('’', '\'').lowercase(Locale.US)
    return if (needle.isEmpty()) this else filter { needle in it }
}

/**
 * The words the writer added to the spelling dictionary, with a count, a search over them and a way
 * to take each one out again.
 *
 * Removing a word is immediate and offers Undo, as deleting a page does, rather than asking first:
 * a removed word only comes back as an underline, and adding it again is one tap.
 *
 * [words] is null until the dictionary has been read, so a list still loading is not mistaken for
 * an empty one.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PersonalDictionaryScreen(
    words: List<String>?,
    onBack: () -> Unit,
    onRemove: (String) -> Unit,
    onRestore: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(words, query) { words?.matching(query) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val resources = LocalResources.current
    val undoLabel = stringResource(R.string.workspace_undo)

    fun remove(word: String) {
        onRemove(word)
        // The newest removal is the one worth undoing; an older notice gives way to it.
        snackbarHostState.currentSnackbarData?.dismiss()
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = resources.getString(R.string.spelling_dictionary_removed, word),
                actionLabel = undoLabel,
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) onRestore(word)
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag(PersonalDictionaryTags.SCREEN),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.spelling_dictionary)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag(PersonalDictionaryTags.BACK),
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.ArrowBack,
                            contentDescription = stringResource(R.string.navigate_back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { contentPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(contentPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            ) {
                SearchField(
                    query = query,
                    onQueryChange = { query = it },
                    onSearch = { focusManager.clearFocus() },
                )
                when {
                    words == null || shown == null -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        LoadingIndicator(Modifier.testTag(PersonalDictionaryTags.LOADING))
                    }

                    else -> {
                        Count(total = words.size, matches = shown.size, searching = query.isNotBlank())
                        when {
                            words.isEmpty() -> Message(
                                text = stringResource(R.string.spelling_dictionary_empty),
                                tag = PersonalDictionaryTags.EMPTY,
                            )

                            shown.isEmpty() -> Message(
                                text = stringResource(R.string.spelling_dictionary_no_match, query.trim()),
                                tag = PersonalDictionaryTags.NO_MATCH,
                            )

                            else -> WordList(shown, ::remove)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Filters the list in place as the writer types. Material's search bar expands into a results
 * surface of its own, which a list already on screen has no use for, so this is a text field in the
 * search bar's pill.
 */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit) {
    val label = stringResource(R.string.spelling_dictionary_search)
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .testTag(PersonalDictionaryTags.SEARCH),
        placeholder = { Text(label) },
        leadingIcon = { Icon(MaterialSymbols.Search, contentDescription = null) },
        trailingIcon = if (query.isEmpty()) {
            null
        } else {
            {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.testTag(PersonalDictionaryTags.CLEAR_SEARCH),
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Close,
                        contentDescription = stringResource(R.string.spelling_dictionary_clear_search),
                    )
                }
            }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Search,
        ),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
    )
}

@Composable
private fun Count(total: Int, matches: Int, searching: Boolean) {
    val words = pluralStringResource(R.plurals.spelling_dictionary_count, total, total)
    Text(
        text = if (searching) {
            stringResource(
                R.string.panel_separated,
                words,
                pluralStringResource(R.plurals.spelling_dictionary_matches, matches, matches),
            )
        } else {
            words
        },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(start = 4.dp, top = 16.dp, bottom = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(PersonalDictionaryTags.COUNT),
    )
}

@Composable
private fun Message(text: String, tag: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 32.dp)
            .testTag(tag),
    )
}

/** The rows sit in one rounded group, split by thin gaps, with the outer corners rounder. */
@Composable
private fun WordList(words: List<String>, onRemove: (String) -> Unit) {
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        itemsIndexed(words, key = { _, word -> word }) { index, word ->
            val outer = 16.dp
            val inner = 4.dp
            val shape = RoundedCornerShape(
                topStart = if (index == 0) outer else inner,
                topEnd = if (index == 0) outer else inner,
                bottomStart = if (index == words.lastIndex) outer else inner,
                bottomEnd = if (index == words.lastIndex) outer else inner,
            )
            ListItem(
                headlineContent = { Text(word, style = MaterialTheme.typography.bodyLarge) },
                trailingContent = {
                    IconButton(
                        onClick = { onRemove(word) },
                        modifier = Modifier.testTag(PersonalDictionaryTags.remove(word)),
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.Delete,
                            contentDescription = stringResource(R.string.spelling_dictionary_remove, word),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
                colors = ListItemDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                modifier = Modifier
                    .animateItem(fadeInSpec = effects, placementSpec = spatial, fadeOutSpec = effects)
                    .clip(shape)
                    .testTag(PersonalDictionaryTags.row(word)),
            )
        }
    }
}
