package app.vorota.floating

import app.vorota.floating.FloatGeometry.Area
import app.vorota.floating.FloatGeometry.Sidebar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatGeometryTest {
    /** Экран бокса: 1920×1200, сверху строка состояния, снизу панель задач. */
    private val box = Area(0, 36, 1920, 1031)
    private val size = 84
    private val gap = 15
    private val left = Sidebar(Sidebar.LEFT, 640)
    private val right = Sidebar(Sidebar.RIGHT, 640)

    @Test fun `кнопка не выходит за границы экрана`() {
        for (p in listOf(-5000, -1, 0, 900, 1836, 1837, 5000)) {
            val x = FloatGeometry.clamp(p, size, box.left, box.right)
            assertTrue("$p → $x", x >= 0 && x + size <= 1920)
        }
        assertEquals(36, FloatGeometry.clamp(-10, size, box.top, box.bottom))
        assertEquals(1031 - size, FloatGeometry.clamp(1190, size, box.top, box.bottom))
        assertEquals(900, FloatGeometry.clamp(900, size, box.left, box.right))
    }

    @Test fun `экран меньше кнопки — не падаем`() = assertEquals(10, FloatGeometry.clamp(500, 84, 10, 40))

    @Test fun `разбор состояния шторки`() {
        assertEquals(left, Sidebar.parse("3,640"))
        assertEquals(right, Sidebar.parse("5, 640"))
        for (s in listOf(null, "", "3,0", "3", "a,b", "4,640", "3,-5", "3,640,1")) assertEquals(s, Sidebar.CLOSED, Sidebar.parse(s))
    }

    @Test fun `закрытая шторка ничего не двигает`() =
        assertEquals(20, FloatGeometry.dodge(20, size, Sidebar.CLOSED, gap, box))

    @Test fun `левая шторка увозит то, что под ней, и не трогает остальное`() {
        assertEquals(20 + 655, FloatGeometry.dodge(20, size, left, gap, box))
        assertEquals(654 + 655, FloatGeometry.dodge(654, size, left, gap, box))
        assertEquals(655, FloatGeometry.dodge(655, size, left, gap, box))
        assertEquals(1500, FloatGeometry.dodge(1500, size, left, gap, box))
    }

    @Test fun `правая шторка — зеркально`() {
        assertEquals(1836 - 655, FloatGeometry.dodge(1836, size, right, gap, box))
        assertEquals(1181, FloatGeometry.dodge(1181, size, right, gap, box)) // 1181 + 84 = 1920 − 655: уже рядом
        assertEquals(100, FloatGeometry.dodge(100, size, right, gap, box))
    }

    @Test fun `две кнопки рядом под шторкой не съезжаются в одну точку`() {
        val a = FloatGeometry.dodge(20, size, left, gap, box)
        val b = FloatGeometry.dodge(110, size, left, gap, box)
        assertEquals(90, b - a)
    }

    @Test fun `на узком экране сдвиг не выталкивает за край`() {
        val narrow = Area(0, 0, 800, 600)
        val x = FloatGeometry.dodge(300, size, left, gap, narrow)
        assertTrue(x + size <= 800)
    }
}
