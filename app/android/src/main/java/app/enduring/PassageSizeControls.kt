package app.enduring

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun PassageSizeControls(
    selected: PassageTextSize?,
    effective: PassageTextSize,
    setSize: (PassageTextSize?) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        PassageSizeButton("−", "Decrease text size", effective.fontSize > PassageTextSize.MIN, compact) {
            setSize(effective.adjustBy(-1))
        }
        Box(Modifier.widthIn(min = if (compact) 30.dp else 44.dp), contentAlignment = Alignment.Center) {
            val size = effective.fontSize
            Text(
                size.toString(),
                Modifier.clearAndSetSemantics {
                    contentDescription = "Text size $size"
                    liveRegion = LiveRegionMode.Polite
                },
                style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
            )
        }
        PassageSizeButton("+", "Increase text size", effective.fontSize < PassageTextSize.MAX, compact) {
            setSize(effective.adjustBy(1))
        }
        FilterChip(
            selected = selected == null,
            onClick = { setSize(null) },
            label = {
                if (compact) Text("Auto", style = MaterialTheme.typography.labelSmall)
                else Text("Auto")
            },
            modifier = Modifier.padding(start = if (compact) 4.dp else 8.dp),
        )
    }
}

@Composable
private fun PassageSizeButton(
    symbol: String,
    description: String,
    enabled: Boolean,
    compact: Boolean,
    step: () -> Unit,
) {
    val currentStep by rememberUpdatedState(step)
    val outline = IconButtonDefaults.outlinedIconButtonBorder(enabled)
    OutlinedIconButton(
        onClick = step,
        enabled = enabled,
        border = outline.takeUnless { compact },
        modifier = Modifier.semantics { contentDescription = description }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                coroutineScope {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            waitForUpOrCancellation(PointerEventPass.Initial)
                            true
                        } ?: false
                        if (!released) {
                            val repeat = launch {
                                while (isActive) {
                                    currentStep()
                                    delay(100)
                                }
                            }
                            try {
                                // Consume the release so a hold cannot also trigger a click.
                                waitForUpOrCancellation(PointerEventPass.Initial)?.consume()
                            } finally {
                                repeat.cancel()
                            }
                        }
                    }
                }
            },
    ) {
        if (compact) {
            Box(Modifier.size(30.dp).border(outline, CircleShape), contentAlignment = Alignment.Center) {
                Text(symbol, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            Text(symbol, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
        }
    }
}
