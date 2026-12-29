package app.vorota.data

import app.vorota.R
import app.vorota.pal.PalGate

/** Цветовой акцент карточки и кнопки виджета. */
enum class Accent(val start: Long, val end: Long, val glow: Long, val widgetBg: Int, val widgetCircle: Int) {
    RED(0xFFFF6B6B, 0xFFC81E4B, 0xFFFF5A5F, R.drawable.widget_btn_red, R.drawable.widget_circle_red),
    BLUE(0xFF5B8CFF, 0xFF2747C9, 0xFF4F7DFF, R.drawable.widget_btn_blue, R.drawable.widget_circle_blue),
    GREEN(0xFF2FD39A, 0xFF0E8A6A, 0xFF22C58E, R.drawable.widget_btn_green, R.drawable.widget_circle_green),
    AMBER(0xFFFFB545, 0xFFD9661C, 0xFFFF9F2E, R.drawable.widget_btn_amber, R.drawable.widget_circle_amber),
    VIOLET(0xFFA78BFA, 0xFF6633D6, 0xFF8B6CF6, R.drawable.widget_btn_violet, R.drawable.widget_circle_violet),
}

/** Тип ворот: подпись на карточке, иконка и предпочтительный цвет. */
enum class GateKind(val key: String, val label: String, val short: String, val icon: Int, val accent: Accent) {
    BARRIER("barrier", "Шлагбаум", "Шлагбаум", R.drawable.ic_gate_barrier, Accent.RED),
    PARKING("parking", "Подземный паркинг", "Паркинг", R.drawable.ic_gate_parking, Accent.BLUE),
    GARAGE("garage", "Гараж", "Гараж", R.drawable.ic_gate_garage, Accent.BLUE),
    GATE("gate", "Ворота", "Ворота", R.drawable.ic_gate_swing, Accent.VIOLET),
    DOOR("door", "Дверь", "Дверь", R.drawable.ic_gate_door, Accent.AMBER),
    HOME("home", "Дом", "Дом", R.drawable.ic_gate_home, Accent.GREEN);

    companion object {
        fun byKey(key: String?): GateKind? = entries.firstOrNull { it.key == key }

        /** Что можно выбрать в настройках. */
        val choices = listOf(BARRIER, PARKING, GARAGE, GATE, DOOR)
    }
}

object GateVisuals {
    /**
     * Тип ворот: выбранный в настройках, иначе по имени и иконке из PalGate. В PalGate нет иконки паркинга —
     * въезды в паркинг там помечают гаражом, поэтому слово «паркинг» в имени важнее иконки; «шлагбаум» — тоже.
     * Без иконки (и с незнакомой) — шлагбаум, как в самом PalGate.
     */
    fun kind(gate: PalGate): GateKind {
        GateKind.byKey(gate.kind)?.let { return it }
        val name = gate.palName.lowercase()
        if ("паркинг" in name || "parking" in name) return GateKind.PARKING
        if ("шлагбаум" in name || "шлагбаум" in gate.name.lowercase()) return GateKind.BARRIER
        return when (gate.icon.lowercase()) {
            "gate", "security_gate" -> GateKind.GATE
            "garage" -> GateKind.GARAGE
            "park", "lpr" -> GateKind.PARKING
            "door", "door_alt", "doorknob", "intercom" -> GateKind.DOOR
            "home" -> GateKind.HOME
            else -> GateKind.BARRIER // barrier, bollard, key, remote_control, wibee
        }
    }

    fun icon(gate: PalGate): Int = kind(gate).icon

    /** Значок кнопки: её ворота, а пока их нет — слева шлагбаум, справа распашные. */
    fun icon(slot: Int, gate: PalGate?): Int =
        gate?.let { icon(it) } ?: if (slot == 0) R.drawable.ic_gate_barrier else R.drawable.ic_gate_swing

    private fun preferred(gate: PalGate): Accent = kind(gate).accent

    /** Свой цвет каждым воротам: предпочтительный по типу, а при совпадении — следующий свободный. */
    fun accents(gates: List<PalGate>): Map<String, Accent> {
        val used = HashSet<Accent>()
        val out = LinkedHashMap<String, Accent>()
        for (g in gates) {
            val want = preferred(g)
            val pick = if (want !in used) want else Accent.entries.firstOrNull { it !in used } ?: want
            used += pick
            out[g.key] = pick
        }
        return out
    }
}
