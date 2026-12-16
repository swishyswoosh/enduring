package app.enduring

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import java.time.MonthDay
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onStart

@Composable
fun SearchScreen(
    repository: CalendarRepository,
    calendars: List<SavedCalendar>,
    text: String,
    calendarId: String?,
    changeText: (String) -> Unit,
    changeScope: (String?) -> Unit,
    selectHit: (SearchHit) -> Unit,
) {
    var showScope by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val locale = LocalLocale.current.platformLocale
    val terms = remember(text) { keywordQuery(text) }
    val names = remember(calendars) { calendars.associate { it.id to it.name } }
    val pages = remember(repository, terms, calendarId) {
        repository.observeSearch(text, calendarId).onStart { delay(150) }
    }.collectAsLazyPagingItems()
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        OutlinedTextField(
            value = text, onValueChange = { changeText(it.take(MAX_SEARCH_INPUT_LENGTH)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Search excerpts") }, singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (text.isNotEmpty()) IconButton(onClick = { changeText("") }) {
                    Icon(Icons.Filled.Clear, "Clear search")
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        Spacer(Modifier.height(10.dp))
        CalendarButton(names[calendarId] ?: "All calendars") { showScope = true }
        Spacer(Modifier.height(10.dp))
        when {
            terms.isEmpty() -> Text("Enter a keyword.", Modifier.padding(top = 12.dp))
            pages.itemCount == 0 && pages.loadState.refresh is LoadState.Loading ->
                LinearProgressIndicator(Modifier.fillMaxWidth())
            pages.itemCount == 0 && pages.loadState.refresh is LoadState.Error ->
                Text("Couldn’t search the excerpts.", Modifier.padding(top = 12.dp))
            pages.itemCount == 0 -> Text("No excerpts found.", Modifier.padding(top = 12.dp))
            else -> key(terms, calendarId) {
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                    if (pages.loadState.prepend is LoadState.Error) {
                        item { TextButton(onClick = pages::retry) { Text(stringResource(R.string.try_again)) } }
                    }
                    items(pages.itemCount, key = pages.itemKey { it.id }) { index ->
                        val hit = pages[index] ?: return@items
                        val label = names[hit.calendarId]
                        val dateLabel = MonthDay.of(hit.month, hit.day).formatExcerptDate(locale)
                        HorizontalDivider()
                        Column(Modifier.fillMaxWidth().clickable {
                            focus.clearFocus()
                            selectHit(hit)
                        }.padding(vertical = 14.dp)) {
                            Text(listOfNotNull(dateLabel, label).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(highlight(hit.excerpt, MaterialTheme.colorScheme.secondaryContainer,
                                MaterialTheme.colorScheme.onSecondaryContainer),
                                Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    when (pages.loadState.append) {
                        is LoadState.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        is LoadState.Error -> item { TextButton(onClick = pages::retry) { Text(stringResource(R.string.try_again)) } }
                        is LoadState.NotLoading -> Unit
                    }
                }
            }
        }
    }
    if (showScope) CalendarSheet(calendars, calendarId, allowAll = true, dismiss = { showScope = false }) {
        changeScope(it)
        showScope = false
    }
}

private fun highlight(text: String, color: Color, foreground: Color): AnnotatedString = buildAnnotatedString {
    snippetParts(text).forEach { part ->
        if (part.highlighted) withStyle(SpanStyle(color = foreground, background = color)) {
            append(part.text)
        } else append(part.text)
    }
}
