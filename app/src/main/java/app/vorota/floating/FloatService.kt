package app.vorota.floating

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import app.vorota.MainActivity
import app.vorota.R
import app.vorota.data.GateSlots
import app.vorota.data.GateVisuals
import app.vorota.data.Store
import app.vorota.floating.FloatGeometry.Area
import app.vorota.floating.FloatGeometry.Sidebar
import kotlin.math.roundToInt

/**
 * Блок с двумя кнопками ворот поверх всех окон — и поверх приложения Tesla. Это одно маленькое окно: двигается
 * целиком и не перекрывает касания вокруг. Включает и выключает его [Floating].
 */
class FloatService : Service() {
    private lateinit var store: Store
    private lateinit var wm: WindowManager
    /** Контекст окна: только он знает настоящие размеры экрана и системные полосы (у Service их нет). */
    private lateinit var ui: Context
    private var block: Block? = null
    private val refresh: () -> Unit = { sync() }

    /** Шторка Screenmate выезжает под наши окна — уступаем ей место, как дашборд SM Dash. */
    private var sidebar = Sidebar.CLOSED
    private val sidebarObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            sidebar = readSidebar()
            block?.place(animate = true)
        }
    }

    /** Прозрачность дашборда — из его же ползунка: блок рядом с ним не должен выглядеть чужим. */
    private val lookObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            block?.view?.setTransparency(readTransparency())
        }
    }

    private fun readTransparency(): Float =
        runCatching { Settings.Global.getInt(contentResolver, G_TRANSPARENCY, DEFAULT_TRANSPARENCY) }
            .getOrDefault(DEFAULT_TRANSPARENCY) / 100f

    /**
     * Среди оверлеев выше тот, что добавлен позже, а плитка SM Dash добавляется заново каждый раз, как закрыли
     * приложение Tesla или сменили дашборд, — и ложится поверх блока. Каждый показ она отмечает в
     * Settings.Global; даём ей встать и поднимаем блок над ней.
     */
    private val main = Handler(Looper.getMainLooper())
    private val raise = Runnable { raiseAll() }
    private val dashObserver = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = raiseSoon()
    }

    private fun raiseSoon(delayMs: Long = RAISE_MS) {
        main.removeCallbacks(raise)
        main.postDelayed(raise, delayMs)
    }

    private fun raiseAll() {
        if (destroyed) return
        val b = block ?: return
        if (b.touched) return raiseSoon() // не выдёргивать блок из-под пальца
        b.remove()
        b.view.movedItself() // плитка могла его накрывать — касание, нацеленное в неё, ворота не откроет
        if (!b.attach()) block = null
    }

    private fun readSidebar() =
        Sidebar.parse(runCatching { Settings.Global.getString(contentResolver, G_SIDEBAR) }.getOrNull())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNow()
        store = Store(this)
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        ui = createDisplayContext(display).let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) it.createWindowContext(OVERLAY, null) else it
        }
        wm = ui.getSystemService(WindowManager::class.java)
        sidebar = readSidebar()
        runCatching {
            contentResolver.registerContentObserver(Settings.Global.getUriFor(G_SIDEBAR), false, sidebarObserver)
        }
        runCatching {
            contentResolver.registerContentObserver(Settings.Global.getUriFor(G_TRANSPARENCY), false, lookObserver)
        }
        for (key in listOf("smdash_suppress", "smdash_hide", "smdash_master")) runCatching {
            contentResolver.registerContentObserver(Settings.Global.getUriFor(key), false, dashObserver)
        }
        GateSlots.addListener(refresh)
        raiseSoon(START_RAISE_MS) // после загрузки блок и дашборд встают в случайном порядке
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Floating.isOn(this) || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        sync()
        // вход в приложение или переключение — заодно проверить, что блок в пределах экрана
        block?.place(animate = false)
        return START_STICKY
    }

    private var destroyed = false

    override fun onDestroy() {
        destroyed = true
        GateSlots.removeListener(refresh)
        main.removeCallbacks(raise)
        runCatching { contentResolver.unregisterContentObserver(sidebarObserver) }
        runCatching { contentResolver.unregisterContentObserver(lookObserver) }
        runCatching { contentResolver.unregisterContentObserver(dashObserver) }
        block?.remove()
        block = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        block?.place(animate = false)
    }

    /** Привести блок к настройкам: какие ворота на какой половине, их значки и состояние. */
    private fun sync() {
        if (destroyed) return // вызов стоял в очереди, а службу уже остановили: окно без неё некому убрать
        val linked = store.account != null
        val items = List(2) { slot ->
            val gate = store.widgetGate(slot)
            // второй половины нет, если и ворот одни; без привязки обе на месте и ведут в приложение
            if (gate == null && linked) return@List null
            FloatBlockView.Item(
                title = gate?.name ?: "Ворота ${slot + 1}",
                icon = gate?.let { GateVisuals.icon(it) } ?: R.drawable.ic_gate_swing,
                state = GateSlots.state(slot, gate),
            )
        }
        if (items.all { it == null }) {
            block?.remove()
            block = null
            return
        }
        block?.show(items) ?: Block().also { it.show(items) }.takeIf { it.add() }?.let { block = it }
    }

    private var bottomBar = 0

    /** Экран без системных полос, даже если они сейчас спрятаны: панель задач рисуется выше оверлеев. */
    private fun area(): Area {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val m = wm.maximumWindowMetrics
            val i = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
            // лаунчер, спрятав или перезапуская панель задач, отдаёт ноль — а она вернётся и накроет блок
            bottomBar = maxOf(bottomBar, i.bottom)
            return Area(m.bounds.left + i.left, m.bounds.top + i.top, m.bounds.right - i.right, m.bounds.bottom - bottomBar)
        }
        val dm = ui.resources.displayMetrics
        return Area(0, 0, dm.widthPixels, dm.heightPixels)
    }

    private inner class Block : FloatBlockView.Host {
        val view = FloatBlockView(ui, this).apply { setTransparency(readTransparency()) }
        private val width get() = lp.width
        private val height get() = lp.height
        /** Место, которое выбрал пользователь; [lp] отличается от него, пока блок уступает шторке. */
        private var homeX = 0
        private var homeY = 0
        private var animator: ValueAnimator? = null

        @SuppressLint("RtlHardcoded") // координаты экранные, от левого верхнего угла
        private val lp = WindowManager.LayoutParams(
            view.windowWidth, view.windowHeight, OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or // касания мимо блока идут в окно под ним
                // без него Android не отдаёт блоку нажатие, пока на экране лежит другой палец или ладонь
                WindowManager.LayoutParams.FLAG_SPLIT_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, // границы держим сами, см. area()
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            title = "Vorota buttons"
        }

        fun show(items: List<FloatBlockView.Item?>) {
            view.show(items)
            if (view.windowWidth == lp.width) return
            lp.width = view.windowWidth // ворот стало больше или меньше — и блок шире или уже
            if (!view.isAttachedToWindow) return
            runCatching { wm.updateViewLayout(view, lp) }
            place(animate = false)
        }

        fun add(): Boolean {
            val a = area()
            val saved = store.floatPosition
            // по умолчанию — у правого края, посередине высоты
            homeX = saved?.first ?: (a.right - width - dp(12))
            homeY = saved?.second ?: ((a.top + a.bottom - height) / 2)
            aim(a)
            view.movedItself() // появился там, куда, может быть, уже летит палец
            return attach()
        }

        /** Поставить окно (заново — значит, поверх всех нынешних оверлеев) там, где стоит [lp]. */
        fun attach(): Boolean = runCatching { wm.addView(view, lp) }
            .onFailure { Log.e(LOG, "блок кнопок: окно не добавлено", it) }.isSuccess

        val touched: Boolean get() = held || view.isTouched

        fun remove() {
            // не cancel: окно должно остаться там, куда ехало. Но только если ещё едет: end() у закончившейся
            // анимации проигрывает её конец заново и вернул бы блок на прежнее место
            animator?.takeIf { it.isStarted }?.end()
            animator = null
            runCatching { wm.removeViewImmediate(view) }
        }

        /** Место с учётом границ и шторки. Сохранённое место при этом не меняется. */
        private fun target(a: Area): Pair<Int, Int> {
            val x = FloatGeometry.clamp(homeX, width, a.left, a.right)
            return FloatGeometry.dodge(x, width, sidebar, dp(10), a) to FloatGeometry.clamp(homeY, height, a.top, a.bottom)
        }

        private fun aim(a: Area) {
            val (x, y) = target(a)
            lp.x = x
            lp.y = y
        }

        fun place(animate: Boolean) {
            if (held) return // блок держат — место определит onDragEnd, с учётом шторки
            animator?.cancel()
            val (x, y) = target(area())
            if (x == lp.x && y == lp.y) return
            if (!animate) {
                move(x, y)
                return
            }
            val fromX = lp.x
            val fromY = lp.y
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SLIDE_MS
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val t = it.animatedValue as Float
                    move((fromX + (x - fromX) * t).roundToInt(), (fromY + (y - fromY) * t).roundToInt())
                }
                start()
            }
        }

        private fun move(x: Int, y: Int) {
            if (!held) view.movedItself()
            lp.x = x
            lp.y = y
            runCatching { wm.updateViewLayout(view, lp) }
        }

        override fun onTap(slot: Int) {
            if (store.account == null || store.widgetGate(slot) == null) {
                startActivity(Intent(this@FloatService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            GateSlots.open(this@FloatService, slot)
        }

        // палец может уйти за край экрана — блок остаётся на краю и «ждёт» его там же, где отпустил
        private var fingerX = 0
        private var fingerY = 0
        private var moved = false
        private var held = false

        override fun onDragStart() {
            held = true
            animator?.cancel()
            moved = false
            fingerX = lp.x
            fingerY = lp.y
        }

        override fun onDrag(dx: Int, dy: Int) {
            fingerX += dx
            fingerY += dy
            moved = true
            val a = area()
            move(
                FloatGeometry.clamp(fingerX, width, a.left, a.right),
                FloatGeometry.clamp(fingerY, height, a.top, a.bottom),
            )
        }

        override fun onDragEnd() {
            held = false
            if (moved) { // подержали и отпустили на месте — место прежнее
                homeX = lp.x // куда поставили — там и место, даже если шторка сейчас открыта
                homeY = lp.y
                store.floatPosition = homeX to homeY
            }
            place(animate = true) // бросили на открытую шторку — уступить ей
        }
    }

    private fun dp(v: Int) = (v * ui.resources.displayMetrics.density).roundToInt()

    private fun startForegroundNow() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.float_channel), NotificationManager.IMPORTANCE_MIN),
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_gate_barrier)
            .setContentTitle(getString(R.string.float_notification))
            .setContentIntent(
                PendingIntent.getActivity(this, 20, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    private companion object {
        const val LOG = "Vorota"
        const val CHANNEL = "floating"
        const val OVERLAY = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        /** Пишет пропатченный сток Screenmate (SM Dash v0.46+): "<край>,<видимая ширина px>". */
        const val G_SIDEBAR = "smdash_sidebar"
        /** Пишет SM Dash: прозрачность его плитки, 0…80 %. */
        const val G_TRANSPARENCY = "smdash_transp"
        const val DEFAULT_TRANSPARENCY = 20
        /** Как у шторки и у дашборда — чтобы всё ехало одним движением. */
        const val SLIDE_MS = 160L
        /** Плитка SM Dash встаёт в пределах ~0,3 с после отметки. */
        const val RAISE_MS = 900L
        const val START_RAISE_MS = 6_000L
    }
}
