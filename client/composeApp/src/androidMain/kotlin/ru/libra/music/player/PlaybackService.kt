package ru.libra.music.player

import ru.libra.music.tr
import ru.libra.music.ui.AppState
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.Futures
import com.google.common.collect.ImmutableList
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionCommand
import androidx.media3.session.CommandButton
import android.os.Bundle
import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.session.MediaSessionService
import ru.libra.music.MainActivity

private const val SESSION_ART_PX = 512

/** Фоновое воспроизведение: уведомление с кнопками, экран блокировки, гарнитура, Bluetooth. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val commandStar = SessionCommand("libra.star", Bundle.EMPTY)
    private val commandRepeat = SessionCommand("libra.repeat", Bundle.EMPTY)

    /** Дополнительные кнопки: шторка ставит первую слева от «Назад», вторую справа от «Вперёд», поэтому порядок важен. */
    private fun buttons(): ImmutableList<CommandButton> {
        val st = PlayerController.state.value
        val starred = st.current?.isStarred == true
        val repeatIcon = when (st.repeat) {
            RepeatMode.OFF -> CommandButton.ICON_REPEAT_OFF
            RepeatMode.ALL -> CommandButton.ICON_REPEAT_ALL
            RepeatMode.ONE -> CommandButton.ICON_REPEAT_ONE
        }
        return ImmutableList.of(
            CommandButton.Builder(repeatIcon).setDisplayName("Повтор".tr("Repeat"))
                .setSessionCommand(commandRepeat).setSlots(CommandButton.SLOT_OVERFLOW).build(),
            CommandButton.Builder(if (starred) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setDisplayName(if (starred) "Убрать из «Любимого»".tr("Remove from favorites") else "В «Любимое»".tr("Add to favorites"))
                .setSessionCommand(commandStar).setSlots(CommandButton.SLOT_OVERFLOW).build(),
        )
    }

    private val callback = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(commandStar).add(commandRepeat).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands).setMediaButtonPreferences(buttons()).build()
        }

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                commandStar.customAction -> PlayerController.state.value.current?.let { AppState.toggleStar(it) }
                commandRepeat.customAction -> PlayerController.cycleRepeat()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    override fun onCreate() {
        super.onCreate()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // картинка для шторки и экрана блокировки — не больше 512 px: система копирует её на главном потоке
        // при каждой смене трека, и картинка 1500 px (9–10 МБ) давала заметный рывок
        val artwork = CacheBitmapLoader(DataSourceBitmapLoader(DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get(),
            DefaultDataSource.Factory(this), null, SESSION_ART_PX))
        // оборачиваем ExoPlayer: внутри у него только [текущий, следующий], поэтому переключение
        // «назад»/«вперёд» из шторки и с гарнитуры отправляем напрямую в очередь PlayerController
        val sessionPlayer = object : ForwardingPlayer(ExoHolder.player) {
            private fun canPrev() = PlayerController.state.value.let { it.index > 0 || it.queue.isNotEmpty() }
            private fun canNext() = PlayerController.state.value.let { it.index + 1 < it.queue.size || it.repeat == RepeatMode.ALL }

            override fun getAvailableCommands(): Player.Commands {
                val b = super.getAvailableCommands().buildUpon()
                if (canPrev()) {
                    b.add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    b.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                }
                if (canNext()) {
                    b.add(Player.COMMAND_SEEK_TO_NEXT)
                    b.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                }
                return b.build()
            }

            override fun isCommandAvailable(command: Int): Boolean = when (command) {
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> canPrev()
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> canNext()
                else -> super.isCommandAvailable(command)
            }

            override fun hasPreviousMediaItem(): Boolean = canPrev()
            override fun hasNextMediaItem(): Boolean = canNext()

            override fun seekToPrevious() = PlayerController.previous()
            override fun seekToPreviousMediaItem() = PlayerController.previous()
            override fun seekToNext() = PlayerController.next()
            override fun seekToNextMediaItem() = PlayerController.next()
        }
        session = MediaSession.Builder(this, sessionPlayer).setSessionActivity(open).setCallback(callback)
            .setBitmapLoader(artwork).build()
        // значки в уведомлении следуют за треком и режимом повтора
        scope.launch {
            PlayerController.state.map { (it.current?.isStarred == true) to it.repeat }.distinctUntilChanged().collect {
                session?.setMediaButtonPreferences(buttons())
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!ExoHolder.player.playWhenReady) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        session?.release()
        session = null
        super.onDestroy()
    }
}
