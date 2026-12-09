package app.enduring

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DateTextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

fun LocalDate.formatDate(skeleton: String, locale: Locale): String =
    format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale))

@Composable
private fun LocalDate.shortDate(): String = formatDate("MMMMd", LocalLocale.current.platformLocale)

private val firstExcerptDate = LocalDate.of(1, 1, 1)
private val lastExcerptDate = LocalDate.of(9999, 12, 31)
private val excerptPageCount = (lastExcerptDate.toEpochDay() - firstExcerptDate.toEpochDay()).toInt() + 1

@Composable
fun ReaderScreen(
    repository: CalendarRepository,
    calendar: SavedCalendar,
    date: LocalDate,
    theme: EnduringPalette,
    passageTextSize: PassageTextSize?,
    setPassageTextSize: (PassageTextSize?) -> Unit,
    changeDate: (LocalDate) -> Unit,
) {
    val datePage = (date.toEpochDay() - firstExcerptDate.toEpochDay()).toInt()
    val pager = rememberPagerState(initialPage = datePage) { excerptPageCount }
    val onDateChange by rememberUpdatedState(changeDate)
    LaunchedEffect(pager, datePage) {
        if (pager.settledPage != datePage) pager.scrollToPage(datePage)
        snapshotFlow { pager.settledPage }.collect { page ->
            if (page != datePage) onDateChange(firstExcerptDate.plusDays(page.toLong()))
        }
    }

    Column(Modifier.fillMaxSize()) {
        val dateButtonSize = Modifier.size(width = 52.dp, height = 28.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { changeDate(date.minusDays(1)) },
                modifier = dateButtonSize,
                enabled = date > firstExcerptDate,
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day", Modifier.size(18.dp))
            }
            Text(date.shortDate(), Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            IconButton(
                onClick = { changeDate(date.plusDays(1)) },
                modifier = dateButtonSize,
                enabled = date < lastExcerptDate,
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day", Modifier.size(18.dp))
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 22.dp), color = MaterialTheme.colorScheme.primary)
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxWidth().weight(1f),
            beyondViewportPageCount = 1,
            reverseLayout = LocalLayoutDirection.current == LayoutDirection.Rtl,
            flingBehavior = PagerDefaults.flingBehavior(state = pager, snapPositionalThreshold = 0.10f),
        ) { page ->
            Box(Modifier.fillMaxSize().padding(horizontal = 22.dp)) {
                ExcerptPage(
                    repository, calendar, firstExcerptDate.plusDays(page.toLong()), theme,
                    passageTextSize, setPassageTextSize, loadPicture = page == pager.settledPage,
                )
            }
        }
    }
}

@Composable
private fun ExcerptPage(
    repository: CalendarRepository,
    calendar: SavedCalendar,
    date: LocalDate,
    theme: EnduringPalette,
    passageTextSize: PassageTextSize?,
    setPassageTextSize: (PassageTextSize?) -> Unit,
    loadPicture: Boolean,
) {
    val result by key(repository, calendar.id, date) {
        produceState<Result<Excerpt?>?>(null) {
            observe({ repository.observeExcerpt(calendar.id, date.monthValue, date.dayOfMonth) }) { value = it }
        }
    }
    val entry = result?.getOrNull()
    val context = LocalContext.current
    when {
        entry != null -> key(calendar.id, date) {
            ReaderPassage(
                entry, theme, passageTextSize, setPassageTextSize,
                readAloud = {
                    context.startActivity(
                        Intent(context, WidgetSpeechActivity::class.java)
                            .putExtra(ExcerptWidget.CalendarExtra, calendar.id)
                            .putExtra(ExcerptWidget.DateExtra, date.toString()),
                    )
                },
                loadPicture = loadPicture,
                modifier = Modifier.fillMaxSize(),
            )
        }
        result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        else -> Text(
            if (result?.isFailure == true) "Couldn’t load the excerpt." else "No excerpt for this date.",
            Modifier.padding(vertical = 20.dp),
        )
    }
}

@Composable
private fun ReaderPassage(
    excerpt: Excerpt,
    theme: EnduringPalette,
    selectedSize: PassageTextSize?,
    setSize: (PassageTextSize?) -> Unit,
    readAloud: () -> Unit,
    loadPicture: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val imageUrl = excerpt.imageUrl?.takeIf { it.isNotBlank() }
    val picture by key(context, lifecycle, imageUrl) {
        produceState<ReaderPicture?>(null, loadPicture) {
            if (loadPicture && imageUrl != null) {
                loadReaderImage(
                    internet = validatedInternet(context),
                    resumed = lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.RESUMED) },
                    load = { CalendarImages.load(context, imageUrl, CalendarImages.READER_MAX_DIMENSION) },
                    show = { value = ReaderPicture(it?.asImageBitmap()) },
                )
            }
        }
    }
    val image = picture?.image
    val citation = excerpt.citation?.takeIf { it.isNotBlank() }
    if (excerpt.body.isBlank()) {
        BoxWithConstraints(modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            val citationHeight = maxHeight / 3
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    when {
                        image != null -> Image(
                            image, contentDescription = stringResource(R.string.calendar_image_description),
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                        )
                        imageUrl != null && picture == null -> {
                            val loadingLabel = stringResource(R.string.calendar_image_loading)
                            CircularProgressIndicator(Modifier.semantics { contentDescription = loadingLabel })
                        }
                        else -> Text(stringResource(R.string.calendar_image_unavailable))
                    }
                }
                if (citation != null) {
                    ExcerptCitation(
                        citation,
                        modifier = Modifier.fillMaxWidth().heightIn(max = citationHeight)
                            .verticalScroll(rememberScrollState()).padding(top = 8.dp),
                    )
                }
            }
        }
        return
    }

    // Reserve the backdrop layout before the bitmap arrives so the excerpt stays in place.
    val hasBackdrop = imageUrl != null
    val sage = theme == EnduringPalette.Sage
    val cardPadding = if (sage || hasBackdrop) 16.dp else 0.dp
    val maskInset = if (hasBackdrop) 8.dp else 0.dp
    val backdropColors = if (image != null) excerptBackdropColors(theme) else null
    val verticalPadding = 12.dp
    val controlsHeight = 48.dp
    val palette = MaterialTheme.colorScheme
    val limitToHalf = hasBackdrop && selectedSize == null
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val width = with(density) {
            (maxWidth.roundToPx() - 2 * (cardPadding.roundToPx() + maskInset.roundToPx())).coerceAtLeast(1)
        }
        val panelHeight = with(density) {
            (maxHeight.roundToPx() - controlsHeight.roundToPx() - 2 * verticalPadding.roundToPx())
                .coerceAtLeast(0)
        }
        val viewportHeight = passageViewportHeight(panelHeight, limitToHalf)
        val height = (viewportHeight - 2 * with(density) { cardPadding.roundToPx() }).coerceAtLeast(0)
        val template = passageTextStyle(theme, PassageTextSize.of(23))
        val measurer = rememberTextMeasurer()
        val size = selectedSize ?: remember(excerpt.body, template, width, height, measurer) {
            fitPassageTextSize { candidate ->
                val layout = measurer.measure(
                    text = excerpt.body,
                    style = template.withPassageTextSize(candidate),
                    constraints = Constraints(maxWidth = width),
                )
                layout.size.height <= height && !layout.didOverflowWidth
            }
        }
        val shape = RoundedCornerShape(if (sage) 20.dp else 0.dp)
        val passage: @Composable () -> Unit = {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = when {
                    backdropColors != null -> backdropColors.mask
                    sage -> Color(0xFFF7F8EE)
                    else -> palette.surface
                },
                shape = if (backdropColors != null) RoundedCornerShape(12.dp) else shape,
            ) {
                SelectionContainer(Modifier.padding(cardPadding)) {
                    Text(
                        excerpt.body,
                        color = backdropColors?.text ?: Color.Unspecified,
                        style = template.withPassageTextSize(size),
                    )
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (hasBackdrop) {
                Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = verticalPadding).clip(shape)) {
                    if (image != null) {
                        Image(image, contentDescription = null, modifier = Modifier.matchParentSize(),
                            contentScale = ContentScale.Crop)
                    }
                    BackdropText(
                        passage = {
                            val passageViewport = if (limitToHalf) {
                                Modifier.heightIn(max = with(density) { viewportHeight.toDp() })
                            } else {
                                Modifier
                            }
                            Box(passageViewport.padding(horizontal = maskInset).verticalScroll(rememberScrollState())) {
                                passage()
                            }
                        },
                        citation = {
                            if (citation != null) {
                                ExcerptCitation(
                                    citation,
                                    modifier = Modifier.padding(end = 8.dp, bottom = 8.dp)
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    backdropText = backdropColors?.text,
                                )
                            }
                        },
                    )
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                            .heightIn(min = maxHeight).padding(vertical = verticalPadding),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        passage()
                        if (citation != null) {
                            ExcerptCitation(citation, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        }
                    }
                }
            }
            Row(
                Modifier.align(Alignment.CenterHorizontally).height(controlsHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = readAloud) {
                    Icon(painterResource(R.drawable.ic_volume_up), "Read aloud")
                }
                PassageSizeControls(selectedSize, size, setSize, compact = true)
            }
        }
    }
}

@Composable
private fun BackdropText(passage: @Composable () -> Unit, citation: @Composable () -> Unit) {
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            Box { passage() }
            Box { citation() }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        // A scrollable credit can use at most a quarter of the backdrop, so the centered
        // excerpt keeps the half-height viewport used for its automatic font size.
        val credit = measurables[1].measure(Constraints(maxWidth = width, maxHeight = height / 4))
        val excerpt = measurables[0].measure(Constraints(maxWidth = width, maxHeight = height - 2 * credit.height))
        layout(width, height) {
            excerpt.place(0, (height - excerpt.height) / 2)
            credit.place(width - credit.width, height - credit.height)
        }
    }
}

private data class ReaderPicture(val image: ImageBitmap?)

@Composable
private fun ExcerptCitation(
    markdown: String,
    modifier: Modifier = Modifier,
    backdropText: Color? = null,
) {
    val palette = MaterialTheme.colorScheme
    val linkColor = backdropText ?: palette.primary
    val citation = remember(markdown, linkColor) {
        val linkStyles = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
        buildAnnotatedString {
            citationParts(markdown).forEach { part ->
                val style = when (part.format) {
                    CitationFormat.Plain -> SpanStyle()
                    CitationFormat.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
                    CitationFormat.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
                    CitationFormat.BoldItalic -> SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
                    CitationFormat.Code -> SpanStyle(fontFamily = FontFamily.Monospace)
                }
                withStyle(style) {
                    val url = part.url
                    if (url == null) append(part.text)
                    else withLink(LinkAnnotation.Url(url, linkStyles)) { append(part.text) }
                }
            }
        }
    }
    SelectionContainer {
        Text(
            citation, modifier,
            color = backdropText ?: palette.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
            textAlign = TextAlign.Right,
        )
    }
}

@Composable
fun CalendarScreen(
    selected: LocalDate,
    today: LocalDate,
    calendar: SavedCalendar,
    month: LocalDate,
    chooseCalendar: () -> Unit,
    changeMonth: (LocalDate) -> Unit,
    openDate: (LocalDate) -> Unit,
) {
    val locale = LocalLocale.current.platformLocale
    val firstDay = WeekFields.of(locale).firstDayOfWeek
    val offset = (month.dayOfWeek.value - firstDay.value + 7) % 7
    val weeks = (offset + month.lengthOfMonth() + 6) / 7
    val palette = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        CalendarButton(calendar.name, chooseCalendar)
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onClick = { changeMonth(month.minusMonths(1)) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month")
            }
            Text(month.formatDate("yMMMM", locale), style = MaterialTheme.typography.headlineSmall)
            IconButton(onClick = { changeMonth(month.plusMonths(1)) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month")
            }
        }
        HorizontalDivider(color = palette.primary)
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            repeat(7) { column ->
                val weekday = DayOfWeek.of((firstDay.value + column - 1) % 7 + 1)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(weekday.getDisplayName(DateTextStyle.NARROW, locale),
                        Modifier.semantics { contentDescription = weekday.getDisplayName(DateTextStyle.FULL, locale) },
                        color = palette.onSurfaceVariant)
                }
            }
        }
        HorizontalDivider()
        repeat(weeks) { row ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { column ->
                    val day = row * 7 + column + 1 - offset
                    val cellDate = if (day in 1..month.lengthOfMonth()) month.withDayOfMonth(day) else null
                    val description = cellDate?.formatDate("yMMMMEEEEd", locale)
                    val cellModifier = if (cellDate == null) Modifier else Modifier
                        .clickable(role = Role.Button) { openDate(cellDate) }
                        .semantics { contentDescription = description.orEmpty() }
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).then(cellModifier), contentAlignment = Alignment.Center) {
                        if (cellDate != null) {
                            val active = selected == cellDate
                            val circle = when {
                                active -> Modifier.background(palette.primary, CircleShape)
                                today == cellDate -> Modifier.border(1.dp, palette.primary, CircleShape)
                                else -> Modifier
                            }
                            Box(circle.defaultMinSize(minWidth = 36.dp, minHeight = 36.dp).padding(4.dp),
                                contentAlignment = Alignment.Center) {
                                Text(day.toString(), color = if (active) palette.onPrimary else palette.onSurface)
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 8.dp))
        TextButton(onClick = { changeMonth(today.withDayOfMonth(1)); openDate(today) },
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp)) {
            Text("Jump to today")
        }
    }
}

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
    val terms = remember(text) { keywordQuery(text) }
    val names = remember(calendars) { calendars.associate { it.id to it.name } }
    val pages = remember(repository, terms, calendarId) {
        repository.observeSearch(text, calendarId).onStart { delay(150) }
    }.collectAsLazyPagingItems()
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        OutlinedTextField(
            value = text, onValueChange = { changeText(it.take(512)) },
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
                        item { TextButton(onClick = pages::retry) { Text("Try again") } }
                    }
                    items(pages.itemCount, key = pages.itemKey { it.id }) { index ->
                        val hit = pages[index] ?: return@items
                        val label = names[hit.calendarId]
                        val date = LocalDate.of(2024, hit.month, hit.day)
                        HorizontalDivider()
                        Column(Modifier.fillMaxWidth().clickable {
                            focus.clearFocus()
                            selectHit(hit)
                        }.padding(vertical = 14.dp)) {
                            Text(listOfNotNull(date.shortDate(), label).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(highlight(hit.excerpt, MaterialTheme.colorScheme.secondaryContainer,
                                MaterialTheme.colorScheme.onSecondaryContainer),
                                Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    when (pages.loadState.append) {
                        is LoadState.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        is LoadState.Error -> item { TextButton(onClick = pages::retry) { Text("Try again") } }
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

@Composable
private fun CalendarButton(label: String, choose: () -> Unit) {
    OutlinedButton(
        onClick = choose, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Choose calendar")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarSheet(
    calendars: List<SavedCalendar>,
    selectedId: String?,
    allowAll: Boolean,
    dismiss: () -> Unit,
    choose: (String?) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)
            .padding(bottom = 24.dp).selectableGroup()) {
            Text("Choose a calendar", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 12.dp))
            if (allowAll) ChoiceRow("All calendars", selectedId == null) { choose(null) }
            calendars.forEach { calendar ->
                ChoiceRow(calendar.name, calendar.id == selectedId) { choose(calendar.id) }
            }
        }
    }
}

@Composable
fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick)
        .heightIn(min = 58.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 10.dp), style = MaterialTheme.typography.titleMedium)
        RadioButton(selected = selected, onClick = null)
    }
}

private suspend fun <T> observe(flow: () -> Flow<T>, publish: (Result<T>) -> Unit) {
    try {
        flow().collect { publish(Result.success(it)) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        publish(Result.failure(failure))
    }
}
