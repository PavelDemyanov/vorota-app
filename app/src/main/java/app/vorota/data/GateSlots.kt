package app.vorota.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.vorota.pal.PalGate
import app.vorota.pal.PalRoute
import app.vorota.widget.GateWidget
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.concurrent.thread

/**
 * Две кнопки ворот (слот 0 — левая, 1 — правая) и что с ними сейчас происходит. Общее для виджета на рабочем
 * столе и кнопок поверх окон: нажатие на любой из них видно на обеих, и второе нажатие, пока ворота
 * открываются, не отправит вторую команду.
 *
 * Состояние живёт в памяти процесса: оно нужно лишь на секунды после нажатия.
 */
object GateSlots {
    enum class Kind { BUSY, OK, ERROR }

    /** Состояние кнопки; [until] (elapsedRealtime) — когда оно точно устарело и кнопку пора вернуть в обычный вид. */
    data class State(val kind: Kind, val text: String, val until: Long, val seq: Long = 0)

    private const val OK_HOLD_MS = 3_500L
    private const val ERROR_HOLD_MS = 30_000L
    /** Крутилка не может жить дольше предела нажатия с запасом — даже если процесс умер посреди него. */
    private val BUSY_FAILSAFE_MS = GateController.OPEN_DEADLINE_MS + 15_000L

    private val states = arrayOfNulls<State>(2)
    private var seqCounter = 0L

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    /** Звать на главном потоке при любом изменении: состояние кнопки, список ворот, их названия и значки. */
    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    /** Что показать на кнопке; [gate] — ворота на ней сейчас: их могли начать открывать и с карточки в приложении. */
    fun state(slot: Int, gate: PalGate?): State? =
        synchronized(this) { states[slot] } ?: if (gate != null && GateController.isOpening(gate)) busy("Открываю…") else null

    /** Отрисовка — по одной: иначе опоздавший поток запишет в виджет уже устаревший вид, и поправить его некому. */
    private val drawing = Any()

    /** Перерисовать всё, где видны кнопки. */
    fun changed(context: Context) {
        synchronized(drawing) { GateWidget.updateAll(context) }
        listeners.forEach { l -> main.post { if (l in listeners) l() } }
    }

    /**
     * Открыть ворота слота. false — открывать нечего (нет привязки или ворот) либо уже открываем. Иначе
     * [answered] зовётся один раз с фонового потока, как только результат показан на кнопках; возврат к
     * обычному виду («Открыто» — через 3,5 с, «Ошибка» — через 30 с) делается уже после.
     */
    fun open(context: Context, slot: Int, answered: () -> Unit = {}): Boolean {
        val app = context.applicationContext
        val store = Store(app)
        val gate = store.widgetGate(slot)
        if (store.account == null || gate == null) {
            changed(app) // устаревшая кнопка: перерисуем, она поведёт в приложение
            return false
        }
        if (GateController.isBlocked(gate)) return false
        val mine = claim(slot) ?: return false
        published(app)
        thread(name = "slot-open-$slot") {
            val shown = try {
                val result = runCatching {
                    GateController.open(app, gate) { route ->
                        if (route == PalRoute.RESERVE) relabel(app, slot, mine, "Резервный путь…")
                    }
                }
                if (result.exceptionOrNull() is GateController.AlreadyOpeningException) {
                    clear(app, slot, mine) // опередила карточка в приложении — показывать будем её крутилку
                    answered()
                    return@thread
                }
                val hold = if (result.isSuccess) OK_HOLD_MS else ERROR_HOLD_MS
                val until = SystemClock.elapsedRealtime() + hold
                if (result.isSuccess) State(Kind.OK, "Открыто ✓", until = until)
                else State(Kind.ERROR, "Ошибка · ещё раз", until = until)
            } catch (t: Throwable) {
                State(Kind.ERROR, "Ошибка · ещё раз", until = SystemClock.elapsedRealtime() + ERROR_HOLD_MS)
            }
            val token = set(app, slot, shown)
            answered()
            // вернуть обычный вид; если процесс к тому времени убьют — это сделает будильник
            SystemClock.sleep((shown.until - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            clear(app, slot, token)
        }
        return true
    }

    private fun busy(text: String) = State(Kind.BUSY, text, until = SystemClock.elapsedRealtime() + BUSY_FAILSAFE_MS)

    /**
     * Занять слот под открытие: проверка и отметка — одним шагом, иначе два нажатия разом пройдут оба. Пока
     * горит «Открыто», не пускаем тоже: створка ещё едет, и второй импульс может её остановить. «Ошибку»
     * можно нажать сразу. Возвращает метку этого нажатия.
     */
    @Synchronized
    private fun claim(slot: Int): Long? {
        val now = states[slot]
        if (now != null && now.kind != Kind.ERROR && SystemClock.elapsedRealtime() < now.until) return null
        return (++seqCounter).also { states[slot] = busy("Открываю…").copy(seq = it) }
    }

    private fun set(context: Context, slot: Int, state: State): Long {
        val seq = synchronized(this) { (++seqCounter).also { states[slot] = state.copy(seq = it) } }
        published(context)
        return seq
    }

    /** Сменить подпись, если слот всё ещё занят этим нажатием. */
    private fun relabel(context: Context, slot: Int, seq: Long, text: String) {
        synchronized(this) {
            if (states[slot]?.seq != seq) return
            states[slot] = busy(text).copy(seq = seq)
        }
        published(context)
    }

    /** Вернуть обычный вид, если с тех пор на кнопке ничего не поменялось. */
    private fun clear(context: Context, slot: Int, seq: Long) {
        synchronized(this) {
            if (states[slot]?.seq != seq) return
            states[slot] = null
        }
        published(context)
    }

    /** Сбросить устаревшие состояния (после перезапуска процесса их нет вовсе) и перерисовать. */
    fun clearExpired(context: Context) {
        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            for (i in states.indices) if (states[i]?.let { now >= it.until } == true) states[i] = null
        }
        published(context)
    }

    private fun published(context: Context) {
        changed(context)
        synchronized(drawing) { scheduleFailsafe(context) }
    }

    /** Будильник на ближайшее «устаревание»: если процесс убьют, Android поднимет его и кнопка не зависнет. */
    private fun scheduleFailsafe(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            context, 99,
            Intent(context, GateWidget::class.java).setAction(GateWidget.ACTION_FAILSAFE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val next = synchronized(this) { states.mapNotNull { it?.until }.minOrNull() }
        if (next == null) alarms.cancel(pi) else alarms.set(AlarmManager.ELAPSED_REALTIME, next + 1_000, pi)
    }
}
