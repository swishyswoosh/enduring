package app.enduring

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w360dp-h640dp")
class ExcerptDateSwipeTest {
    @get:Rule val compose = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val store = ExcerptStore.open(context)
    private val start = LocalDate.of(2026, 12, 8)
    private val date = mutableStateOf(start)
    private val calendar = SavedCalendar("test", "Swipe calendar", "https://example.org/calendar.json")

    @After fun closeStore() = store.close()

    @Test fun shortHorizontalSwipesNavigateBothWays() {
        showExcerpt(LayoutDirection.Ltr)
        swipeAcrossExcerpt(-52f)
        awaitExcerpt("Tomorrow’s excerpt")
        compose.runOnIdle { assertEquals(start.plusDays(1), date.value) }
        swipeAcrossExcerpt(52f)
        awaitExcerpt("Today’s excerpt")
        swipeAcrossExcerpt(52f)
        awaitExcerpt("Yesterday’s excerpt")
        compose.runOnIdle { assertEquals(start.minusDays(1), date.value) }
    }

    @Test fun swipeDirectionIsPhysicalInRtl() {
        showExcerpt(LayoutDirection.Rtl)
        swipeAcrossExcerpt(-115f)
        awaitExcerpt("Tomorrow’s excerpt")
        compose.runOnIdle { assertEquals(start.plusDays(1), date.value) }
        swipeAcrossExcerpt(115f)
        awaitExcerpt("Today’s excerpt")
    }

    @Test fun excerptMovesWithTheFingerBeforeRelease() {
        showExcerpt(LayoutDirection.Ltr)
        val excerpt = compose.onNodeWithText("Today’s excerpt")
        val rightBeforeDrag = excerpt.fetchSemanticsNode().boundsInRoot.right
        val screen = compose.onRoot()
        screen.performTouchInput {
            down(Offset(center.x, 76.dp.toPx()))
            moveBy(Offset(-104.dp.toPx(), 0f))
        }
        try {
            val rightDuringDrag = excerpt.fetchSemanticsNode().boundsInRoot.right
            assertTrue("The excerpt should move while the finger is down", rightDuringDrag < rightBeforeDrag)
        } finally {
            screen.performTouchInput { up() }
        }
    }

    @Test fun dateButtonsAndSwipesStayInSync() {
        showExcerpt(LayoutDirection.Ltr)
        compose.onNodeWithContentDescription("Next day").performClick()
        awaitExcerpt("Tomorrow’s excerpt")
        swipeAcrossExcerpt(52f)
        awaitExcerpt("Today’s excerpt")
        compose.runOnIdle { assertEquals(start, date.value) }
    }

    @Test fun tappingDateOpensItsMonthAndSelectingADayOpensItsExcerpt() {
        val repository = repositoryWithExcerpts()
        val paper = EnduringPalette.Paper
        val decemberFirst = start.withDayOfMonth(1)
        val locale = context.resources.configuration.locales[0] ?: Locale.US
        compose.setContent {
            EnduringTheme(paper) {
                EnduringApp(
                    repository = repository,
                    calendars = listOf(calendar),
                    today = decemberFirst.minusDays(1),
                    theme = paper,
                    themeSelection = ThemeSelection(paper, paper, EnduringPalette.Ink),
                    selectedCalendar = calendar,
                    passageTextSize = null,
                    widgetRequest = null,
                    consumeWidgetRequest = {},
                    setTheme = {},
                    setPassageTextSize = {},
                    setCalendar = {},
                )
            }
        }

        compose.onNodeWithContentDescription("Next day").performClick()
        compose.onNodeWithText(decemberFirst.formatDate("MMMMd", locale)).performTouchInput { click() }
        compose.onNodeWithContentDescription(start.formatDate("yMMMMEEEEd", locale))
            .performTouchInput { click() }
        awaitExcerpt("Today’s excerpt")
    }

    @Test fun verticalDragDoesNotChangeTheDate() {
        val today = (1..80).joinToString("\n") { "Line $it of today’s excerpt." }
        showExcerpt(LayoutDirection.Ltr, today = today)
        val scrollable = compose.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                hasAnyDescendant(hasText(today)),
        )
        val scroll = scrollable.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("The excerpt must extend beyond the viewport", scroll.maxValue() > 0f)
        val initialScroll = scroll.value()
        scrollable.performTouchInput { swipeUp() }
        compose.runOnIdle {
            assertTrue("The vertical swipe should move the excerpt", scroll.value() > initialScroll)
            assertEquals(start, date.value)
        }
    }

    private fun swipeAcrossExcerpt(horizontal: Float) {
        compose.onRoot().performTouchInput {
            val start = Offset(center.x, 76.dp.toPx())
            swipe(start, start + Offset(horizontal.dp.toPx(), 0f))
        }
    }

    private fun showExcerpt(layoutDirection: LayoutDirection, today: String = "Today’s excerpt") {
        val repository = repositoryWithExcerpts(today)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                EnduringTheme(EnduringPalette.Paper) {
                    ExcerptScreen(
                        repository = repository,
                        calendar = calendar,
                        date = date.value,
                        theme = EnduringPalette.Paper,
                        passageTextSize = null,
                        setPassageTextSize = {},
                        changeDate = { date.value = it },
                        chooseDate = {},
                    )
                }
            }
        }
        awaitExcerpt(today)
    }

    private fun repositoryWithExcerpts(today: String = "Today’s excerpt"): CalendarRepository {
        runBlocking {
            val dao = store.calendars()
            dao.insertCalendar(calendar)
            dao.insertExcerpts(
                listOf("Yesterday’s excerpt", today, "Tomorrow’s excerpt").mapIndexed { index, body ->
                    StoredExcerpt(
                        calendarId = calendar.id,
                        month = start.monthValue,
                        day = start.dayOfMonth + index - 1,
                        body = body,
                        citation = null,
                        imageUrl = null,
                    )
                },
            )
        }
        return CalendarRepository(context, store)
    }

    private fun awaitExcerpt(body: String) {
        compose.waitUntil(timeoutMillis = 2500) {
            compose.onNodeWithText(body).isDisplayed()
        }
    }
}
