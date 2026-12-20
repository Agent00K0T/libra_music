package ru.libra.music

import android.app.Application
import ru.libra.music.widget.StatsWidget

class LibraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppContext.context = applicationContext
        Language.onChanged = { StatsWidget.render(applicationContext) }
    }
}
