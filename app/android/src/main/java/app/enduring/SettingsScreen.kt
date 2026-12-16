package app.enduring

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(
    repository: CalendarRepository,
    calendars: List<SavedCalendar>,
    themeSelection: ThemeSelection,
    selectedCalendarId: String,
    passageTextSize: PassageTextSize?,
    setTheme: (EnduringPalette) -> Unit,
    setPassageTextSize: (PassageTextSize?) -> Unit,
    setCalendar: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)) {
        HorizontalDivider()
        CalendarSettings(repository, calendars, selectedCalendarId, setCalendar)
        HorizontalDivider()
        Column(Modifier.padding(vertical = 6.dp)) {
            Text("Text Size", style = MaterialTheme.typography.bodyLarge)
            PassageSizeControls(passageTextSize, passageTextSize ?: PassageTextSize.of(23), setPassageTextSize)
        }
        HorizontalDivider()
        Text("Theme", Modifier.padding(top = 10.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyLarge)
        Column(
            Modifier.selectableGroup().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeRow("Light", listOf(EnduringPalette.Paper, EnduringPalette.Sage), themeSelection.active, setTheme)
            ThemeRow("Dark", listOf(EnduringPalette.Ink, EnduringPalette.Cobalt), themeSelection.active, setTheme)
            ThemeTile(
                label = EnduringPalette.System.label,
                palettes = listOf(themeSelection.light, themeSelection.dark),
                selected = themeSelection.active == EnduringPalette.System,
                modifier = Modifier.fillMaxWidth(),
            ) { setTheme(EnduringPalette.System) }
        }
        HorizontalDivider()
        AboutSection()
    }
}

@Composable
private fun AboutSection() {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("About", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        val repositoryUrl = "https://github.com/swishyswoosh/enduring"
        val linkStyles = TextLinkStyles(
            style = SpanStyle(
                color = MaterialTheme.colorScheme.primary,
                textDecoration = TextDecoration.Underline,
            ),
        )
        Text(
            buildAnnotatedString {
                withLink(LinkAnnotation.Url(repositoryUrl, linkStyles)) { append("Enduring") }
                append(" · Version ${BuildConfig.VERSION_NAME} · ")
                withLink(LinkAnnotation.Url("$repositoryUrl#privacy", linkStyles)) { append("Privacy") }
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun ThemeRow(
    label: String,
    options: List<EnduringPalette>,
    selected: EnduringPalette,
    select: (EnduringPalette) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                ThemeTile(option.label, listOf(option), option == selected, Modifier.weight(1f)) { select(option) }
            }
        }
    }
}

@Composable
private fun ThemeTile(
    label: String,
    palettes: List<EnduringPalette>,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val colors = MaterialTheme.colorScheme
    Box(modifier.clip(shape).border(if (selected) 2.dp else 1.dp,
        if (selected) colors.primary else colors.outline, shape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick)) {
        if (selected) {
            Icon(Icons.Filled.Check, contentDescription = null, tint = colors.primary,
                modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).size(14.dp))
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = 16.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(.83f).height(36.dp).clip(RoundedCornerShape(7.dp))) {
                palettes.forEach { palette ->
                    PreviewPage(themeColors(palette), Modifier.weight(1f))
                }
            }
            Text(label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun PreviewPage(colors: ColorScheme, modifier: Modifier) {
    Column(modifier.fillMaxHeight().background(colors.surfaceContainer).padding(7.dp),
        verticalArrangement = Arrangement.SpaceEvenly) {
        Box(Modifier.fillMaxWidth(.88f).height(4.dp).background(colors.primary, RoundedCornerShape(3.dp)))
        Box(Modifier.fillMaxWidth().height(2.dp).background(colors.outline, RoundedCornerShape(3.dp)))
        Box(Modifier.fillMaxWidth(.64f).height(2.dp).background(colors.outline, RoundedCornerShape(3.dp)))
    }
}
