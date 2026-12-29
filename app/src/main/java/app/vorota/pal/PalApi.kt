package app.vorota.pal

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import app.vorota.BuildConfig
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Ошибка облака PalGate: HTTP-код (0 — сеть) и сообщение сервера, если оно было. [maybeSent] — запрос ушёл, а ответа
 * нет: сервер мог его выполнить.
 */
class PalException(
    val httpCode: Int,
    message: String,
    cause: Throwable? = null,
    val maybeSent: Boolean = false,
) : IOException(message, cause) {
    val isAuth: Boolean get() = httpCode == 401 || httpCode == 403
}

/**
 * Путь до облака PalGate. Напрямую — через интернет бокса. Резервный — через свой CONNECT-прокси, если он задан при
 * сборке (`vorota.reserveProxy` в local.properties). TLS сквозной до PalGate, прокси токенов не видит.
 */
enum class PalRoute { DIRECT, RESERVE }

/** "10.0.0.1:3128" → прокси; пусто или не похоже на адрес — null, резервного пути нет. */
internal fun parseProxy(raw: String): Proxy? {
    val (ip, port) = Regex("""(\d{1,3}(?:\.\d{1,3}){3}):(\d{1,5})""").matchEntire(raw.trim())?.destructured ?: return null
    val bytes = ip.split('.').map { it.toInt() }
    if (bytes.any { it > 255 } || port.toInt() !in 1..65535) return null
    // адрес собираем сами: разбор строки мог бы уйти в DNS, а он на боксе умеет висеть
    return Proxy(Proxy.Type.HTTP, InetSocketAddress(InetAddress.getByAddress(ByteArray(4) { bytes[it].toByte() }), port.toInt()))
}

/** Учётка «связанного устройства», полученная по QR. */
data class LinkedAccount(
    val phone: Long,
    val sessionToken: String,
    val tokenType: Int,
    val firstName: String,
    val lastName: String,
)

/** Одно реле устройства PalGate = одни ворота. */
data class PalGate(
    val deviceId: String,
    val output: Int,
    /** Имя для показа: своё, если задано в настройках, иначе из PalGate. */
    val name: String,
    val address: String,
    /** Иконка из PalGate (`output1Icon`). */
    val icon: String,
    val color: String,
    /** Имя, как оно записано в PalGate. */
    val palName: String = name,
    /** Свой тип ворот из настроек ([app.vorota.data.GateKind.key]) или null — определить автоматически. */
    val kind: String? = null,
) {
    val key: String get() = "$deviceId:$output"
}

/**
 * Клиент облака PalGate (`https://api1.pal-es.com/v1/bt/`) — те же запросы, что делает приложение PalGate.
 * Все вызовы блокирующие: звать с фонового потока.
 */
object PalApi {
    private const val HOST = "api1.pal-es.com"
    const val BASE = "https://$HOST/v1/bt/"
    private const val USER_AGENT = "okhttp/4.12.0"
    private const val LOG = "Vorota"

    // Таймауты одной попытки. Нажатие целиком ограничено сверху (GateController.OPEN_DEADLINE_MS), а здесь важно,
    // чтобы мёртвый путь отваливался быстро и оставалось время на резервный.
    private const val DNS_TIMEOUT_MS = 4_000L
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 10_000

    private val reserveProxy: Proxy? = parseProxy(BuildConfig.RESERVE_PROXY)

    /** После удачи через резервный путь он идёт первым столько времени: прямой, видимо, лежит. */
    private const val RESERVE_STICKY_MS = 10 * 60_000L

    @Volatile
    private var reserveUntil = 0L
    private var prefs: SharedPreferences? = null

    /** Запомнить выбор пути между перезапусками процесса (виджет живёт в коротких процессах). Зовёт [app.vorota.App]. */
    fun init(context: Context) {
        prefs = context.getSharedPreferences("vorota_net", Context.MODE_PRIVATE).also {
            reserveUntil = it.getLong("reserve_until", 0L)
        }
    }

    private fun setReserveUntil(value: Long) {
        if (value == reserveUntil) return
        reserveUntil = value
        prefs?.edit()?.putLong("reserve_until", value)?.apply()
    }

    /** В каком порядке пробовать пути сейчас. */
    fun routesNow(): List<PalRoute> =
        if (reserveProxy == null) listOf(PalRoute.DIRECT)
        else if (System.currentTimeMillis() < reserveUntil) listOf(PalRoute.RESERVE, PalRoute.DIRECT)
        else listOf(PalRoute.DIRECT, PalRoute.RESERVE)

    /**
     * Запрос по путям: если путь не дал ответа сервера (httpCode 0 — DNS, соединение, таймаут), тот же запрос идёт
     * по следующему. Ответ сервера с ошибкой (4xx, status ≠ ok) — не повод менять путь: пробрасывается сразу.
     * [once] — запрос нельзя выполнить дважды: по следующему пути идём, только если этот точно не ушёл.
     */
    internal fun <T> routed(
        onRoute: (PalRoute) -> Unit,
        once: Boolean = false,
        routes: List<PalRoute> = routesNow(),
        block: (PalRoute) -> T,
    ): T {
        var failure: PalException? = null
        for (route in routes) {
            onRoute(route)
            val started = System.currentTimeMillis()
            try {
                val value = block(route)
                setReserveUntil(if (route == PalRoute.RESERVE) System.currentTimeMillis() + RESERVE_STICKY_MS else 0L)
                if (route == PalRoute.RESERVE || failure != null) {
                    Log.i(LOG, "путь $route: ок за ${System.currentTimeMillis() - started} мс")
                }
                return value
            } catch (e: PalException) {
                if (e.httpCode != 0) throw e
                Log.i(LOG, "путь $route: ${e.message} (${e.cause?.javaClass?.simpleName}) за ${System.currentTimeMillis() - started} мс")
                if (once && e.maybeSent) throw e
                failure = e
            }
        }
        throw failure!!
    }

    /** Картинка QR для привязки — рисует сам сервер, как в официальном приложении. */
    fun linkQr(uuid: String): Bitmap = routed({}) { route ->
        val (code, body) = fetch(route, "un/secondary/qr/$uuid", null, READ_TIMEOUT_MS)
        if (code != 200) throw PalException(code, "QR не загрузился (HTTP $code)")
        BitmapFactory.decodeByteArray(body, 0, body.size) ?: throw PalException(code, "сервер вернул не картинку")
    }

    /**
     * Ждём, пока телефон отсканирует QR. Сервер держит запрос открытым; если привязки ещё нет —
     * вернётся null (по таймауту или ответу без учётки), и надо спросить снова.
     */
    fun pollLink(uuid: String): LinkedAccount? {
        val tag = uuid.take(8)
        val json = try {
            parse(fetch(routesNow().first(), "un/secondary/init/$uuid", null, 40_000))
        } catch (e: PalException) {
            if (e.httpCode == 0 && e.cause is SocketTimeoutException) return null
            Log.i(LOG, "привязка $tag: ${e.httpCode} ${e.message}")
            if (e.httpCode in 400..499) return null
            throw e
        }
        // в лог — только форма ответа: в нём сессионный ключ
        val user = json.optJSONObject("user")
        if (user == null) {
            Log.i(LOG, "привязка $tag: ответ без user, поля ${json.keys().asSequence().toList()}")
            return null
        }
        val token = user.optString("token")
        val phone = user.optString("id").filter { it.isDigit() }.toLongOrNull()
        if (token.length != 32 || phone == null) {
            Log.w(LOG, "привязка $tag: непонятный user, поля ${user.keys().asSequence().toList()}, длина token ${token.length}")
            return null
        }
        Log.i(LOG, "привязка $tag: получена, слот ${json.optString("secondary")}")
        return LinkedAccount(
            phone = phone,
            sessionToken = token.uppercase(),
            tokenType = json.optString("secondary", "0").toIntOrNull() ?: 0,
            firstName = user.optString("firstname"),
            lastName = user.optString("lastname"),
        )
    }

    /** Время сервера (секунды эпохи). */
    fun serverTime(phone: Long): Long {
        val json = call("un/ts?uid=$phone", null)
        val ts = json.optLong("ts", 0L)
        if (ts <= 0) throw PalException(200, "сервер не вернул время")
        return ts
    }

    fun devices(auth: () -> String): List<PalGate> {
        val json = call("devices", auth)
        val arr = json.optJSONArray("devices") ?: return emptyList()
        val out = ArrayList<PalGate>()
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            val id = d.optString("id")
            if (id.isBlank()) continue
            val address = d.optString("address").trim()
            for (n in 1..2) {
                // как DataBaseManager.addGates в PalGate: реле — это ворота, если пользователю дан к нему доступ
                // (outputN = true); у парковочных LPR-устройств «park…» первое реле есть всегда
                val allowed = d.optBoolean("output$n", false) || (n == 1 && id.startsWith("park"))
                if (!allowed) continue
                val name = d.optString("customName$n").trim().ifBlank { d.optString("name$n").trim() }
                    .ifBlank { d.optString("displayName").trim() }.ifBlank { id }
                out += PalGate(
                    deviceId = id,
                    output = n,
                    name = name,
                    address = address,
                    icon = d.optString("output${n}Icon").ifBlank { "barrier" },
                    color = d.optString("output${n}Color"),
                )
            }
        }
        return out
    }

    /**
     * Открыть реле. Возвращает путь, по которому сервер ответил «ok». [onRoute] зовётся перед каждой попыткой —
     * чтобы показать «пробую резервный путь». Токен на каждую попытку свой: он привязан ко времени.
     *
     * Если команда ушла, а ответ потерялся, сами её не повторяем: ворота, скорее всего, уже едут, и второй импульс
     * может их остановить. Человек видит «Ошибку» и ворота — и решает сам.
     */
    fun openGate(auth: () -> String, deviceId: String, output: Int, onRoute: (PalRoute) -> Unit = {}): PalRoute {
        var used = PalRoute.DIRECT
        call("device/$deviceId/open-gate?openBy=100&outputNum=$output", auth, once = true) { used = it; onRoute(it) }
        return used
    }

    /** Имена слотов связанных устройств (для экрана настроек). */
    fun linkStatus(auth: () -> String): JSONObject = call("secondary/status", auth)

    // ---------------------------------------------------------------------------------------------

    private val dnsPool = Executors.newCachedThreadPool { r -> Thread(r, "pal-dns").apply { isDaemon = true } }
    private var dnsLookup: Future<Array<InetAddress>>? = null

    /**
     * Android не ограничивает время DNS-запроса, а connectTimeout начинает тикать только после него. Если трафик идёт
     * через VPN и туннель умер, getaddrinfo висит минутами и запрос «зависает» без ошибки. Поэтому имя резолвим сами
     * с жёстким пределом. Удачный ответ кладётся в кэш netd, и HttpURLConnection следом получает его мгновенно. Пока
     * прежний зависший запрос не вернулся, новый не запускаем, а ждём его же.
     */
    private fun resolveHost() {
        val lookup = synchronized(this) {
            dnsLookup?.takeIf { !it.isDone }
                ?: dnsPool.submit<Array<InetAddress>> { InetAddress.getAllByName(HOST) }.also { dnsLookup = it }
        }
        try {
            lookup.get(DNS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw PalException(0, "DNS не отвечает", e)
        } catch (e: ExecutionException) {
            throw PalException(0, "нет связи с сервером PalGate", e.cause)
        }
    }

    /** Один HTTP-запрос по выбранному пути: код ответа и тело. Любая сетевая беда — PalException с кодом 0. */
    private fun fetch(route: PalRoute, path: String, token: String?, readTimeoutMs: Int): Pair<Int, ByteArray> {
        // через прокси имя резолвит он сам, свой DNS не нужен (и как раз может быть тем, что сломалось)
        if (route == PalRoute.DIRECT) resolveHost()
        return get(URL(BASE + path), reserveProxy.takeIf { route == PalRoute.RESERVE }, token, readTimeoutMs)
    }

    internal fun get(url: URL, proxy: Proxy?, token: String?, readTimeoutMs: Int): Pair<Int, ByteArray> {
        val c = (if (proxy != null) url.openConnection(proxy) else url.openConnection()) as HttpURLConnection
        c.connectTimeout = CONNECT_TIMEOUT_MS
        c.readTimeout = readTimeoutMs
        c.useCaches = false
        c.setRequestProperty("User-Agent", USER_AGENT)
        c.setRequestProperty("Accept", "application/json")
        // соединение каждый раз новое: старое из запаса могло умереть вместе со связью, и тогда «соединились» ниже
        // ничего бы не значило
        c.setRequestProperty("Connection", "close")
        if (token != null) c.setRequestProperty("x-bt-token", token)
        try {
            try {
                c.connect() // вместе с TLS, но без самого запроса: не вышло — сервер его точно не видел
            } catch (e: IOException) {
                throw PalException(0, "нет связи с сервером PalGate", e)
            }
            val code = try {
                c.responseCode
            } catch (e: IOException) {
                throw PalException(0, "нет ответа от PalGate", e, maybeSent = true)
            }
            val body = try {
                (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() }
            } catch (e: IOException) {
                throw PalException(0, "обрыв связи с сервером PalGate", e, maybeSent = true)
            } ?: ByteArray(0)
            return code to body
        } finally {
            c.disconnect()
        }
    }

    private fun parse(response: Pair<Int, ByteArray>): JSONObject {
        val (code, bytes) = response
        val json = try {
            JSONObject(bytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            if (code !in 200..299) throw PalException(code, "HTTP $code")
            throw PalException(code, "непонятный ответ сервера")
        }
        // как в PalGate: успех решает только status == "ok"; поле err бывает заполнено и при успехе
        // (ответ привязки приходит с err = "success")
        val status = json.optString("status")
        if (code !in 200..299 || (status.isNotEmpty() && status != "ok")) {
            val msg = json.optString("msg").ifBlank { json.optString("err") }.ifBlank { "HTTP $code" }
            throw PalException(if (code in 200..299) 200 else code, msg)
        }
        return json
    }

    /** JSON-запрос с переходом на резервный путь. [token] зовётся заново на каждую попытку. */
    private fun call(
        path: String,
        token: (() -> String)?,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
        once: Boolean = false,
        onRoute: (PalRoute) -> Unit = {},
    ): JSONObject = routed(onRoute, once) { route -> parse(fetch(route, path, token?.invoke(), readTimeoutMs)) }
}
