package com.gasan.gosakino.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Glow
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.launch

/**
 * Единый фокус GosaKino TV — сердце управления с пульта.
 * Сфокусированный элемент: увеличивается, получает розовую рамку 3dp
 * и розовое свечение (Glow, API 28+; на старых приставках — рамка+масштаб).
 * D-pad и OK обрабатывает сам Compose for TV, мышь/тач не нужны вообще.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvFocusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    containerColor: Color = Pink.Surface,
    focusedContainerColor: Color = Pink.Surface2,
    contentColor: Color = Pink.Text,
    focusedScale: Float = 1.06f,
    autofocus: Boolean = false,
    onFocused: (() -> Unit)? = null,
    onFocusState: ((Boolean) -> Unit)? = null,
    glass: GlassStyle = GlassStyle.FULL,
    glassOverContent: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Видимая анимация фокуса и нажатия OK поверх масштаба Surface:
    // фокус — пружинный рост, OK — короткое сжатие до 0.93.
    val focusScale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.93f
            focused -> 1.035f
            else -> 1f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "tvFocusableScale",
    )
    val requester = remember { FocusRequester() }
    if (autofocus) {
        LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
    }
    Surface(
        onClick = {
            scope.launch {
                pressed = true
                kotlinx.coroutines.delay(130)
                pressed = false
            }
            onClick()
        },
        modifier = modifier
            .graphicsLayer { scaleX = focusScale; scaleY = focusScale }
            .then(if (autofocus) Modifier.focusRequester(requester) else Modifier)
            .onFocusChanged { state ->
                focused = state.isFocused
                onFocusState?.invoke(state.isFocused)
                if (state.isFocused) onFocused?.invoke()
            },
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = containerColor,
            contentColor = contentColor,
            focusedContainerColor = focusedContainerColor,
            focusedContentColor = contentColor,
            pressedContainerColor = focusedContainerColor,
            pressedContentColor = contentColor,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)), shape = shape),
            focusedBorder = Border(BorderStroke(3.dp, Pink.Accent), shape = shape),
            pressedBorder = Border(BorderStroke(3.dp, Pink.AccentSoft), shape = shape),
        ),
        glow = ClickableSurfaceDefaults.glow(
            focusedGlow = Glow(elevationColor = Pink.Accent.copy(alpha = 0.55f), elevation = 28.dp),
            pressedGlow = Glow(elevationColor = Pink.Accent.copy(alpha = 0.75f), elevation = 32.dp),
        ),
        content = {
            // Постер — под стеклом (блик поверх картинки), текст кнопок —
            // поверх стекла, чтобы читался с дивана.
            if (glassOverContent) {
                content()
                GlassLayers(focused = focused, style = glass, shape = shape)
            } else {
                GlassLayers(focused = focused, style = glass, shape = shape)
                content()
            }
        },
    )
}

/** Главная розовая кнопка («Смотреть») и её стеклянный вариант. */
@Composable
fun TvButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    autofocus: Boolean = false,
    onFocused: (() -> Unit)? = null,
) {
    TvFocusable(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(50),
        containerColor = if (primary) Pink.Accent.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.08f),
        focusedContainerColor = if (primary) Pink.AccentSoft.copy(alpha = 0.95f) else Pink.Accent.copy(alpha = 0.22f),
        contentColor = if (primary) Pink.OnAccent else Pink.Text,
        focusedScale = 1.05f,
        autofocus = autofocus,
        onFocused = onFocused,
    ) {
        Row(
            Modifier.padding(horizontal = 28.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
            }
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Чип-фильтр: выбранный — розовый, фокус — рамка и свечение поверх. */
@Composable
fun TvChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    autofocus: Boolean = false,
) {
    TvFocusable(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(50),
        containerColor = if (selected) Pink.Accent.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.07f),
        focusedContainerColor = if (selected) Pink.AccentSoft.copy(alpha = 0.95f) else Pink.Accent.copy(alpha = 0.22f),
        contentColor = if (selected) Pink.OnAccent else Pink.Text,
        focusedScale = 1.08f,
        autofocus = autofocus,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
        )
    }
}

/** Круглая кнопка-иконка плеера и действий тайтла. */
@Composable
fun TvIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    size: Int = 64,
    autofocus: Boolean = false,
) {
    TvFocusable(
        onClick = onClick,
        modifier = modifier.size(size.dp),
        shape = CircleShape,
        containerColor = if (primary) Pink.Accent.copy(alpha = 0.88f) else Color.Black.copy(alpha = 0.45f),
        focusedContainerColor = if (primary) Pink.AccentSoft else Pink.Surface2,
        contentColor = if (primary) Pink.OnAccent else Pink.Text,
        focusedScale = 1.12f,
        autofocus = autofocus,
    ) {
        Icon(
            icon,
            contentDescription = description,
            modifier = Modifier
                .align(Alignment.Center)
                .size((size * 0.45f).dp),
        )
    }
}

/** Заголовок раздела с розовой чертой (как на телефоне, только крупнее). */
@Composable
fun TvSectionTitle(title: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(
            Modifier
                .size(width = 5.dp, height = 26.dp)
                .padding(0.dp)
        ) {
            androidx.compose.foundation.Canvas(Modifier.size(width = 5.dp, height = 26.dp)) {
                drawRoundRect(color = Pink.Accent, cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f, 3f))
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontSize = 24.sp)
    }
}

val TvSafePadding = PaddingValues(horizontal = 48.dp)
