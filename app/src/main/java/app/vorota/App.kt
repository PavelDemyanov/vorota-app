package app.vorota

import android.app.Application
import app.vorota.pal.PalApi

/** Общая инициализация процесса — и для экрана, и для виджета. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        PalApi.init(this)
    }
}
