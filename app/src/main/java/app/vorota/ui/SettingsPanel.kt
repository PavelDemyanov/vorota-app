package app.vorota.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.vorota.data.GateKind
import app.vorota.data.GateVisuals
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vorota.MainViewModel
import app.vorota.R
import app.vorota.floating.Floating
import app.vorota.pal.PalGate
import app.vorota.widget.GateWidget
import kotlinx.coroutines.delay

/** Панель настроек справа: названия и значки ворот, кнопки виджета, аккаунт. */
@Composable
fun SettingsPanel(vm: MainViewModel, onClose: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Column(
            Modifier
                .width(560.dp)
                .fillMaxHeight()
                .background(Palette.surface)
                .clickable(remember { MutableInteractionSource() }, indication = null) {} // не закрывать по тапу внутри
                .padding(horizontal = 36.dp, vertical = 28.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText("Настройки", style = Type.title, modifier = Modifier.weight(1f))
                RoundIconButton(R.drawable.ic_close, onClick = onClose)
            }
            Spacer(Modifier.height(28.dp))

            if (vm.gates.isNotEmpty()) {
                SectionLabel("ВОРОТА")
                BasicText("Название и значок — только в этом приложении, в PalGate ничего не меняется", style = Type.muted)
                Spacer(Modifier.height(16.dp))
                vm.gates.forEach { g ->
                    GateEditor(vm, g)
                    Spacer(Modifier.height(14.dp))
                }
                Spacer(Modifier.height(22.dp))
            }

            SectionLabel("ВИДЖЕТ НА РАБОЧЕМ СТОЛЕ")
            BasicText("Какие ворота открывает каждая кнопка", style = Type.muted)
            Spacer(Modifier.height(16.dp))
            SlotPicker("Левая кнопка", vm.gates, vm.widgetLeft) { vm.setWidgetGate(0, it) }
            Spacer(Modifier.height(14.dp))
            SlotPicker("Правая кнопка", vm.gates, vm.widgetRight) { vm.setWidgetGate(1, it) }
            Spacer(Modifier.height(18.dp))
            BasicText("Размер", style = Type.body.copy(fontSize = 16.sp, color = Palette.muted))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                SizeOption(
                    title = "Обычный",
                    note = "4×1, с подписями",
                    selected = !vm.widgetCompact,
                    onClick = { vm.chooseWidgetSize(false) },
                    modifier = Modifier.weight(1f),
                ) { WidgetPreview(vm, compact = false) }
                SizeOption(
                    title = "Компактный",
                    note = "2×1, только значки",
                    selected = vm.widgetCompact,
                    onClick = { vm.chooseWidgetSize(true) },
                    modifier = Modifier.weight(1f),
                ) { WidgetPreview(vm, compact = true) }
            }
            Spacer(Modifier.height(20.dp))
            val context = LocalContext.current
            var pinHint by remember { mutableStateOf<String?>(null) }
            PillButton(
                if (vm.widgetCompact) "Добавить компактный виджет" else "Добавить виджет на рабочий стол",
                onClick = {
                    pinHint = if (GateWidget.requestPin(context, vm.widgetCompact))
                        "Подтвердите добавление в окне рабочего стола. Ненужный виджет уберите долгим нажатием."
                    else
                        "Добавьте вручную: долгое нажатие на рабочем столе → Виджеты → «Ворота»"
                },
                icon = R.drawable.ic_widgets,
                modifier = Modifier.fillMaxWidth(),
            )
            pinHint?.let {
                Spacer(Modifier.height(10.dp))
                BasicText(it, style = Type.muted.copy(fontSize = 15.sp))
            }
            Spacer(Modifier.height(8.dp))
            BasicText(
                "Уже стоящий виджет можно сузить или растянуть: долгое нажатие на нём и потянуть за край — он сам перестроится.",
                style = Type.muted.copy(fontSize = 14.sp, color = Palette.faint),
            )

            Spacer(Modifier.height(36.dp))
            SectionLabel("КНОПКИ ПОВЕРХ ВСЕХ ОКОН")
            Row(
                Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, indication = null) {
                    val on = !vm.floatOn
                    vm.chooseFloating(on)
                    if (on && !vm.floatAllowed) runCatching { context.startActivity(Floating.permissionIntent(context)) } // на боксе такого экрана может не быть
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText("Показывать две кнопки ворот", style = Type.body, modifier = Modifier.weight(1f))
                Toggle(vm.floatOn)
            }
            Spacer(Modifier.height(6.dp))
            BasicText(
                if (vm.floatOn && !vm.floatAllowed) "Разрешите «Ворота» в системном списке «Поверх других приложений»"
                else "Видны и поверх приложения Tesla. Блок можно передвинуть пальцем; короткое нажатие открывает ворота.",
                style = Type.muted.copy(fontSize = 15.sp, color = if (vm.floatOn && !vm.floatAllowed) Palette.error else Palette.muted),
            )

            Spacer(Modifier.height(36.dp))
            SectionLabel("АККАУНТ PALGATE")
            val acc = vm.account
            if (acc != null) {
                val who = listOf(acc.firstName, acc.lastName).filter { it.isNotBlank() }.joinToString(" ")
                if (who.isNotBlank()) BasicText(who, style = Type.body)
                BasicText(maskPhone(acc.phone), style = Type.muted)
                BasicText(
                    when (acc.tokenType) {
                        1 -> "Связанное устройство, место 1"
                        2 -> "Связанное устройство, место 2"
                        else -> "Основное устройство"
                    },
                    style = Type.muted,
                )
            }
            Spacer(Modifier.height(16.dp))
            var confirm by remember { mutableStateOf(false) }
            LaunchedEffect(confirm) {
                if (confirm) {
                    delay(5_000)
                    confirm = false
                }
            }
            PillButton(
                if (confirm) "Точно отвязать? Нажмите ещё раз" else "Отвязать это устройство",
                onClick = {
                    if (confirm) {
                        onClose()
                        vm.unlink()
                    } else confirm = true
                },
                icon = R.drawable.ic_link,
                filled = confirm,
                color = Palette.error,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            BasicText(
                "Приложение забудет привязку. Место в PalGate освободите на телефоне: «Дублировать приложение» → отвязать.",
                style = Type.muted.copy(fontSize = 14.sp, color = Palette.faint),
            )

            Spacer(Modifier.height(36.dp))
            val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "" }
            BasicText("Ворота $version", style = Type.muted.copy(fontSize = 13.sp, color = Palette.faint))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    BasicText(text, style = Type.label)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Toggle(on: Boolean) {
    Box(
        Modifier.size(58.dp, 34.dp).clip(CircleShape).background(if (on) Palette.accent else Palette.surfaceHi)
            .border(1.dp, if (on) Color.Transparent else Palette.stroke, CircleShape).padding(4.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(if (on) Color.White else Palette.muted))
    }
}

@Composable
private fun SlotPicker(title: String, gates: List<PalGate>, selected: String?, onPick: (PalGate) -> Unit) {
    BasicText(title, style = Type.body.copy(fontSize = 16.sp, color = Palette.muted))
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        gates.forEach { g ->
            val on = g.key == selected
            val shape = RoundedCornerShape(16.dp)
            Row(
                Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(if (on) Palette.accent.copy(alpha = 0.22f) else Palette.surfaceHi)
                    .border(if (on) 2.dp else 1.dp, if (on) Palette.accent else Palette.stroke, shape)
                    .clickable { onPick(g) }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(GateVisuals.icon(g), 22.dp, if (on) Palette.text else Palette.muted)
                Spacer(Modifier.width(10.dp))
                BasicText(
                    g.name,
                    style = Type.body.copy(fontSize = 16.sp, color = if (on) Palette.text else Palette.muted),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (on) Box(Modifier.size(22.dp).clip(CircleShape).background(Palette.accent), contentAlignment = Alignment.Center) {
                    Icon(R.drawable.ic_check, 16.dp, Color.White)
                }
            }
        }
    }
}

/** Вариант размера виджета с маленьким превью. */
@Composable
private fun SizeOption(
    title: String,
    note: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (selected) Palette.accent.copy(alpha = 0.22f) else Palette.surfaceHi)
            .border(if (selected) 2.dp else 1.dp, if (selected) Palette.accent else Palette.stroke, shape)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.CenterStart) { preview() }
        Spacer(Modifier.height(10.dp))
        BasicText(title, style = Type.body.copy(fontSize = 16.sp, color = if (selected) Palette.text else Palette.muted))
        BasicText(note, style = Type.muted.copy(fontSize = 13.sp, color = Palette.faint))
    }
}

/** Набросок виджета в масштабе: обычный — две плашки с подписью, компактный — два круга. */
@Composable
private fun WidgetPreview(vm: MainViewModel, compact: Boolean) {
    val slots = listOf(vm.widgetLeft, vm.widgetRight).map { key -> vm.gates.firstOrNull { it.key == key } }
    Row(
        Modifier
            .then(if (compact) Modifier.width(104.dp) else Modifier.fillMaxWidth())
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xD90B1020))
            .padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        slots.forEach { g ->
            val accent = g?.let { vm.accentOf(it) } ?: app.vorota.data.Accent.VIOLET
            val brush = Brush.linearGradient(listOf(Color(accent.start), Color(accent.end)))
            val icon = g?.let { GateVisuals.icon(it) } ?: R.drawable.ic_gate_swing
            if (compact) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(38.dp).clip(CircleShape).background(brush), contentAlignment = Alignment.Center) {
                        Icon(icon, 20.dp, Color.White)
                    }
                }
            } else {
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(brush).padding(horizontal = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, 18.dp, Color.White)
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Box(Modifier.width(36.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xE6FFFFFF)))
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.width(22.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x99FFFFFF)))
                    }
                }
            }
        }
    }
}

/** Карточка одних ворот: своё название и тип (значок). */
@Composable
private fun GateEditor(vm: MainViewModel, gate: PalGate) {
    val kind = GateVisuals.kind(gate)
    val accent = vm.accentOf(gate)
    val focus = LocalFocusManager.current
    var text by remember(gate.key) { mutableStateOf(gate.name) }
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Palette.surfaceHi)
            .border(1.dp, Palette.stroke, shape)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(listOf(Color(accent.start), Color(accent.end)))),
                contentAlignment = Alignment.Center,
            ) { Icon(kind.icon, 26.dp, Color.White) }
            Spacer(Modifier.width(14.dp))
            BasicTextField(
                value = text,
                onValueChange = {
                    text = it.take(40)
                    vm.renameGate(gate, text)
                },
                singleLine = true,
                textStyle = Type.body.copy(fontSize = 19.sp, color = Palette.text),
                cursorBrush = SolidColor(Palette.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.weight(1f),
                decorationBox = { field ->
                    Column {
                        Box(Modifier.padding(vertical = 6.dp)) {
                            if (text.isEmpty()) {
                                BasicText(gate.palName, style = Type.body.copy(fontSize = 19.sp, color = Palette.faint))
                            }
                            field()
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.stroke))
                    }
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                "В PalGate: ${gate.palName}",
                style = Type.muted.copy(fontSize = 14.sp, color = Palette.faint),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (gate.name != gate.palName) {
                BasicText(
                    "Вернуть",
                    style = Type.muted.copy(fontSize = 14.sp, color = Palette.accent),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            text = gate.palName
                            vm.renameGate(gate, "")
                            focus.clearFocus()
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GateKind.choices.forEach { k ->
                val on = k == kind
                val chip = RoundedCornerShape(14.dp)
                Column(
                    Modifier
                        .weight(1f)
                        .clip(chip)
                        .background(if (on) Palette.accent.copy(alpha = 0.22f) else Color.Transparent)
                        .border(if (on) 2.dp else 1.dp, if (on) Palette.accent else Palette.stroke, chip)
                        .clickable { vm.setGateKind(gate, k) }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(k.icon, 24.dp, if (on) Palette.text else Palette.muted)
                    Spacer(Modifier.height(6.dp))
                    BasicText(
                        k.short,
                        style = Type.muted.copy(fontSize = 12.sp, color = if (on) Palette.text else Palette.muted),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun maskPhone(phone: Long): String {
    val s = phone.toString()
    if (s.length < 11) return "•••" + s.takeLast(2)
    // +7 916 •••-••-67
    return "+" + s.dropLast(10) + " " + s.substring(s.length - 10, s.length - 7) + " •••-••-" + s.takeLast(2)
}
