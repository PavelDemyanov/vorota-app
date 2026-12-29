package app.vorota.floating

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Button
import app.vorota.R
import app.vorota.data.GateSlots
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Овальный блок с двумя кнопками ворот: левая половина — левая кнопка, правая — правая. Чёрно-белый, цвета и
 * рамка — как у плитки дашборда SM Dash, чтобы не бросался в глаза.
 *
 * Короткое нажатие на половину — открыть её ворота; потянуть (или сначала подержать) — двигать весь блок.
 * Перетаскивание и удержание ворота НЕ открывают: палец, который передвигал блок, не должен ничего открыть.
 */
@SuppressLint("ViewConstructor")
class FloatBlockView(context: Context, private val host: Host) : ViewGroup(context) {
    interface Host {
        fun onTap(slot: Int)
        fun onDragStart()
        fun onDrag(dx: Int, dy: Int)
        fun onDragEnd()
    }

    /** Что на половине: название ворот (для чтения с экрана), значок и состояние нажатия. */
    data class Item(val title: String, val icon: Int, val state: GateSlots.State?)

    private val d = resources.displayMetrics.density
    private val halves = List(2) { Half(it) }
    private val shown get() = halves.filter { it.item != null }

    /** Размер окна: сам овал и поля, чтобы «приподнятый» блок не обрезался. Поля тоже ловят нажатия. */
    val windowWidth: Int get() = ((shown.size.coerceAtLeast(1) * HALF_DP + 2 * PAD_DP) * d).roundToInt()
    val windowHeight: Int = ((HEIGHT_DP + 2 * PAD_DP) * d).roundToInt()

    init {
        setWillNotDraw(false)
        halves.forEach { addView(it) }
    }

    /** По одному на слот; null — ворот на этой половине нет, и блок становится уже. */
    fun show(items: List<Item?>) {
        val before = shown.size
        halves.forEachIndexed { i, h -> h.show(items[i]) }
        if (shown.size != before) {
            movedItself() // половины сместились под пальцем — см. strayTouch
            requestLayout()
        }
        invalidate()
    }

    /** Прозрачность фона, 0…1 — та же, что у дашборда; но значки должны читаться и на светлой карте. */
    fun setTransparency(t: Float) {
        val a = (1f - t).coerceIn(MIN_OPACITY, 1f)
        if (a == opacity) return
        opacity = a
        invalidate()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(windowWidth, windowHeight)
        val half = MeasureSpec.makeMeasureSpec(windowWidth / shown.size.coerceAtLeast(1), MeasureSpec.EXACTLY)
        halves.forEach { it.measure(half, MeasureSpec.makeMeasureSpec(windowHeight, MeasureSpec.EXACTLY)) }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var x = 0
        val list = shown
        list.forEachIndexed { i, h ->
            // ширина окна бывает нечётной: остаток — последней половине
            val end = if (i == list.lastIndex) r - l else x + h.measuredWidth
            h.layout(x, 0, end, b - t)
            x = end
        }
    }

    // ---- вид -------------------------------------------------------------------------------------

    private var opacity = 0.8f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d }
    private val divider = Paint().apply { color = DIVIDER }
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        fill.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), CARD_TOP, CARD_BOTTOM, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val pad = PAD_DP * d
        val right = width - pad
        val bottom = height - pad
        val r = (bottom - pad) / 2
        fill.alpha = (opacity * 255).roundToInt()
        canvas.drawRoundRect(pad, pad, right, bottom, r, r, fill)

        val list = shown
        var plain = true
        list.forEachIndexed { i, h ->
            val color = when {
                h.failed -> INK // ошибку должно быть видно сразу: половина белая, знак чёрный
                h.slot == pressedSlot -> PRESSED_TINT
                h.item?.state?.kind == GateSlots.Kind.OK -> OK_TINT
                else -> return@forEachIndexed
            }
            plain = false
            val from = if (i == 0) pad else h.left.toFloat()
            val to = if (i == list.lastIndex) right else h.right.toFloat()
            val rl = if (i == 0) r else 0f
            val rr = if (i == list.lastIndex) r else 0f
            path.reset()
            path.addRoundRect(from, pad, to, bottom, floatArrayOf(rl, rl, rr, rr, rr, rr, rl, rl), Path.Direction.CW)
            tint.color = color
            canvas.drawPath(path, tint)
        }
        if (list.size == 2 && plain) { // у подсвеченной половины край и так виден
            val x = list[1].left.toFloat()
            val half = DIVIDER_DP * d / 2
            canvas.drawRect(x - d / 2, height / 2f - half, x + d / 2, height / 2f + half, divider)
        }

        border.color = BORDER
        border.alpha = (opacity * 255).roundToInt()
        val e = pad + d / 2
        canvas.drawRoundRect(e, e, width - e, height - e, r - d / 2, r - d / 2, border)
    }

    /** Половина блока: рисует свой значок и видна средствам доступности как отдельная кнопка. */
    private inner class Half(val slot: Int) : View(context) {
        var item: Item? = null
            private set
        val failed: Boolean get() = item?.state?.kind == GateSlots.Kind.ERROR
        private var picture: Drawable? = null
        private val spinner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK; style = Paint.Style.STROKE; strokeWidth = 2.5f * d; strokeCap = Paint.Cap.ROUND
        }

        init {
            isClickable = true
        }

        fun show(next: Item?) {
            if (next == item) return
            item = next
            visibility = if (next == null) GONE else VISIBLE
            contentDescription = next?.let { "${it.title}: ${it.state?.text ?: "Открыть"}" }
            val (res, color) = when (next?.state?.kind) {
                GateSlots.Kind.OK -> R.drawable.ic_check to INK
                GateSlots.Kind.ERROR -> R.drawable.ic_warning to CARD_BOTTOM
                GateSlots.Kind.BUSY -> null to INK
                null -> next?.icon to ICON
            }
            picture = res?.let { context.getDrawable(it) }?.mutate()?.apply { setTint(color) }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            // поля окна у крайних половин — снаружи овала: значок ставим по середине видимой части
            val edge = PAD_DP * d
            val from = if (this === shown.firstOrNull()) edge else 0f
            val to = if (this === shown.lastOrNull()) width - edge else width.toFloat()
            val cx = (from + to) / 2
            val cy = height / 2f
            if (item?.state?.kind == GateSlots.Kind.BUSY) {
                val s = SPINNER_DP * d / 2
                canvas.drawArc(cx - s, cy - s, cx + s, cy + s, (SystemClock.uptimeMillis() % 900) * 0.4f, 270f, false, spinner)
                postInvalidateOnAnimation()
                return
            }
            val i = ICON_DP * d / 2
            picture?.setBounds((cx - i).roundToInt(), (cy - i).roundToInt(), (cx + i).roundToInt(), (cy + i).roundToInt())
            picture?.draw(canvas)
        }

        override fun performClick(): Boolean {
            super.performClick()
            host.onTap(slot)
            return true
        }

        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
    }

    // ---- касания: все их ведёт блок целиком, половина важна только для короткого нажатия ------------

    /** Сколько палец может проползти, оставаясь нажатием. Больше системного: в едущей машине он дрожит. */
    private val slop = maxOf(2f * ViewConfiguration.get(context).scaledTouchSlop, SLOP_DP * d)
    private var pointer = -1
    val isTouched: Boolean get() = pointer >= 0
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var ownMoveAt = 0L
    private var strayTouch = false

    /** На какой половине лежит палец; отпустит — откроются её ворота, даже если он чуть сполз на соседнюю. */
    private var pressedSlot = -1
        set(v) {
            if (field == v) return
            field = v
            invalidate()
        }

    /** Блок передвинулся сам (уступил шторке или вернулся) либо только что появился: см. [strayTouch]. */
    fun movedItself() {
        ownMoveAt = SystemClock.uptimeMillis()
    }

    private val lift = Runnable { startDrag() } // подержали — блок «приподнялся» и ждёт, куда его понесут

    private fun startDrag() {
        if (dragging) return
        dragging = true
        pressedSlot = -1
        removeCallbacks(lift)
        scale(LIFTED)
        host.onDragStart()
    }

    private fun scale(to: Float) = animate().scaleX(to).scaleY(to).setDuration(90).start()

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean = true

    @SuppressLint("ClickableViewAccessibility") // performClick зовётся у половины при коротком нажатии
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointer = e.getPointerId(0)
                lastX = e.rawX; lastY = e.rawY
                dragging = false
                // блок только что приехал под палец, летевший к чему-то другому (к шторке, которая как раз
                // закрылась), — такое касание ворота не открывает
                strayTouch = e.eventTime - ownMoveAt < SETTLE_MS
                pressedSlot = if (strayTouch) -1 else shown.let { s -> s.firstOrNull { e.x < it.right } ?: s.lastOrNull() }?.slot ?: -1
                postDelayed(lift, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> follow(e)
            // блок взяли двумя пальцами (или легла ладонь) — это не нажатие; начатый перенос продолжается
            MotionEvent.ACTION_POINTER_DOWN -> if (pointer >= 0 && !dragging) finish(tap = false)
            // палец, начавший жест, поднят, а второй ещё на блоке: закончить жест здесь, не открывая ворота
            MotionEvent.ACTION_POINTER_UP -> if (e.getPointerId(e.actionIndex) == pointer) finish(tap = false)
            MotionEvent.ACTION_UP -> if (pointer >= 0) {
                follow(e) // отпускание приходит чуть дальше последнего движения
                // время — по самому касанию: если главный поток был занят, lift мог ещё не сработать
                finish(tap = !dragging && e.eventTime - e.downTime < HOLD_MS)
            }
            MotionEvent.ACTION_CANCEL -> if (pointer >= 0) finish(tap = false)
        }
        return true
    }

    private fun follow(e: MotionEvent) {
        val i = e.findPointerIndex(pointer)
        if (i < 0) return
        val dx = e.getRawX(i) - lastX
        val dy = e.getRawY(i) - lastY
        if (!dragging) {
            if (hypot(dx, dy) <= slop) return
            startDrag()
        }
        val ix = dx.toInt()
        val iy = dy.toInt()
        lastX += ix; lastY += iy // дробный остаток не теряем
        if (ix != 0 || iy != 0) host.onDrag(ix, iy)
    }

    private fun finish(tap: Boolean) {
        val slot = pressedSlot
        pointer = -1
        pressedSlot = -1
        removeCallbacks(lift)
        if (dragging) {
            dragging = false
            scale(1f)
            host.onDragEnd()
        } else if (tap && !strayTouch) shown.firstOrNull { it.slot == slot }?.performClick()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(lift)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val HEIGHT_DP = 44f
        /** Ширина половины овала; вместе с полями окна под палец выходит не меньше 52×54 dp. */
        const val HALF_DP = 50f
        const val PAD_DP = 5f
        const val ICON_DP = 24f
        const val SPINNER_DP = 19f
        const val DIVIDER_DP = 18f

        // цвета плитки SM Dash (ui/CompactTiles.kt): CardTop, CardBot, CardBorder, StatCol, DigitCol
        const val CARD_TOP = 0xFF0A0A0B.toInt()
        const val CARD_BOTTOM = 0xFF000000.toInt()
        const val BORDER = 0xFF2B2C30.toInt()
        const val DIVIDER = 0xFF2C2D31.toInt()
        const val ICON = 0xFFC8C9CD.toInt()
        const val INK = 0xFFF6F6F8.toInt()
        const val PRESSED_TINT = 0x33FFFFFF
        const val OK_TINT = 0x1FFFFFFF
        const val MIN_OPACITY = 0.6f

        const val LIFTED = 1.08f
        /** Держат дольше — значит, собираются двигать, а не открыть. */
        const val HOLD_MS = 700L
        const val SLOP_DP = 16f
        const val SETTLE_MS = 500L
    }
}
