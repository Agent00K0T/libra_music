package ru.libra.music

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import ru.libra.music.ui.AppState
import java.awt.event.MouseEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowAdapter

fun main() {
    // одно окно: если приложение уже открыто — показать его и выйти
    if (ru.libra.music.player.Mpris.raiseRunning()) return
    // AWT не стирает фон окна при изменении размера (иначе новый край мелькает белым)
    System.setProperty("sun.awt.noerasebackground", "true")
    setWindowClass("libra-music")
    ru.libra.music.ui.NoctaliaTheme.start()
    ru.libra.music.offline.Offline.install()
    ru.libra.music.player.Mpris.start()
    application {
        // ошибка в окне: стек — в ~/.cache/libra-music/crash.log (стандартный обработчик Compose его не сохраняет)
        @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.window.LocalWindowExceptionHandlerFactory provides
                androidx.compose.ui.window.WindowExceptionHandlerFactory { w ->
                    val default = androidx.compose.ui.window.DefaultWindowExceptionHandlerFactory.exceptionHandler(w)
                    androidx.compose.ui.window.WindowExceptionHandler { e -> logCrash(e); default.onException(e) }
                },
        ) {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Libra Music",
            state = rememberWindowState(width = 1280.dp, height = 820.dp),
            onPreviewKeyEvent = { e ->
                // «Назад»: Esc или Alt+←; «Вперёд»: Alt+→
                if (e.type != KeyEventType.KeyDown) false
                else if (e.key == Key.Escape || (e.isAltPressed && e.key == Key.DirectionLeft)) AppState.doBack()
                else if (e.isAltPressed && e.key == Key.DirectionRight) AppState.doForward()
                else false
            },
        ) {
            // подложка окна тёмная (до первого кадра и при выходе — не белая вспышка)
            window.background = java.awt.Color(0x12, 0x14, 0x12)
            // и у всех панелей внутри: при увеличении окна новый край до кадра Compose заливался их светлым
            // фоном по умолчанию (белые полосы по краю)
            darkenBackground(window, window.background)
            androidx.compose.runtime.DisposableEffect(Unit) {
                // боковые кнопки мыши «назад» и «вперёд»: в X11 это кнопки 8 и 9, AWT вычитает из номеров больше 5
                // двойку (4, 5 — колесо) — приходят 6 и 7. AWT 4 и 5 — горизонтальная прокрутка, их не трогать
                val mouse = java.awt.Toolkit.getDefaultToolkit()
                val listener = java.awt.event.AWTEventListener { ev ->
                    if (ev is MouseEvent && ev.id == MouseEvent.MOUSE_RELEASED) when (ev.button) {
                        6 -> AppState.doBack()
                        7 -> AppState.doForward()
                    }
                }
                mouse.addAWTEventListener(listener, java.awt.AWTEvent.MOUSE_EVENT_MASK)
                val visibility = object : WindowAdapter() {
                    override fun windowIconified(e: WindowEvent) { WindowVisibility.onChange?.invoke(false) }
                    override fun windowDeiconified(e: WindowEvent) { WindowVisibility.onChange?.invoke(true) }
                }
                window.addWindowListener(visibility)
                val prevDropTarget = window.dropTarget
                window.dropTarget = object : java.awt.dnd.DropTarget() {
                    private fun hasFiles(ev: java.awt.dnd.DropTargetDragEvent) =
                        ev.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor)
                    override fun dragEnter(dtde: java.awt.dnd.DropTargetDragEvent) {
                        if (hasFiles(dtde)) { dtde.acceptDrag(java.awt.dnd.DnDConstants.ACTION_COPY); AppState.dragFilesHover = true }
                        else dtde.rejectDrag()
                    }
                    override fun dragOver(dtde: java.awt.dnd.DropTargetDragEvent) {
                        if (hasFiles(dtde)) { dtde.acceptDrag(java.awt.dnd.DnDConstants.ACTION_COPY); AppState.dragFilesHover = true }
                        else dtde.rejectDrag()
                    }
                    override fun dragExit(dte: java.awt.dnd.DropTargetEvent) { AppState.dragFilesHover = false }
                    override fun drop(dtde: java.awt.dnd.DropTargetDropEvent) {
                        AppState.dragFilesHover = false
                        if (!dtde.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor)) {
                            dtde.rejectDrop(); return
                        }
                        dtde.acceptDrop(java.awt.dnd.DnDConstants.ACTION_COPY)
                        @Suppress("UNCHECKED_CAST")
                        val dropped = (dtde.transferable.getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor) as? List<java.io.File>)
                            .orEmpty()
                            .filter { it.isFile }
                            .map { ru.libra.music.ui.PickedFile(it, it.name, it.length()) }
                        dtde.dropComplete(true)
                        if (dropped.isNotEmpty()) {
                            AppState.open(ru.libra.music.ui.Screen.Downloads)
                            ru.libra.music.ui.LocalUpload.startFiles(dropped)
                        }
                    }
                }
                onDispose {
                    window.dropTarget = prevDropTarget
                    mouse.removeAWTEventListener(listener)
                    window.removeWindowListener(visibility)
                }
            }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                ru.libra.music.player.Mpris.onRaise = {
                    window.isMinimized = false
                    window.toFront()
                    window.requestFocus()
                }
                ru.libra.music.player.Mpris.onQuit = ::exitApplication
            }
            App()
        }
        }
    }
}

/** Задать фон [c] компоненту и всем вложенным в него. */
private fun darkenBackground(c: java.awt.Component, color: java.awt.Color) {
    c.background = color
    if (c is java.awt.Container) c.components.forEach { darkenBackground(it, color) }
}

/** Дописать стек ошибки в ~/.cache/libra-music/crash.log и в stderr. */
private fun logCrash(e: Throwable) {
    e.printStackTrace()
    runCatching {
        val f = java.io.File(System.getProperty("user.home"), ".cache/libra-music/crash.log")
        f.parentFile.mkdirs()
        f.appendText("=== ${java.time.LocalDateTime.now()}\n" + e.stackTraceToString() + "\n")
    }
}

/**
 * Имя окна (класс X11 = app_id у XWayland) для панели, правил окон и ярлыка (StartupWMClass в .desktop).
 * В AWT его не задать настройкой: только полем XToolkit (приём из IntelliJ и других Java-программ).
 * Нужен --add-opens java.desktop/sun.awt.X11 (build.gradle.kts, jvmArgs).
 */
private fun setWindowClass(name: String) {
    runCatching {
        val tk = java.awt.Toolkit.getDefaultToolkit()
        val f = tk.javaClass.getDeclaredField("awtAppClassName")
        f.isAccessible = true
        f.set(tk, name)
    }
}
