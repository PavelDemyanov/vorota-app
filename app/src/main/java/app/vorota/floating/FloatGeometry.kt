package app.vorota.floating

/** Где может стоять плавающий блок кнопок: чистая арифметика в пикселях экрана, без Android — ради тестов. */
object FloatGeometry {
    /** Свободная часть экрана: без строки состояния и панели задач (они рисуются выше наших окон). */
    data class Area(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** Шторка Screenmate: у какого края (gravity: 3 — слева, 5 — справа) и сколько её видно, px. */
    data class Sidebar(val side: Int, val visible: Int) {
        companion object {
            val CLOSED = Sidebar(0, 0)
            const val LEFT = 3
            const val RIGHT = 5

            /** Разбор "3,640" из Settings.Global smdash_sidebar; что угодно другое — закрыта. */
            fun parse(raw: String?): Sidebar {
                val p = raw?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: return CLOSED
                return if (p.size == 2 && p[1] > 0 && (p[0] == LEFT || p[0] == RIGHT)) Sidebar(p[0], p[1]) else CLOSED
            }
        }
    }

    /** Блок целиком внутри [min]…[max]. Если места меньше самого блока — прижать к началу. */
    fun clamp(pos: Int, size: Int, min: Int, max: Int): Int = pos.coerceIn(min, (max - size).coerceAtLeast(min))

    /**
     * Куда сдвинуть блок, пока открыта шторка. Он едет вместе с ней — на её ширину плюс [gap], а не «до края»:
     * к краю шторки встаёт дашборд, и блок, стоявший рядом с ним, оказался бы поверх него.
     */
    fun dodge(x: Int, size: Int, sidebar: Sidebar, gap: Int, area: Area): Int {
        val shift = sidebar.visible + gap
        val moved = when {
            sidebar.visible <= 0 -> x
            sidebar.side == Sidebar.LEFT && x < area.left + shift -> x + shift
            sidebar.side == Sidebar.RIGHT && x + size > area.right - shift -> x - shift
            else -> x
        }
        return clamp(moved, size, area.left, area.right)
    }
}
