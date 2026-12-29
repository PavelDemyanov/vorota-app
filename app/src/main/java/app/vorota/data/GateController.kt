package app.vorota.data

import android.content.Context
import android.os.SystemClock
import android.util.Log
import app.vorota.pal.LinkedAccount
import app.vorota.pal.PalApi
import app.vorota.pal.PalException
import app.vorota.pal.PalGate
import app.vorota.pal.PalRoute
import app.vorota.pal.PalToken
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Общая логика для экрана и виджета: подпись запросов, синхронизация часов с сервером, повтор после
 * ошибки авторизации. Все методы блокирующие — звать с фонового потока.
 */
object GateController {
    /** Дельту часов освежаем раз в 6 ч или после отказа сервера. */
    private const val DELTA_MAX_AGE_MS = 6 * 60 * 60 * 1000L
    private const val LOG = "Vorota"

    class NotLinkedException : Exception("Приложение не привязано к PalGate")

    /** Сколько нажатие может длиться целиком — оба пути и пересинхронизация часов. Потом — «Ошибка». */
    const val OPEN_DEADLINE_MS = 30_000L

    private val worker = Executors.newCachedThreadPool { r -> Thread(r, "gate-open").apply { isDaemon = true } }

    private val guard = OpenGuard { SystemClock.elapsedRealtime() }

    /** Команда отправлена, ждём ответа. */
    fun isOpening(gate: PalGate): Boolean = guard.isOpening(gate.key)

    /** Нажатие сейчас лишнее: ворота уже открываются или только что открыты. */
    fun isBlocked(gate: PalGate): Boolean = guard.blocked(gate.key)

    class AlreadyOpeningException : Exception("Уже открываю")

    /**
     * Открыть ворота не дольше [OPEN_DEADLINE_MS]. Сетевые вызовы Android могут висеть дольше своих таймаутов
     * (DNS, повторы по адресам), поэтому сам запрос идёт в отдельном потоке, а мы ждём его с жёстким пределом.
     * Поздний ответ после предела игнорируется (команда могла и дойти — тогда ворота просто откроются), но
     * новых попыток после него уже не будет: человек видит «Ошибку» и решает сам.
     * Возвращает путь, по которому сервер подтвердил команду.
     */
    fun open(context: Context, gate: PalGate, onRoute: (PalRoute) -> Unit = {}): PalRoute {
        if (!guard.start(gate.key)) throw AlreadyOpeningException()
        var opened = false
        GateSlots.changed(context) // нажали на карточке в приложении — крутилка и на кнопках
        try {
            return openWithin(context, gate, onRoute).also { opened = true }
        } finally {
            guard.finish(gate.key, opened)
            GateSlots.changed(context)
        }
    }

    private fun openWithin(context: Context, gate: PalGate, onRoute: (PalRoute) -> Unit): PalRoute {
        val started = System.currentTimeMillis()
        val expired = AtomicBoolean(false)
        // зовётся перед каждой попыткой; после предела — не начинать её и ничего больше не показывать
        val attempt = { route: PalRoute ->
            if (expired.get()) throw CancellationException("время нажатия вышло")
            onRoute(route)
        }
        val task = worker.submit<PalRoute> {
            val store = Store(context)
            // часы заранее не сверяем — это лишний запрос в самый нужный момент; если токен устарел, сервер
            // ответит 4xx, и withAuth сверит часы и повторит
            val route = withAuth(store, syncIfStale = false) { auth -> PalApi.openGate(auth, gate.deviceId, gate.output, attempt) }
            store.markOpened(gate)
            route
        }
        try {
            val route = task.get(OPEN_DEADLINE_MS, TimeUnit.MILLISECONDS)
            Log.i(LOG, "открыто ${gate.key}: путь $route, ${System.currentTimeMillis() - started} мс")
            return route
        } catch (e: TimeoutException) {
            expired.set(true)
            task.cancel(true)
            Log.w(LOG, "открыть ${gate.key}: нет ответа за ${OPEN_DEADLINE_MS / 1000} с")
            throw PalException(0, "нет ответа от PalGate", e, maybeSent = true)
        } catch (e: ExecutionException) {
            val cause = e.cause ?: e
            Log.w(LOG, "открыть ${gate.key}: ${cause.message} за ${System.currentTimeMillis() - started} мс")
            throw cause
        }
    }

    fun refreshGates(context: Context): List<PalGate> {
        val store = Store(context)
        val list = withAuth(store) { auth -> PalApi.devices(auth) }
        store.gates = list
        GateSlots.changed(context)
        return store.gates // со своими названиями и типами
    }

    /** Сохранить свежую привязку и сразу подтянуть время и ворота. */
    fun completeLink(context: Context, account: LinkedAccount): List<PalGate> {
        val store = Store(context)
        store.account = account
        syncTime(store, account)
        return refreshGates(context)
    }

    private fun <T> withAuth(store: Store, syncIfStale: Boolean = true, block: (auth: () -> String) -> T): T {
        val acc = store.account ?: throw NotLinkedException()
        if (syncIfStale && store.timeDeltaAgeMs > DELTA_MAX_AGE_MS) runCatching { syncTime(store, acc) }
        val auth = { tokenFor(acc, store.timeDelta) }
        return try {
            block(auth)
        } catch (e: PalException) {
            // токен привязан ко времени: при отказе сверяем часы с сервером и пробуем ещё раз
            if (e.httpCode !in 400..499) throw e
            syncTime(store, acc)
            block(auth)
        }
    }

    private fun syncTime(store: Store, acc: LinkedAccount) {
        val ts = PalApi.serverTime(acc.phone)
        store.timeDelta = ts - System.currentTimeMillis() / 1000
    }

    private fun tokenFor(acc: LinkedAccount, delta: Long): String = PalToken.generate(
        sessionToken = PalToken.fromHex(acc.sessionToken),
        phone = acc.phone,
        tokenType = acc.tokenType,
        serverEpochSeconds = System.currentTimeMillis() / 1000 + delta,
    )

    /** Человеческий текст ошибки для экрана и виджета. */
    fun describe(e: Throwable): String = when (e) {
        is NotLinkedException -> "Нужна привязка"
        is AlreadyOpeningException -> "Уже открываю"
        is PalException -> when {
            e.maybeSent -> "Нет ответа"
            e.httpCode == 0 -> "Нет связи"
            e.message?.contains("not authorized", ignoreCase = true) == true -> "Нет доступа"
            e.isAuth -> "Нет доступа"
            else -> e.message?.takeIf { it.isNotBlank() } ?: "Ошибка ${e.httpCode}"
        }
        else -> e.message ?: e.javaClass.simpleName
    }
}
