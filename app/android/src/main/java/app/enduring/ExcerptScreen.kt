package app.enduring

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map

private val firstExcerptDate = LocalDate.of(1, 1, 1)
private val lastExcerptDate = LocalDate.of(9999, 12, 31)
private val excerptPageCount = (lastExcerptDate.toEpochDay() - firstExcerptDate.toEpochDay()).toInt() + 1

@Composable
fun ExcerptScreen(
    repository: CalendarRepository,
    calendar: SavedCalendar,
    date: LocalDate,
    theme: EnduringPalette,
    passageTextSize: PassageTextSize?,
    setPassageTextSize: (PassageTextSize?) -> Unit,
    changeDate: (LocalDate) -> Unit,
    chooseDate: () -> Unit,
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
            Text(
                text = date.shortDate(),
                modifier = Modifier.weight(1f)
                    .clickable(onClickLabel = "Choose date", role = Role.Button, onClick = chooseDate),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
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
            try {
                repository.observeExcerpt(calendar.id, date.monthValue, date.dayOfMonth).collect {
                    value = Result.success(it)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                value = Result.failure(failure)
            }
        }
    }
    val entry = result?.getOrNull()
    val context = LocalContext.current
    when {
        entry != null -> key(calendar.id, date) {
            ExcerptPassage(
                entry, theme, passageTextSize, setPassageTextSize,
                readAloud = {
                    context.startActivity(ExcerptSpeechActivity.intent(context, calendar.id, date))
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
private fun ExcerptPassage(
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
        produceState<ExcerptPicture?>(null, loadPicture) {
            if (loadPicture && imageUrl != null) {
                loadExcerptImage(
                    internet = validatedInternet(context),
                    resumed = lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.RESUMED) },
                    load = { CalendarImages.load(context, imageUrl, CalendarImages.MAX_IMAGE_DIMENSION) },
                    show = { value = ExcerptPicture(it?.asImageBitmap()) },
                )
            }
        }
    }
    val image = picture?.image
    val citation = excerpt.citation?.takeIf { it.isNotBlank() }
    if (excerpt.body.isBlank()) {
        PictureOnlyExcerpt(
            image = image,
            citation = citation,
            loading = imageUrl != null && picture == null,
            modifier = modifier,
        )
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
                    Icon(painterResource(R.drawable.ic_volume_up), stringResource(R.string.read_aloud))
                }
                PassageSizeControls(selectedSize, size, setSize, compact = true)
            }
        }
    }
}

@Composable
private fun PictureOnlyExcerpt(
    image: ImageBitmap?,
    citation: String?,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        val citationHeight = maxHeight / 3
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                when {
                    image != null -> Image(
                        image, contentDescription = stringResource(R.string.calendar_image_description),
                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                    )
                    loading -> {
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
        // Cap the citation at a quarter of the backdrop so at least half stays available to the centered excerpt.
        val credit = measurables[1].measure(Constraints(maxWidth = width, maxHeight = height / 4))
        val excerpt = measurables[0].measure(Constraints(maxWidth = width, maxHeight = height - 2 * credit.height))
        layout(width, height) {
            excerpt.place(0, (height - excerpt.height) / 2)
            credit.place(width - credit.width, height - credit.height)
        }
    }
}

private data class ExcerptPicture(val image: ImageBitmap?)
