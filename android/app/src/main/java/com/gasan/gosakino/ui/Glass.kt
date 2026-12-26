package com.gasan.gosakino.ui

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Liquid Glass своими руками (без сторонних библиотек).
 *
 * Честная граница платформы: в чистом Compose нет backdrop-blur —
 * RenderEffect размывает только собственный слой, а не то, что под ним.
 * Поэтому делаем максимум возможного:
 *  1) полупрозрачная подложка — контент под стеклом реально просвечивает;
 *  2) под стеклом лежит ambient-слой (розово-фиолетовое свечение),
 *     который на API 31+ размывается настоящим android.graphics.RenderEffect
 *     (createBlurEffect), ниже API 31 — мягкий градиент без блюра (fallback);
 *  3) specular-блик сверху + градиентная кромка (ярче сверху-слева,
 *     розовая снизу-справа) — «толщина» стекла;
 *  4) мягкая тень и розовое свечение у выбранного элемента;
 *  5) spring-анимации нажатия/переключения и haptics.
 */

/**
 * Ambient-фон, который стекло «преломляет»: чёрный + размытые розово-
 * фиолетовые пятна. Без цветного фона Liquid Glass читается серым.
 */
@Composable
fun AmbientBackground(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Pink.Bg)) {
        Box(
            Modifier.size(420.dp).offset(x = 150.dp, y = (-160).dp)
                .liquidBlur(90.dp)
                .background(Pink.Accent.copy(alpha = 0.34f), CircleShape)
        )
        Box(
            Modifier.size(380.dp).offset(x = (-170).dp, y = 420.dp)
                .liquidBlur(100.dp)
                .background(Color(0xFF7A4FA3).copy(alpha = 0.30f), CircleShape)
        )
        Box(
            Modifier.size(300.dp).offset(x = 180.dp, y = 640.dp)
                .liquidBlur(90.dp)
                .background(Pink.AccentSoft.copy(alpha = 0.16f), CircleShape)
        )
    }
}

/** Настоящий blur слоя на API 31+; на старых — без изменений (fallback). */
@Composable
fun Modifier.liquidBlur(radius: Dp = 24.dp): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
    val radiusPx = with(LocalDensity.current) { radius.toPx() }
    return this.graphicsLayer {
        renderEffect = RenderEffect
            .createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
            .asComposeRenderEffect()
    }
}

/** Пружина «как желе»: лёгкий отскок, не вялая. */
fun <T> liquidSpring() = spring<T>(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

/** Лёгкий тик при переключении вкладок/чипов. */
@Composable
fun rememberHapticTick(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) {
        { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    }
}

/** Более ощутимый отклик для важных действий (оценка, «я смотрю»). */
@Composable
fun rememberHapticConfirm(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    return remember(haptics) {
        { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    }
}

/**
 * Стеклянная поверхность: pill-панели, карточки, кнопки.
 * [glow] — розовое свечение вокруг (выбранная вкладка, акцентные блоки).
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    glow: Boolean = false,
    tint: Color = Color.White,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .shadow(
                elevation = if (glow) 22.dp else 14.dp,
                shape = shape,
                ambientColor = if (glow) Pink.Accent else Color.Black,
                spotColor = if (glow) Pink.Accent else Color.Black,
            )
            .clip(shape)
    ) {
        // Ambient-слой под стеклом: свечение, размытое RenderEffect на API 31+.
        // Чуть увеличен, чтобы блюр не «съедал» края.
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { scaleX = 1.25f; scaleY = 1.6f }
                .liquidBlur(28.dp)
                .background(
                    Brush.linearGradient(
                        listOf(
                            Pink.Accent.copy(alpha = 0.30f),
                            Color(0xFF7A4FA3).copy(alpha = 0.22f),
                            Color(0xFF1B1020).copy(alpha = 0.55f),
                        )
                    )
                )
        )
        // Само стекло: полупрозрачное, светлее сверху.
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            tint.copy(alpha = 0.20f),
                            tint.copy(alpha = 0.08f),
                            tint.copy(alpha = 0.04f),
                        )
                    )
                )
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.55f),
                            Color.White.copy(alpha = 0.14f),
                            Pink.Accent.copy(alpha = 0.45f),
                        )
                    ),
                    shape = shape,
                )
        )
        // Диагональный блик преломления через всё стекло.
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.14f),
                            Color.Transparent,
                            Pink.Accent.copy(alpha = 0.10f),
                            Color.Transparent,
                        )
                    )
                )
        )
        // Specular-блик по верхней кромке.
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.5.dp)
                .padding(horizontal = 24.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.75f),
                            Color.Transparent,
                        )
                    )
                )
        )
        content()
    }
}

/** Стеклянная кнопка/чип с spring-сжатием при нажатии и haptic-тиком. */
@Composable
fun GlassClickable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(50),
    glow: Boolean = false,
    haptic: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = liquidSpring(),
        label = "glassPress",
    )
    val tick = rememberHapticTick()
    GlassSurface(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interactionSource = interaction, indication = null) {
                if (haptic) tick()
                onClick()
            },
        shape = shape,
        glow = glow,
        content = content,
    )
}
