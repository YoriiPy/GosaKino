package com.gasan.gosakino.ui

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Liquid Glass на телевизоре — тот же язык, что в iPhone-версии GosaKino:
 * полупрозрачное стекло, ambient розово-фиолетовое свечение под ним,
 * настоящий RenderEffect-блюр на API 31+, specular-блик по верхней кромке,
 * диагональное преломление и градиентная кромка.
 *
 * Честная граница платформы та же: backdrop-blur в чистом Compose нет,
 * RenderEffect размывает собственный слой. Поэтому блюрится ambient-фон
 * один раз на весь экран, а не каждая карточка: на слабой приставке
 * блюр пятидесяти карточек убил бы прокрутку пультом.
 * Стекло карточек/кнопок — градиенты и блики без блюра, фокус добавляет
 * розовое свечение и усиливает стекло.
 */

@Composable
fun AmbientBackground(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Pink.Bg)) {
        Box(
            Modifier.size(900.dp).offset(x = 1050.dp, y = (-420).dp)
                .liquidBlur(160.dp)
                .background(Pink.Accent.copy(alpha = 0.10f), CircleShape)
        )
        Box(
            Modifier.size(820.dp).offset(x = (-380).dp, y = 520.dp)
                .liquidBlur(180.dp)
                .background(Color(0xFF7A4FA3).copy(alpha = 0.07f), CircleShape)
        )
        Box(
            Modifier.size(640.dp).offset(x = 620.dp, y = 760.dp)
                .liquidBlur(160.dp)
                .background(Pink.AccentSoft.copy(alpha = 0.05f), CircleShape)
        )
    }
}

/** Настоящий blur слоя на API 31+; на старых приставках — мягкий градиент как есть. */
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

/** Пружина «как желе» — та же, что на iPhone. */
fun <T> liquidSpring() = spring<T>(
    dampingRatio = Spring.DampingRatioMediumBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

/**
 * Появление элемента (1.1.6): fade + подъём снизу + масштаб 0.94→1
 * пружиной. Карточки, панели, меню — всё входит с движением,
 * а не вспыхивает мгновенно.
 */
@Composable
fun Modifier.appearAnimation(delayMs: Int = 0): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (delayMs > 0) kotlinx.coroutines.delay(delayMs.toLong())
        progress.animateTo(
            1f,
            spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
        )
    }
    val p = progress.value
    return this.graphicsLayer {
        alpha = p.coerceIn(0f, 1f)
        scaleX = 0.94f + 0.06f * p
        scaleY = 0.94f + 0.06f * p
        translationY = (1f - p) * 36f
    }
}

/** Насколько стеклянный элемент: панели и кнопки — FULL, постеры — SUBTLE. */
enum class GlassStyle { NONE, SUBTLE, FULL }

/**
 * Слои стекла поверх содержимого фокусируемого элемента.
 * В фокусе стекло ярче: пульт буквально подсвечивает элемент изнутри,
 * поверх розовой рамки и внешнего свечения Surface.
 */
@Composable
fun BoxScope.GlassLayers(focused: Boolean, style: GlassStyle, shape: Shape) {
    if (style == GlassStyle.NONE) return
    val k = when {
        style == GlassStyle.SUBTLE && focused -> 0.55f
        style == GlassStyle.SUBTLE -> 0.32f
        focused -> 1.25f
        else -> 1f
    }
    // Тело стекла: светлее сверху.
    Box(
        Modifier.matchParentSize().clip(shape).background(
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.26f * k),
                    Color.White.copy(alpha = 0.09f * k),
                    Pink.Accent.copy(alpha = 0.06f * k),
                )
            )
        )
    )
    // Диагональное преломление.
    Box(
        Modifier.matchParentSize().clip(shape).background(
            Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = 0.13f * k),
                    Color.Transparent,
                    Pink.Accent.copy(alpha = 0.10f * k),
                    Color.Transparent,
                )
            )
        )
    )
    // Градиентная кромка: яркая сверху-слева, розовая снизу-справа.
    Box(
        Modifier.matchParentSize().border(
            width = 1.dp,
            brush = Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = 0.90f * k),
                    Color.White.copy(alpha = 0.14f * k),
                    Pink.Accent.copy(alpha = 0.50f * k),
                )
            ),
            shape = shape,
        )
    )
    // Specular-блик по верхней кромке.
    Box(
        Modifier.fillMaxWidth().height(2.dp).padding(horizontal = 22.dp).background(
            Brush.horizontalGradient(
                listOf(
                    Color.Transparent,
                    Color.White.copy(alpha = 0.95f * k),
                    Color.Transparent,
                )
            )
        )
    )
    // Диагональный блик как на iPhone: светлое пятно сверху-слева.
    Box(
        Modifier.size(width = 260.dp, height = 90.dp)
            .offset(x = (-60).dp, y = (-36).dp)
            .liquidBlur(28.dp)
            .background(
                Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.34f * k), Color.Transparent)
                ),
                CircleShape,
            )
    )
}

/**
 * Большая стеклянная панель: навигация, герой-инфо, панели плеера, меню.
 * [glow] — розовое свечение вокруг. Ambient под стеклом блюрится
 * настоящим RenderEffect на API 31+.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(32.dp),
    glow: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .appearAnimation()
            .shadow(
                elevation = if (glow) 30.dp else 18.dp,
                shape = shape,
                ambientColor = if (glow) Pink.Accent else Color.Black,
                spotColor = if (glow) Pink.Accent else Color.Black,
            )
            .clip(shape)
    ) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { scaleX = 1.25f; scaleY = 1.6f }
                .liquidBlur(36.dp)
                .background(
                    Brush.linearGradient(
                        listOf(
                            Pink.Accent.copy(alpha = 0.10f),
                            Color(0xFF7A4FA3).copy(alpha = 0.07f),
                            Color(0xFF0E0B0F).copy(alpha = 0.72f),
                        )
                    )
                )
        )
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.06f),
                        Color.White.copy(alpha = 0.03f),
                    )
                )
            )
        )
        GlassLayers(focused = glow, style = GlassStyle.FULL, shape = shape)
        content()
    }
}
