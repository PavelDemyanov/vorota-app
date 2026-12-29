package app.vorota.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vorota.MainViewModel
import app.vorota.R

/** Экран привязки: слева — что сделать на телефоне, справа — QR-код от сервера PalGate. */
@Composable
fun LinkScreen(vm: MainViewModel) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 64.dp, vertical = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 56.dp)) {
            AppMark(64)
            Spacer(Modifier.height(28.dp))
            BasicText("Привязка к PalGate", style = Type.display)
            Spacer(Modifier.height(12.dp))
            BasicText(
                "Ворота будут открываться от вашего аккаунта PalGate. Пароли и SMS-коды не нужны — " +
                    "нужен только телефон, на котором PalGate уже работает.",
                style = Type.muted.copy(fontSize = 18.sp, lineHeight = 26.sp),
            )
            Spacer(Modifier.height(36.dp))
            Step(1, "На телефоне откройте PalGate и в меню выберите «Дублировать приложение»")
            Step(2, "Нажмите «Привязать устройство» и наведите камеру на QR-код справа")
            Step(3, "Подождите пару секунд — приложение само подхватит привязку")
            Spacer(Modifier.height(20.dp))
            BasicText(
                "Привязанных устройств может быть не больше двух. Если оба места заняты, отвяжите лишнее там же, в PalGate.",
                style = Type.muted.copy(color = Palette.faint, fontSize = 15.sp),
            )
            Spacer(Modifier.height(28.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val msg = vm.linkMessage
                if (vm.linking) {
                    Spinner(22.dp, Palette.accent)
                    Spacer(Modifier.width(14.dp))
                    BasicText("Привязано! Загружаю ворота…", style = Type.body.copy(color = Palette.text))
                } else if (msg == null) {
                    Spinner(22.dp, Palette.accent)
                    Spacer(Modifier.width(14.dp))
                    BasicText(
                        if (vm.qr == null) "Загружаю QR-код…" else "Ждём сканирования…",
                        style = Type.body.copy(color = Palette.muted),
                    )
                } else {
                    Icon(R.drawable.ic_warning, 22.dp, Palette.error)
                    Spacer(Modifier.width(14.dp))
                    BasicText(msg, style = Type.body.copy(color = Palette.error))
                }
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(440.dp)
                    .clip(RoundedCornerShape(36.dp))
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = vm.qr
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "QR-код для привязки",
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.size(392.dp),
                    )
                } else if (vm.linkMessage != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(R.drawable.ic_warning, 64.dp, Color(0xFFB8BFD6))
                        Spacer(Modifier.height(16.dp))
                        BasicText(
                            "QR-код не загрузился",
                            style = Type.body.copy(color = Color(0xFF6B7391)),
                        )
                    }
                } else {
                    Spinner(48.dp, Color(0xFF2747C9), 4.dp)
                }
            }
            Spacer(Modifier.height(20.dp))
            PillButton(
                text = "Новый QR-код",
                onClick = { vm.startLinking(fresh = true) },
                icon = R.drawable.ic_refresh,
                filled = false,
            )
        }
    }
}

@Composable
private fun Step(n: Int, text: String) {
    Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Palette.surfaceHi),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                "$n",
                style = Type.button.copy(color = Palette.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
            )
        }
        Spacer(Modifier.width(18.dp))
        BasicText(text, style = Type.body, modifier = Modifier.widthIn(max = 620.dp))
    }
}

/** Значок приложения: градиентная плитка со шлагбаумом. */
@Composable
fun AppMark(sizeDp: Int) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape((sizeDp * 0.3f).dp))
            .background(Brush.linearGradient(listOf(Color(0xFFFF6B6B), Color(0xFF6633D6)))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(R.drawable.ic_gate_barrier, (sizeDp * 0.62f).dp, Color.White)
    }
}

