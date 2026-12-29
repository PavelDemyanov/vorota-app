package app.vorota.data

/**
 * Не больше одной команды одним воротам — откуда бы ни нажимали: карточка, виджет или кнопка поверх окон.
 * Вторая не уйдёт, пока ждём ответа на первую, и ещё [OPENED_HOLD_MS] после удачи: створка в это время едет, и
 * повторный импульс может её остановить. После ошибки можно нажать сразу.
 */
class OpenGuard(private val now: () -> Long) {
    private val opening = HashSet<String>()
    private val openedAt = HashMap<String, Long>()

    /** Занять ворота под команду; проверка и отметка — одним шагом. false — нажатие лишнее. */
    @Synchronized
    fun start(key: String): Boolean = !blocked(key) && opening.add(key)

    @Synchronized
    fun finish(key: String, opened: Boolean) {
        opening -= key
        if (opened) openedAt[key] = now()
    }

    /** Прямо сейчас ждём ответа сервера. */
    @Synchronized
    fun isOpening(key: String): Boolean = key in opening

    @Synchronized
    fun blocked(key: String): Boolean = key in opening || openedAt[key]?.let { now() - it < OPENED_HOLD_MS } == true

    companion object {
        /** Столько же на карточке горит «Открыто». */
        const val OPENED_HOLD_MS = 4_000L
    }
}
