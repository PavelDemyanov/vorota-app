package app.vorota.ui

import android.text.format.DateUtils
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vorota.MainViewModel
import app.vorota.OpenStatus
import app.vorota.R
import app.vorota.data.Accent
import app.vorota.data.GateVisuals
import app.vorota.pal.PalGate
import kotlinx.coroutines.delay

@Composable
fun GatesScreen(vm: MainViewModel, onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 28.dp)) {
        Header(vm, onSettings)
        Spacer(Modifier.height(24.dp))
        vm.banner?.let { Banner(it, vm::dismissBanner) }

        val gates = vm.gates
        if (gates.isEmpty()) {
            EmptyState(vm)
        } else {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val gap = 28.dp
                // две-три карточки делят ширину поровну; больше — листаются вбок
                val perScreen = gates.size.coerceAtMost(3)
                val cardWidth: Dp = (maxWidth - gap * (perScreen - 1)) / perScreen
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (gates.size > 3) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    gates.forEach { gate ->
                        GateCard(
                            gate = gate,
                            accent = vm.accentOf(gate),
                            status = vm.status[gate.key] ?: OpenStatus.Idle,
                            lastOpened = vm.lastOpened[gate.key] ?: 0L,
                            onOpen = { vm.open(gate) },
                            modifier = Modifier.width(cardWidth).fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(vm: MainViewModel, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppMark(56)
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            BasicText("Ворота", style = Type.title.copy(fontSize = 30.sp))
            val acc = vm.account
            val who = listOf(acc?.firstName, acc?.lastName).filter { !it.isNullOrBlank() }.joinToString(" ")
            BasicText(
                if (who.isNotBlank()) "$who · PalGate" else "PalGate",
                style = Type.muted,
            )
        }
        RoundIconButton(R.drawable.ic_refresh, onClick = { vm.refresh() }, spinning = vm.refreshing)
        Spacer(Modifier.width(14.dp))
        RoundIconButton(R.drawable.ic_settings, onClick = onSettings)
    }
}

@Composable
private fun Banner(text: String, onClose: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0x33FF6B7A))
            .border(1.dp, Color(0x55FF6B7A), RoundedCornerShape(18.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(R.drawable.ic_warning, 22.dp, Palette.error)
        Spacer(Modifier.width(14.dp))
        BasicText(text, style = Type.body, modifier = Modifier.weight(1f))
        Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            Icon(R.drawable.ic_close, 20.dp, Palette.muted)
        }
    }
}

@Composable
private fun EmptyState(vm: MainViewModel) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (vm.refreshing) {
            Spinner(48.dp, Palette.accent, 4.dp)
            Spacer(Modifier.height(20.dp))
            BasicText("Загружаю ворота…", style = Type.body.copy(color = Palette.muted))
        } else {
            Icon(R.drawable.ic_gate_swing, 72.dp, Palette.faint)
            Spacer(Modifier.height(20.dp))
            BasicText("В аккаунте PalGate пока нет ворот", style = Type.title)
            Spacer(Modifier.height(8.dp))
            BasicText("Если доступ только что выдали — обновите список", style = Type.muted)
            Spacer(Modifier.height(24.dp))
            PillButton("Обновить", onClick = { vm.refresh() }, icon = R.drawable.ic_refresh)
        }
    }
}

@Composable
private fun GateCard(
    gate: PalGate,
    accent: Accent,
    status: OpenStatus,
    lastOpened: Long,
    onOpen: () -> Unit,
    modifier: Modifier,
) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.97f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press",
    )
    val shape = RoundedCornerShape(40.dp)
    val start = Color(accent.start)
    val end = Color(accent.end)
    val done = status is OpenStatus.Done

    Box(
        modifier = modifier
            .scale(scale)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    if (done) listOf(Color(0xFF34D17A), Color(0xFF0F7A45)) else listOf(start, end)
                )
            )
            .border(1.dp, Color(0x33FFFFFF), shape)
            .clickable(interactionSource = interaction, indication = null) {
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                onOpen()
            },
    ) {
        // мягкий блик сверху
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        listOf(Color(0x40FFFFFF), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(160f, 80f),
                        radius = 900f,
                    )
                )
        )
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Chip(GateVisuals.kind(gate).label)
                Spacer(Modifier.weight(1f))
                if (gate.output == 2) Chip("Реле 2")
            }

            Spacer(Modifier.weight(1f))
            OpenDisc(gate, status)
            Spacer(Modifier.height(28.dp))
            BasicText(
                gate.name,
                style = Type.title.copy(fontSize = 34.sp, lineHeight = 40.sp, textAlign = TextAlign.Center, color = Color.White),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // строку адреса держим всегда (пусть пустую), чтобы круги на соседних карточках стояли вровень
            Spacer(Modifier.height(6.dp))
            BasicText(
                gate.address.ifBlank { " " },
                style = Type.muted.copy(color = Color(0xCCFFFFFF), textAlign = TextAlign.Center),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            StatusLine(status, lastOpened)
        }
    }
}

@Composable
private fun Chip(text: String) {
    BasicText(
        text.uppercase(),
        style = Type.label.copy(color = Color(0xE6FFFFFF)),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x2EFFFFFF))
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

/** Большой круг с иконкой ворот: крутилка во время открытия, галочка после. */
@Composable
private fun OpenDisc(gate: PalGate, status: OpenStatus) {
    val pop by animateFloatAsState(
        if (status is OpenStatus.Done) 1.06f else 1f,
        spring(dampingRatio = Spring.DampingRatioHighBouncy, stiffness = Spring.StiffnessLow),
        label = "pop",
    )
    Box(Modifier.size(212.dp).scale(pop), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(212.dp)
                .clip(CircleShape)
                .background(Color(0x29FFFFFF))
                .border(2.dp, Color(0x59FFFFFF), CircleShape)
        )
        Box(Modifier.size(168.dp).clip(CircleShape).background(Color(0x1FFFFFFF)))
        if (status is OpenStatus.Busy) Spinner(212.dp, Color.White, 5.dp)
        AnimatedContent(
            targetState = when (status) {
                is OpenStatus.Done -> R.drawable.ic_check
                is OpenStatus.Failed -> R.drawable.ic_warning
                else -> GateVisuals.icon(gate)
            },
            transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.6f)) togetherWith fadeOut() },
            label = "icon",
        ) { res ->
            Icon(res, 104.dp, Color.White)
        }
    }
}

@Composable
private fun StatusLine(status: OpenStatus, lastOpened: Long) {
    // раз в 30 с пересчитываем «5 минут назад»
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now.longValue = System.currentTimeMillis()
        }
    }
    val (text, color) = when (status) {
        is OpenStatus.Busy -> (if (status.reserve) "Пробую резервный путь…" else "Открываю…") to Color.White
        is OpenStatus.Done ->
            (if (status.reserve) "Открывается · через резервный путь" else "Команда принята — открывается") to Color.White
        is OpenStatus.Failed -> "Ошибка: ${status.message.lowercase()} · нажмите ещё раз" to Color(0xFFFFE1E4)
        OpenStatus.Idle -> (
            when {
                lastOpened <= 0 -> "Нажмите, чтобы открыть"
                now.longValue - lastOpened < 60_000 -> "Открывали только что"
                else -> "Открывали " + DateUtils.getRelativeTimeSpanString(
                    lastOpened, now.longValue, DateUtils.MINUTE_IN_MILLIS,
                ).toString().lowercase()
            }
            ) to Color(0xD9FFFFFF)
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (status is OpenStatus.Failed) Color(0x66000000) else Color(0x26000000))
            .padding(horizontal = 22.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text,
            style = Type.body.copy(color = color, fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
