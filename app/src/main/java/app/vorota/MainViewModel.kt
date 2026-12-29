package app.vorota

import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.vorota.data.Accent
import app.vorota.data.GateController
import app.vorota.data.GateKind
import app.vorota.data.GateSlots
import app.vorota.data.GateVisuals
import app.vorota.data.Store
import app.vorota.floating.Floating
import app.vorota.pal.LinkedAccount
import app.vorota.pal.PalApi
import app.vorota.pal.PalException
import app.vorota.pal.PalGate
import app.vorota.pal.PalRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

sealed interface OpenStatus {
    data object Idle : OpenStatus
    /** Открываем; [reserve] — прямой путь не ответил, пробуем резервный. */
    data class Busy(val reserve: Boolean = false) : OpenStatus
    /** Сервер подтвердил; [reserve] — через резервный путь. */
    data class Done(val reserve: Boolean = false) : OpenStatus
    data class Failed(val message: String) : OpenStatus
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)

    var account by mutableStateOf<LinkedAccount?>(store.account)
        private set
    var gates by mutableStateOf(store.gates)
        private set
    var accents by mutableStateOf(GateVisuals.accents(gates))
        private set
    val status = mutableStateMapOf<String, OpenStatus>()
    val lastOpened = mutableStateMapOf<String, Long>()

    var refreshing by mutableStateOf(false)
        private set
    var banner by mutableStateOf<String?>(null)
        private set

    // привязка
    var qr by mutableStateOf<Bitmap?>(null)
        private set
    var linkMessage by mutableStateOf<String?>(null)
        private set
    private var linkJob: Job? = null
    private val linked = AtomicBoolean(false)

    /** Телефон привязку прислал, грузим ворота. */
    var linking by mutableStateOf(false)
        private set

    // настройки виджета
    var widgetLeft by mutableStateOf(store.widgetGate(0)?.key)
        private set
    var widgetRight by mutableStateOf(store.widgetGate(1)?.key)
        private set
    var floatOn by mutableStateOf(store.floatOn)
        private set
    var floatAllowed by mutableStateOf(Floating.canShow(app))
        private set

    fun chooseFloating(on: Boolean) {
        Floating.set(getApplication(), on)
        floatOn = on
    }

    /** Выключатель есть и в настройках Screenmate, а разрешение дают на системном экране — перечитать всё. */
    fun syncFloating() {
        floatOn = store.floatOn
        floatAllowed = Floating.canShow(getApplication())
        Floating.apply(getApplication())
    }

    var widgetCompact by mutableStateOf(store.widgetCompact)
        private set

    fun chooseWidgetSize(compact: Boolean) {
        store.widgetCompact = compact
        widgetCompact = compact
    }

    init {
        gates.forEach { lastOpened[it.key] = store.lastOpened(it) }
        if (account == null) {
            Log.i("Vorota", "keystore: " + if (store.keystoreWorks()) "ok" else "НЕ РАБОТАЕТ")
            startLinking()
        } else {
            refresh(silent = true)
        }
    }

    // ---- привязка --------------------------------------------------------------------------------

    /**
     * Один QR показываем до [QR_SHOW_MS], а ответ ждём по нему и по прежним кодам [QR_WAIT_MS] с их создания: после
     * сканирования на телефоне ещё выбирают место и вводят имя, и это бывает дольше пары минут. Коды лежат в
     * настройках, так что перезапуск процесса (и перезагрузка бокса) ожидание не обрывает — QR остаётся тем же.
     */
    fun startLinking(fresh: Boolean = false) {
        linkJob?.cancel()
        linked.set(false)
        linkJob = viewModelScope.launch(Dispatchers.IO) {
            if (fresh) store.addLinkId(UUID.randomUUID().toString(), QR_WAIT_MS)
            val pollers = HashMap<String, Job>()
            var shown: String? = null
            while (isActive && account == null) {
                var ids = store.linkIds(QR_WAIT_MS)
                if (ids.lastOrNull()?.let { System.currentTimeMillis() - it.second < QR_SHOW_MS } != true) {
                    store.addLinkId(UUID.randomUUID().toString(), QR_WAIT_MS)
                    ids = store.linkIds(QR_WAIT_MS)
                }
                val current = ids.last().first
                if (shown != current) {
                    try {
                        qr = null
                        qr = PalApi.linkQr(current)
                        shown = current
                        linkMessage = null
                    } catch (e: Exception) {
                        linkMessage = if (e is PalException && e.httpCode == 0) {
                            "Нет связи с сервером PalGate. Проверьте интернет и VPN на боксе — пробую снова…"
                        } else {
                            GateController.describe(e)
                        }
                        delay(5_000)
                        continue
                    }
                }
                for ((id, createdAt) in ids) {
                    if (pollers[id]?.isActive == true) continue
                    pollers[id] = launch { waitForLink(id, createdAt + QR_WAIT_MS) }
                }
                delay(5_000)
            }
        }
    }

    /** Долгий опрос одного кода привязки до [until]. Сервер держит запрос открытым, пока телефон не ответит. */
    private suspend fun waitForLink(id: String, until: Long) {
        while (currentCoroutineContext().isActive && account == null && System.currentTimeMillis() < until) {
            val started = System.currentTimeMillis()
            val acc = try {
                PalApi.pollLink(id)
            } catch (e: Exception) {
                Log.i("Vorota", "привязка ${id.take(8)}: ${e.message}")
                delay(5_000)
                null
            }
            if (acc != null) {
                if (linked.compareAndSet(false, true)) onLinked(acc)
                return
            }
            // сервер ответил сразу «ещё нет» — не долбим его чаще раза в 3 с
            val spent = System.currentTimeMillis() - started
            if (spent < 3_000) delay(3_000 - spent)
        }
    }

    private suspend fun onLinked(acc: LinkedAccount) {
        linking = true
        try {
            val list = GateController.completeLink(getApplication(), acc)
            store.clearLinkIds()
            withContext(Dispatchers.Main) {
                applyGates(list)
                account = acc
                banner = null
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                account = store.account
                linking = false
                if (account == null) {
                    linked.set(false)
                    linkMessage = "Привязка не сохранилась: ${GateController.describe(e)}"
                } else {
                    store.clearLinkIds()
                    banner = "Привязка есть, но список ворот не загрузился: ${GateController.describe(e)}"
                }
            }
        }
    }

    fun unlink() {
        store.clearAll()
        account = null
        applyGates(emptyList())
        status.clear()
        GateSlots.changed(getApplication())
        syncFloating() // clearAll стёр и выбор «кнопки поверх окон»
        startLinking(fresh = true)
    }

    // ---- ворота ----------------------------------------------------------------------------------

    fun refresh(silent: Boolean = false) {
        if (refreshing || demo) return
        refreshing = true
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { GateController.refreshGates(getApplication()) }
                applyGates(list)
                banner = null
            } catch (e: Exception) {
                if (!silent || gates.isEmpty()) banner = "Не удалось обновить список: ${GateController.describe(e)}"
            } finally {
                refreshing = false
            }
        }
    }

    /** Номер последнего нажатия по каждым воротам: результат старого нажатия не затирает новое. */
    private val attempts = HashMap<String, Int>()

    fun open(gate: PalGate) {
        if (status[gate.key] is OpenStatus.Busy) return
        if (demo) return demoOpen(gate)
        if (GateController.isBlocked(gate)) return // уже открываем или только что открыли, откуда бы ни нажали
        val attempt = (attempts[gate.key] ?: 0) + 1
        attempts[gate.key] = attempt
        status[gate.key] = OpenStatus.Busy()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    GateController.open(getApplication(), gate) { route ->
                        if (route == PalRoute.RESERVE) status[gate.key] = OpenStatus.Busy(reserve = true)
                    }
                }
            }
            if (attempts[gate.key] != attempt) return@launch
            val shown = result.fold(
                onSuccess = { route ->
                    lastOpened[gate.key] = System.currentTimeMillis()
                    OpenStatus.Done(reserve = route == PalRoute.RESERVE)
                },
                onFailure = { OpenStatus.Failed(GateController.describe(it)) },
            )
            status[gate.key] = shown
            // «Ошибка» висит дольше: человек у шлагбаума должен успеть её увидеть и нажать ещё раз
            delay(if (shown is OpenStatus.Done) 4_000 else ERROR_HOLD_MS)
            if (attempts[gate.key] == attempt) status[gate.key] = OpenStatus.Idle
        }
    }

    fun setWidgetGate(slot: Int, gate: PalGate) {
        store.setWidgetGate(slot, gate)
        widgetLeft = store.widgetGate(0)?.key
        widgetRight = store.widgetGate(1)?.key
        GateSlots.changed(getApplication())
    }

    fun renameGate(gate: PalGate, name: String) {
        if (demo) return updateDemo(gate) { it.copy(name = name.trim().ifEmpty { it.palName }) }
        store.setGateName(gate, name)
        applyGates(store.gates)
        GateSlots.changed(getApplication())
    }

    fun setGateKind(gate: PalGate, kind: GateKind?) {
        if (demo) return updateDemo(gate) { it.copy(kind = kind?.key) }
        store.setGateKind(gate, kind?.key)
        applyGates(store.gates)
        GateSlots.changed(getApplication())
    }

    private fun updateDemo(gate: PalGate, change: (PalGate) -> PalGate) {
        gates = gates.map { if (it.key == gate.key) change(it) else it }
        accents = GateVisuals.accents(gates)
    }

    fun dismissBanner() {
        banner = null
    }

    private fun applyGates(list: List<PalGate>) {
        gates = list
        accents = GateVisuals.accents(list)
        list.forEach { lastOpened[it.key] = store.lastOpened(it) }
        widgetLeft = store.widgetGate(0)?.key
        widgetRight = store.widgetGate(1)?.key
    }

    fun accentOf(gate: PalGate): Accent = accents[gate.key] ?: Accent.VIOLET

    /**
     * Только для debug-сборки (`am start … --ez demo true`): выдуманные ворота без сети, чтобы посмотреть
     * вёрстку до привязки. Ничего не сохраняет и в облако не ходит.
     */
    var demo = false
        private set

    fun enableDemo() {
        if (demo) return
        demo = true
        linkJob?.cancel()
        account = LinkedAccount(79000000000L, "0".repeat(32), 2, "Демо", "режим")
        val list = listOf(
            PalGate("3G000000001", 1, "Въезд", "ул. Примерная, 1", "barrier", ""),
            PalGate("3G000000002", 1, "Паркинг", "", "garage", ""),
        )
        gates = list
        accents = GateVisuals.accents(list)
        lastOpened[list[0].key] = System.currentTimeMillis() - 7 * 60_000
        widgetLeft = list[0].key
        widgetRight = list[1].key
    }

    private fun demoOpen(gate: PalGate) {
        status[gate.key] = OpenStatus.Busy()
        viewModelScope.launch {
            delay(1_500)
            val shown = if (gate.output == 1 && gate.name.contains("Паркинг")) OpenStatus.Failed("Нет связи") else OpenStatus.Done()
            if (shown is OpenStatus.Done) lastOpened[gate.key] = System.currentTimeMillis()
            status[gate.key] = shown
            delay(4_000)
            if (status[gate.key] == shown) status[gate.key] = OpenStatus.Idle
        }
    }

    override fun onCleared() {
        linkJob?.cancel()
    }

    private companion object {
        const val QR_SHOW_MS = 10 * 60_000L
        const val QR_WAIT_MS = 20 * 60_000L
        const val ERROR_HOLD_MS = 30_000L
    }
}
