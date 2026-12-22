package com.codex.admin.feature.authentication.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.codex.admin.feature.authentication.domain.model.PinRules
import kotlin.math.roundToInt

@Composable
fun PinDotsIndicator(
    enteredLength: Int,
    isError: Boolean,
    errorTrigger: Int,
    modifier: Modifier = Modifier,
    pinLength: Int = PinRules.PIN_LENGTH
) {
    val shakeOffset = remember { Animatable(0f) }

    LaunchedEffect(errorTrigger) {
        if (errorTrigger > 0) {
            val offsets = listOf(-18f, 18f, -14f, 14f, -8f, 8f, 0f)
            for (target in offsets) {
                shakeOffset.animateTo(target, animationSpec = tween(durationMillis = 40))
            }
        }
    }

    Row(
        modifier = modifier.offset { IntOffset(shakeOffset.value.roundToInt(), 0) },
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        repeat(pinLength) { index ->
            val filled = index < enteredLength
            val fillColor by animateColorAsState(
                targetValue = when {
                    isError -> MaterialTheme.colorScheme.error
                    filled -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
                animationSpec = tween(durationMillis = 150),
                label = "pinDotFill"
            )
            val borderColor by animateColorAsState(
                targetValue = when {
                    isError -> MaterialTheme.colorScheme.error
                    filled -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.outline
                },
                animationSpec = tween(durationMillis = 150),
                label = "pinDotBorder"
            )
            val scale = remember { Animatable(1f) }
            LaunchedEffect(filled) {
                if (filled) {
                    scale.snapTo(1.25f)
                    scale.animateTo(1f, spring(stiffness = Spring.StiffnessMedium))
                }
            }

            Box(
                modifier = Modifier
                    .size(18.dp)
                    .scale(scale.value)
                    .clip(CircleShape)
                    .background(fillColor)
                    .border(width = 1.5.dp, color = borderColor, shape = CircleShape)
            )
        }
    }
}
