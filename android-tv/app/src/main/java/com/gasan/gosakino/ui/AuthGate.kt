package com.gasan.gosakino.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
 * Вход на ТВ одним экраном, без прокрутки и скрытых кнопок:
 * слева сразу большой QR через бота, справа регистрация/вход.
 * Чёрный фон, розовый только акцент. Размер рассчитан на ТВ 960x540dp,
 * чтобы поля и кнопки «Продолжить»/«Войти» всегда были видны целиком.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AuthGate(state: TvUiState, vm: TvViewModel) {
    var register by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var qrConfirmCode by remember { mutableStateOf("") }
    var qrSession by remember { mutableIntStateOf(0) }
    val qrCode = remember(qrSession) { generateQrLoginCode() }
    val qrUrl = "https://t.me/VideoSoboyBot?start=gosakino_$qrCode"
    val codeStep = state.pendingLocalCode != null

    Column(
        Modifier.fillMaxSize().background(Color.Black)
            .padding(horizontal = 40.dp, vertical = 20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("GosaKino", color = Pink.Accent, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.width(18.dp))
            Text(
                if (register) "Регистрация" else "Вход",
                color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            // QR сразу, большой, без отдельной кнопки режима.
            Column(
                Modifier.width(320.dp).fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF111111))
                    .border(1.dp, Color(0xFF333333), RoundedCornerShape(20.dp))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val qrBitmap = remember(qrUrl) { runCatching { qrImageBitmap(qrUrl) }.getOrNull() }
                Box(
                    Modifier.size(248.dp).clip(RoundedCornerShape(14.dp))
                        .background(Color.White).padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (qrBitmap != null) {
                        Image(qrBitmap, "QR входа через бота @VideoSoboyBot", Modifier.fillMaxSize())
                    } else {
                        Text(qrUrl, color = Color.Black, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Код: $qrCode", color = Pink.Accent, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text(
                    "Сканируй телефоном или скинь QR боту @VideoSoboyBot, нажми Start",
                    color = Pink.Muted, fontSize = 14.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(8.dp))
                AuthField("Код от бота", qrConfirmCode) { qrConfirmCode = it }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvButton("Подтвердить QR", onClick = { vm.confirmQrLogin(qrCode, qrConfirmCode) })
                    TvButton("Новый QR", onClick = { qrSession++; qrConfirmCode = ""; vm.clearAuthError() })
                }
            }

            // Регистрация / вход: поля компактные, кнопки всегда на экране.
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF111111))
                    .border(1.dp, Color(0xFF333333), RoundedCornerShape(20.dp))
                    .padding(horizontal = 24.dp, vertical = 18.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvChip("Регистрация", selected = register, onClick = { register = true; vm.clearAuthError() })
                    TvChip("Вход", selected = !register, onClick = { register = false; vm.clearAuthError() })
                }
                Spacer(Modifier.height(14.dp))
                if (codeStep) {
                    Text(
                        "Сервер почты не настроен, код для владельца: ${state.pendingLocalCode}",
                        color = Pink.AccentSoft, fontSize = 16.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    AuthField("Код, 6 цифр", code) { code = it }
                } else {
                    if (register) {
                        AuthField("Имя", name) { name = it }
                        Spacer(Modifier.height(10.dp))
                    }
                    AuthField("Почта", email) { email = it }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Пароль") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = authColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                state.authError?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = Pink.Error, fontSize = 15.sp, maxLines = 2)
                }
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    TvButton(
                        label = if (codeStep) "Подтвердить код" else "Продолжить",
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
                        label = "Войти",
                        onClick = {
                            if (register && !codeStep) {
                                register = false
                                vm.clearAuthError()
                            } else if (!codeStep) {
                                vm.login(email, password)
                            }
                        },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Первый аккаунт — владелец, остальные зрители.",
                    color = Pink.Muted, fontSize = 13.sp,
                )
            }
        }
    }
}

private fun generateQrLoginCode(): String {
    val alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    return buildString { repeat(6) { append(alphabet[Random.nextInt(alphabet.length)]) } }
}

private fun qrImageBitmap(content: String, sizePx: Int = 512): ImageBitmap {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) for (x in 0 until sizePx) {
        pixels[y * sizePx + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    return bitmap.asImageBitmap()
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun AuthField(label: String, value: String, widthDp: Int = 0, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        colors = authColors(),
        modifier = if (widthDp > 0) Modifier.width(widthDp.dp) else Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun authColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Pink.Text,
    unfocusedTextColor = Pink.Text,
    focusedContainerColor = Color(0xFF1A1A1A),
    unfocusedContainerColor = Color(0xFF1A1A1A),
    focusedBorderColor = Pink.Accent,
    unfocusedBorderColor = Color(0xFF444444),
    focusedLabelColor = Pink.AccentSoft,
    unfocusedLabelColor = Pink.Muted,
    cursorColor = Pink.Accent,
)
