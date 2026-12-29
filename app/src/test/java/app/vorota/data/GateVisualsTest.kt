package app.vorota.data

import app.vorota.R
import app.vorota.pal.PalGate
import org.junit.Assert.assertEquals
import org.junit.Test

class GateVisualsTest {
    private fun kind(icon: String, pal: String = "Въезд", name: String = pal, chosen: String? = null) =
        GateVisuals.kind(PalGate("T", 1, name, "", icon, "", palName = pal, kind = chosen))

    @Test
    fun `без иконки и с незнакомой — шлагбаум, как в PalGate`() {
        for (icon in listOf("", "barrier", "bollard", "key", "remote_control", "wibee", "что-то новое")) {
            assertEquals(icon, GateKind.BARRIER, kind(icon))
        }
    }

    @Test
    fun `остальные иконки остаются собой`() {
        assertEquals(GateKind.GATE, kind("gate"))
        assertEquals(GateKind.GATE, kind("security_gate"))
        assertEquals(GateKind.GARAGE, kind("garage"))
        assertEquals(GateKind.DOOR, kind("door_alt"))
        assertEquals(GateKind.HOME, kind("home"))
    }

    @Test
    fun `слово в названии важнее иконки, выбор в настройках важнее всего`() {
        assertEquals(GateKind.BARRIER, kind("gate", pal = "Шлагбаум въезд"))
        assertEquals(GateKind.BARRIER, kind("garage", name = "Мой шлагбаум"))
        assertEquals(GateKind.PARKING, kind("garage", pal = "Паркинг, шлагбаум"))
        assertEquals(GateKind.GATE, kind("barrier", pal = "Шлагбаум", chosen = "gate"))
    }

    @Test
    fun `пока ворот нет, слева шлагбаум`() {
        assertEquals(R.drawable.ic_gate_barrier, GateVisuals.icon(0, null))
        assertEquals(R.drawable.ic_gate_swing, GateVisuals.icon(1, null))
    }
}
