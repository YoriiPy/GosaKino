package com.gasan.gosakino.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlin.random.Random

/**
 * Регистрация и вход на ТВ: имя, почта, пароль, код подтверждения,
 * а также вход по QR через бота @VideoSoboyBot (без печати почты пультом).
 * Чёрный фон, розовый акцент, стеклянная карточка с бликами.
 * Клавиатура телевизора открывается по OK на поле.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AuthGate(state: TvUiState, vm: TvViewModel) {
    var register by remember { mutableStateOf(true) }
    var qrMode by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var qrConfirmCode by remember { mutableStateOf("") }
    // Новый код по кнопке: сессия меняется — код и QR перегенерируются.
    var qrSession by remember { mutableIntStateOf(0) }
    val qrCode = remember(qrSession) { generateQrLoginCode() }
    val qrUrl = "https://t.me/VideoSoboyBot?start=gosakino_$qrCode"
    val codeStep = state.pendingLocalCode != null

    Column(
        Modifier.fillMaxSize().padding(horizontal = 96.dp, vertical = 48.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("GosaKino", color = Pink.Accent, style = MaterialTheme.typography.displayMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            when {
                qrMode -> "Вход по QR через бота"
                register -> "Создай аккаунт"
                else -> "Войди в аккаунт"
            },
            style = MaterialTheme.typography.headlineLarge,
        )
        Spacer(Modifier.height(28.dp))
        GlassSurface(
            modifier = Modifier.width(if (qrMode) 1180.dp else 760.dp),
            shape = RoundedCornerShape(32.dp),
            glow = true,
        ) {
            Column(Modifier.padding(horizontal = 40.dp, vertical = 32.dp)) {
                if (qrMode) {
                    QrLoginContent(
                        qrCode = qrCode,
                        qrUrl = qrUrl,
                        confirmCode = qrConfirmCode,
                        onConfirmCodeChange = { qrConfirmCode = it },
                    )
                } else {
                    if (register && !codeStep) {
                        AuthField("Имя", name) { name = it }
                        Spacer(Modifier.height(16.dp))
                    }
                    if (!codeStep) {
                        AuthField("Почта", email) { email = it }
                        Spacer(Modifier.height(16.dp))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Пароль") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            colors = authColors(),
                            modifier = Modifier.width(680.dp),
                        )
                    } else {
                        Text(
                            "Сервер почты не настроен, код для владельца: " +
                                state.pendingLocalCode,
                            color = Pink.AccentSoft,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Spacer(Modifier.height(16.dp))
                        AuthField("Код, 6 цифр", code) { code = it }
                    }
                }
                state.authError?.let {
                    Spacer(Modifier.height(14.dp))
                    Text(it, color = Pink.Error, style = MaterialTheme.typography.bodyLarge)
                }
                Spacer(Modifier.height(26.dp))
                if (qrMode) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TvButton(
                            label = "Подтвердить",
                            primary = true,
                            autofocus = true,
                            onClick = { vm.confirmQrLogin(qrCode, qrConfirmCode) },
                        )
                        TvButton(
                            label = "Новый код",
                            onClick = {
                                qrSession++
                                qrConfirmCode = ""
                                vm.clearAuthError()
                            },
                        )
                        TvButton(
                            label = "Обычный вход",
                            onClick = {
                                qrMode = false
                                vm.clearAuthError()
                            },
                        )
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TvButton(
                            label = when {
                                codeStep -> "Подтвердить код"
                                register -> "Зарегистрироваться"
                                else -> "Войти"
                            },
                            primary = true,
                            autofocus = true,
                            onClick = {
                                when {
                                    codeStep -> vm.verifyCode(code)
                                    register -> vm.register(name, email, password)
                                    else -> vm.login(email, password)
                                }
                            },
                        )
                        TvButton(
                            label = if (register) "Уже есть аккаунт" else "Нет аккаунта",
                            onClick = { register = !register },
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    TvButton(
                        label = "Вход по QR через бота",
                        onClick = {
                            qrMode = true
                            vm.clearAuthError()
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "Первый аккаунт — владелец, остальные зрители. " +
                "Прогресс у каждого свой.",
            color = Pink.Muted, style = MaterialTheme.typography.bodyLarge,
        )
    }
}

/** QR слева, код и подсказка справа: сканировать с дивана удобнее, чем печатать. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun QrLoginContent(
    qrCode: String,
    qrUrl: String,
    confirmCode: String,
    onConfirmCodeChange: (String) -> Unit,
) {
    val qrBitmap = remember(qrUrl) { runCatching { qrImageBitmap(qrUrl) }.getOrNull() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(300.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.White)
                .padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (qrBitmap != null) {
                Image(
                    bitmap = qrBitmap,
                    contentDescription = "QR-код входа через бота @VideoSoboyBot",
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // ZXing не смог — честно показываем ссылку текстом.
                Text(qrUrl, color = Color.Black, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.width(40.dp))
        Column(Modifier.width(700.dp)) {
            Text(
                "Код: $qrCode",
                color = Pink.Accent,
                fontSize = 44.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                "Отсканируй QR телефоном или скинь этот QR боту @VideoSoboyBot, " +
                    "нажми Start — бот синхронизирует вход и пришлёт код подтверждения. " +
                    "Введи его ниже и нажми «Подтвердить».",
                color = Pink.Muted,
                style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                qrUrl,
                color = Pink.AccentSoft,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.height(22.dp))
            AuthField(
                label = "Код подтверждения от бота",
                value = confirmCode,
                widthDp = 560,
                onChange = onConfirmCodeChange,
            )
        }
    }
}

/** 6 символов без похожих друг на друга (0/O, 1/I/L): код читают с экрана ТВ. */
private fun generateQrLoginCode(): String {
    val alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    return buildString {
        repeat(6) { append(alphabet[Random.nextInt(alphabet.length)]) }
    }
}

/** QR через ZXing в Bitmap: чёрные модули на белом, тихая зона — белый фон коробки. */
private fun qrImageBitmap(content: String, sizePx: Int = 512): ImageBitmap {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        for (x in 0 until sizePx) {
            pixels[y * sizePx + x] =
                if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
    }
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    return bitmap.asImageBitmap()
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun AuthField(
    label: String,
    value: String,
    widthDp: Int = 680,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        colors = authColors(),
        modifier = Modifier.width(widthDp.dp),
    )
}

@Composable
internal fun authColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Pink.Text,
    unfocusedTextColor = Pink.Text,
    focusedBorderColor = Pink.Accent,
    unfocusedBorderColor = Pink.Outline,
    focusedLabelColor = Pink.AccentSoft,
    unfocusedLabelColor = Pink.Muted,
    cursorColor = Pink.Accent,
)
