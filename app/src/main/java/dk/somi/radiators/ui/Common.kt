package dk.somi.radiators.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.interaction.MutableInteractionSource
import dk.somi.radiators.data.Target
import kotlin.math.roundToInt

private const val OFF = 4.5f
private const val MAX = 25f

/** 5 to 25 °C in half degrees; the far left is off. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemperatureSlider(
    label: String,
    target: Target,
    onChange: (Target) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onDone: () -> Unit = {},
) {
    val color = if (enabled) heatColor(target.celsius) else MaterialTheme.colorScheme.outlineVariant
    val colors = SliderDefaults.colors(
        thumbColor = color, activeTrackColor = color, inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
        disabledThumbColor = color, disabledActiveTrackColor = color,
        disabledInactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
    )
    val interaction = remember { MutableInteractionSource() }
    Slider(
        value = target.celsius?.toFloat()?.coerceIn(5f, MAX) ?: OFF,
        onValueChange = { raw ->
            val half = (raw * 2).roundToInt() / 2.0
            val next = Target(if (half < 5.0) null else half)
            if (next != target) onChange(next)
        },
        onValueChangeFinished = onDone,
        valueRange = OFF..MAX,
        enabled = enabled,
        colors = colors,
        interactionSource = interaction,
        thumb = { SliderDefaults.Thumb(interaction, colors = colors, enabled = enabled, thumbSize = DpSize(5.dp, 28.dp)) },
        track = {
            SliderDefaults.Track(
                it, Modifier.height(10.dp), enabled = enabled, colors = colors,
                drawStopIndicator = null, thumbTrackGapSize = 4.dp,
            )
        },
        modifier = Modifier.height(40.dp).then(modifier).semantics {
            contentDescription = label
            stateDescription = degrees(target.celsius)
        },
    )
}

@Composable
fun AppIcon(@DrawableRes id: Int, description: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(painterResource(id), description, modifier.size(22.dp), tint)

@Composable
fun AppIconButton(
    @DrawableRes id: Int,
    description: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) = IconButton(onClick, Modifier.width(38.dp).height(40.dp).then(modifier), enabled) {
    AppIcon(id, description, tint = if (enabled) tint else tint.copy(alpha = 0.35f))
}
