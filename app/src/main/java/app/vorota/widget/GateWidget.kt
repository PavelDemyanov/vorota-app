package app.vorota.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import app.vorota.MainActivity
import app.vorota.R
import app.vorota.data.GateSlots
import app.vorota.data.GateSlots.Kind
import app.vorota.data.GateVisuals
import app.vorota.data.Store

/**
 * Виджет рабочего стола: две кнопки — левые и правые ворота (выбираются в настройках приложения).
 * Нажатие открывает ворота прямо из виджета, без запуска приложения; результат видно на самой кнопке.
 *
 * Два варианта: обычный 4×1 (кнопки с подписями) и [GateWidgetCompact] 2×1 (только круглые значки). Оба на
 * Android 12+ перестраиваются по размеру: если растянуть компактный — станет обычным, и наоборот.
 */
open class GateWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, manager, ids, compactByDefault = this is GateWidgetCompact)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_OPEN -> {
                val slot = intent.getIntExtra(EXTRA_SLOT, -1)
                if (slot in 0..1) {
                    // goAsync даёт ресиверу не больше ~60 с; само нажатие ограничено OPEN_DEADLINE_MS (30 с), а
                    // «Ошибку» и «Открыто» GateSlots держит уже после finish(), своим потоком и будильником
                    val pending = goAsync()
                    if (!GateSlots.open(context, slot) { pending.finish() }) pending.finish()
                }
                return
            }
            ACTION_FAILSAFE -> {
                GateSlots.clearExpired(context.applicationContext)
                return
            }
        }
        super.onReceive(context, intent)
    }

    companion object {
        private const val ACTION_OPEN = "app.vorota.widget.OPEN"
        /** Будильник [GateSlots]: вернуть кнопкам обычный вид, если процесс умер, не дождавшись. */
        const val ACTION_FAILSAFE = "app.vorota.widget.FAILSAFE"
        private const val EXTRA_SLOT = "slot"

        private val providers = listOf(GateWidget::class.java to false, GateWidgetCompact::class.java to true)

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            for ((cls, compact) in providers) {
                val ids = manager.getAppWidgetIds(ComponentName(context, cls))
                if (ids.isNotEmpty()) render(context, manager, ids, compact)
            }
        }

        /** Попросить лаунчер поставить виджет на рабочий стол (Android 8+, если лаунчер умеет). */
        fun requestPin(context: Context, compact: Boolean): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            if (!manager.isRequestPinAppWidgetSupported) return false
            val cls = if (compact) GateWidgetCompact::class.java else GateWidget::class.java
            return manager.requestPinAppWidget(ComponentName(context, cls), null, null)
        }

        /** С этой ширины (dp) — кнопки с подписями, ýже — только значки. На боксе 2 клетки ≈ 230 dp, 3 ≈ 350. */
        private const val WIDE_FROM_DP = 300f

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray, compactByDefault: Boolean) {
            val store = Store(context)
            val views = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                RemoteViews(
                    mapOf(
                        SizeF(100f, 60f) to build(context, store, compact = true),
                        SizeF(WIDE_FROM_DP, 60f) to build(context, store, compact = false),
                    )
                )
            } else {
                build(context, store, compactByDefault)
            }
            for (id in ids) manager.updateAppWidget(id, views)
        }

        private fun build(context: Context, store: Store, compact: Boolean): RemoteViews {
            val linked = store.account != null
            val accents = GateVisuals.accents(store.gates)
            val views = RemoteViews(context.packageName, if (compact) R.layout.widget_gates_compact else R.layout.widget_gates)
            for (slot in 0..1) {
                val gate = store.widgetGate(slot)
                val ids4 = SlotIds.of(slot)
                val state = GateSlots.state(slot, gate)
                val accent = gate?.let { accents[it.key] }
                val title = gate?.name ?: if (slot == 0) "Ворота 1" else "Ворота 2"
                val statusText = state?.text ?: when {
                    !linked -> "Нужна привязка"
                    gate == null -> "Не выбрано"
                    else -> "Открыть"
                }

                if (compact) {
                    // без подписей: состояние — цветом круга и значком, имя — для озвучки
                    val bg = when (state?.kind) {
                        Kind.OK -> R.drawable.widget_circle_ok
                        Kind.ERROR -> R.drawable.widget_circle_err
                        else -> accent?.widgetCircle ?: R.drawable.widget_circle_violet
                    }
                    views.setInt(ids4.circle, "setBackgroundResource", bg)
                    views.setViewVisibility(ids4.label, if (state?.kind == Kind.ERROR) View.VISIBLE else View.GONE)
                } else {
                    views.setTextViewText(ids4.name, title)
                    val bg = when (state?.kind) {
                        Kind.OK -> R.drawable.widget_btn_ok
                        Kind.ERROR -> R.drawable.widget_btn_err
                        else -> accent?.widgetBg ?: R.drawable.widget_btn_violet
                    }
                    views.setInt(ids4.button, "setBackgroundResource", bg)
                    views.setTextViewText(ids4.status, statusText)
                    views.setTextColor(ids4.status, if (state?.kind == Kind.ERROR) 0xFFFF8A8A.toInt() else 0xD9FFFFFF.toInt())
                }
                views.setContentDescription(ids4.button, "$title: $statusText")
                views.setImageViewResource(
                    ids4.icon,
                    when (state?.kind) {
                        Kind.OK -> R.drawable.ic_check
                        Kind.ERROR -> R.drawable.ic_warning
                        else -> gate?.let { GateVisuals.icon(it) } ?: R.drawable.ic_gate_swing
                    },
                )
                val busy = state?.kind == Kind.BUSY
                views.setViewVisibility(ids4.icon, if (busy) View.GONE else View.VISIBLE)
                views.setViewVisibility(ids4.progress, if (busy) View.VISIBLE else View.GONE)

                // без привязки кнопка просто открывает приложение (activity-интент: запуск окна из
                // фонового ресивера Android 10+ не пропустит). Нажатия обоих вариантов ловит GateWidget.
                val pi = if (linked && gate != null) {
                    val intent = Intent(context, GateWidget::class.java)
                        .setAction(ACTION_OPEN)
                        .putExtra(EXTRA_SLOT, slot)
                    PendingIntent.getBroadcast(
                        context, slot, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                } else {
                    PendingIntent.getActivity(
                        context, 10 + slot,
                        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                }
                views.setOnClickPendingIntent(ids4.button, pi)
            }
            return views
        }
    }

    private data class SlotIds(
        val button: Int, val circle: Int, val icon: Int, val progress: Int, val name: Int, val status: Int, val label: Int,
    ) {
        companion object {
            fun of(slot: Int) = if (slot == 0)
                SlotIds(R.id.btn0, R.id.circle0, R.id.icon0, R.id.progress0, R.id.name0, R.id.status0, R.id.label0)
            else
                SlotIds(R.id.btn1, R.id.circle1, R.id.icon1, R.id.progress1, R.id.name1, R.id.status1, R.id.label1)
        }
    }
}

/** Компактный вариант 2×1: только круглые значки. Вся логика — в [GateWidget]. */
class GateWidgetCompact : GateWidget()
