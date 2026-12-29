package app.vorota.floating

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import app.vorota.R
import app.vorota.data.Store

/**
 * Выключатель кнопок поверх окон. Он есть в двух местах: в настройках приложения и в настройках Screenmate
 * («Экран» → блок SM DASH, личная сборка). Хозяин значения — приложение; для Screenmate копия лежит в
 * Settings.Global [G_BUTTONS] (нужно право WRITE_SECURE_SETTINGS, выдаётся один раз по adb), а оттуда
 * приходит broadcast [ACTION_BUTTONS].
 */
object Floating {
    const val ACTION_BUTTONS = "app.vorota.BUTTONS"
    const val EXTRA_ON = "on"
    const val G_BUTTONS = "vorota_buttons"

    fun isOn(context: Context): Boolean = Store(context).floatOn

    fun canShow(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun set(context: Context, on: Boolean) {
        Store(context).floatOn = on
        apply(context)
    }

    /** Запустить или остановить службу по сохранённому выбору и обновить копию для настроек Screenmate. */
    fun apply(context: Context) {
        val on = isOn(context) && canShow(context) // наружу — то, что есть на экране, а не то, что просили
        runCatching { Settings.Global.putInt(context.contentResolver, G_BUTTONS, if (on) 1 else 0) }
            .onFailure { Log.w("Vorota", "нет WRITE_SECURE_SETTINGS: в настройках Screenmate выключатель не обновится") }
        val service = Intent(context, FloatService::class.java)
        if (on) {
            runCatching { context.startForegroundService(service) }
                .onFailure { Log.e("Vorota", "кнопки поверх окон не запустились", it) }
        } else {
            context.stopService(service)
        }
    }

    /** Системный экран разрешения «Поверх других приложений». */
    fun permissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Загрузка бокса и обновление приложения — вернуть кнопки; команда из настроек Screenmate — переключить. */
class FloatReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Floating.ACTION_BUTTONS ->
                if (intent.hasExtra(Floating.EXTRA_ON)) {
                    val on = intent.getBooleanExtra(Floating.EXTRA_ON, false)
                    Floating.set(context, on)
                    if (on && !Floating.canShow(context)) {
                        Toast.makeText(context, R.string.float_need_permission, Toast.LENGTH_LONG).show()
                    }
                }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Floating.apply(context)
        }
    }
}
