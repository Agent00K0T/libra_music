package ru.libra.music.widget

import ru.libra.music.tr
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import ru.libra.music.AppContext
import ru.libra.music.Prefs
import ru.libra.music.R
import ru.libra.music.data.Api
import ru.libra.music.data.Session
import ru.libra.music.data.WidgetPeriod
import ru.libra.music.data.json
import java.time.LocalDate

/**
 * Виджет статистики: сегодня / неделя / месяц / всё время (нажатие — следующий период).
 * Данные обновляются по событиям: после отправки прослушиваний, при открытии приложения и по нажатию —
 * без периодического опроса (updatePeriodMillis = 0).
 */
class StatsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        AppContext.context = context.applicationContext
        render(context)
        refresh()
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = render(context)

    override fun onReceive(context: Context, intent: Intent) {
        AppContext.context = context.applicationContext
        if (intent.action == ACTION_PERIOD) {
            val i = (PERIODS.indexOf(Prefs.get("widget_period") ?: "today") + 1) % PERIODS.size
            Prefs.set("widget_period", PERIODS[i])
            render(context)
            refresh()
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_PERIOD = "ru.libra.music.WIDGET_PERIOD"
        val PERIODS = listOf("today", "week", "month", "all")
        private val TITLES get() = mapOf("today" to "Сегодня".tr("Today"), "week" to "Неделя".tr("Week"), "month" to "Месяц".tr("Month"), "all" to "Всё время".tr("All time"))
        private val ser = MapSerializer(String.serializer(), WidgetPeriod.serializer())

        /** Забрать свежие цифры с сервера и перерисовать (вызывать после событий). */
        fun refresh() {
            val session = Session.load() ?: return
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { Api(session).widgetStats() }.onSuccess { data ->
                    Prefs.set("widget_data", json.encodeToString(ser, data))
                    Prefs.set("widget_date", LocalDate.now().toString())
                    render(AppContext.context)
                }
            }
        }

        fun render(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, StatsWidget::class.java))
            if (ids.isEmpty()) return
            val period = Prefs.get("widget_period") ?: "today"
            val data = Prefs.get("widget_data")?.let { runCatching { json.decodeFromString(ser, it) }.getOrNull() }
            var p = data?.get(period) ?: WidgetPeriod()
            // наступил новый день, а свежих данных ещё нет — «сегодня» начинается с нуля
            if (period == "today" && Prefs.get("widget_date") != LocalDate.now().toString()) p = WidgetPeriod(streakDays = p.streakDays)
            for (id in ids) {
                val w = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val layout = if (w < 200) R.layout.widget_stats_small else R.layout.widget_stats_wide
                val v = RemoteViews(context.packageName, layout)
                v.setTextViewText(R.id.period, TITLES[period])
                v.setTextViewText(R.id.minutes, p.minutes.toInt().toString())
                v.setTextViewText(R.id.minutes_unit, " мин".tr(" min"))
                if (layout == R.layout.widget_stats_wide) {
                    v.setTextViewText(R.id.streak, p.streakDays.toString())
                    v.setTextViewText(R.id.streak_title, "дней подряд".tr("days in a row"))
                    v.setTextViewText(R.id.artist_title, "самый популярный".tr("top artist"))
                    v.setTextViewText(R.id.artist, p.topArtist ?: "—")
                }
                val tap = PendingIntent.getBroadcast(context, 0, Intent(context, StatsWidget::class.java).setAction(ACTION_PERIOD),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                v.setOnClickPendingIntent(R.id.root, tap)
                manager.updateAppWidget(id, v)
            }
        }
    }
}
