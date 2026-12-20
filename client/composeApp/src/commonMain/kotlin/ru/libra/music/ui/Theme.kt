package ru.libra.music.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.ktx.themeColors
import com.materialkolor.hct.Hct
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.dynamicColorScheme
import ru.libra.music.Prefs

/**
 * Откуда брать «зерно» цвета Material You:
 *  WALLPAPER — системные цвета обоев (Android 12+); в вебе — цвет обоев ПК из Noctalia, если настроен;
 *  COVER     — обложка текущего трека;
 *  CUSTOM    — свой цвет (хранится на сервере, одинаков на всех устройствах).
 */
enum class ThemeSource { WALLPAPER, COVER, CUSTOM }

enum class DarkMode { SYSTEM, LIGHT, DARK, AMOLED }

object ThemeState {
    var source by mutableStateOf(ThemeSource.entries.firstOrNull { it.name == Prefs.get("theme_source") } ?: ThemeSource.WALLPAPER)
    var dark by mutableStateOf(DarkMode.entries.firstOrNull { it.name == Prefs.get("theme_dark") } ?: DarkMode.SYSTEM)
    var customSeed by mutableStateOf(Prefs.get("theme_seed")?.toLongOrNull()?.let { Color(it.toULong()) } ?: Color(0xFF6750A4))
    /** Цвет обоев ПК (Noctalia → сервер), для веба. */
    var wallpaperSeed by mutableStateOf<Color?>(null)
    /** Цвет, вычисленный из обложки текущего трека. */
    var coverSeed by mutableStateOf<Color?>(null)

    fun save() {
        Prefs.set("theme_source", source.name)
        Prefs.set("theme_dark", dark.name)
        Prefs.set("theme_seed", customSeed.value.toLong().toString())
    }
}

/** Системная палитра обоев (Android 12+; ПК — палитра Noctalia), иначе null. */
@Composable
expect fun systemDynamicScheme(dark: Boolean): ColorScheme?

/** Режим «как в системе», если платформа знает его лучше Compose (ПК — режим Noctalia), иначе null. */
@Composable
expect fun platformDarkTheme(): Boolean?

/**
 * Основной цвет обложки. Если обложка почти без цвета (чёрная, серая, белая) — берём её средний
 * нейтральный цвет, а не цвет по умолчанию (иначе у тёмных обложек получался странный фиолетовый).
 */
fun seedFromImage(image: ImageBitmap): Color {
    val px = IntArray(image.width * image.height)
    image.readPixels(px)
    var sr = 0L; var sg = 0L; var sb = 0L; var colorful = 0
    val step = maxOf(1, px.size / 4000)
    var n = 0
    for (k in px.indices step step) {
        val c = px[k]
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        sr += r; sg += g; sb += b; n++
        if (maxOf(r, g, b) - minOf(r, g, b) > 40 && maxOf(r, g, b) > 50) colorful++
    }
    if (n == 0) return Color(0xFF808080)
    // меньше 6% «цветных» пикселей — обложка нейтральная
    if (colorful * 100 / n < 6) return Color((sr / n).toInt(), (sg / n).toInt(), (sb / n).toInt())
    // Используем кандидатов MaterialKolor (MIT): https://github.com/jordond/MaterialKolor
    val candidates = image.themeColors(fallback = Color((sr / n).toInt(), (sg / n).toInt(), (sb / n).toInt()))
    val first = candidates.first()
    val firstChroma = Hct.fromInt(first.toArgb()).chroma
    if (firstChroma >= 35.0) return first

    // Приглушённый фон иногда обгоняет яркую деталь. Меняем выбор только если
    // насыщенный цвет занимает заметную часть картинки, а не случайный пиксель.
    val vivid = candidates.drop(1).filter {
        val chroma = Hct.fromInt(it.toArgb()).chroma
        chroma >= 50.0 && chroma >= firstChroma * 1.8
    }
    if (vivid.isEmpty()) return first
    val hues = vivid.map { rgbHue(it.red, it.green, it.blue) }
    val counts = IntArray(vivid.size)
    for (k in px.indices step step) {
        val c = px[k]
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        if (maxOf(r, g, b) < 128 || maxOf(r, g, b) - minOf(r, g, b) < 70) continue
        val hue = rgbHue(r / 255f, g / 255f, b / 255f)
        hues.forEachIndexed { index, candidateHue ->
            val distance = kotlin.math.abs(hue - candidateHue)
            if (minOf(distance, 360f - distance) <= 45f) counts[index]++
        }
    }
    val best = counts.indices.maxByOrNull { counts[it] } ?: return first
    return if (counts[best] * 100 >= n * 6) vivid[best] else first
}

/** Оттенок RGB для сопоставления кандидата с яркими пикселями обложки. */
private fun rgbHue(r: Float, g: Float, b: Float): Float {
    val max = maxOf(r, g, b); val min = minOf(r, g, b); val delta = max - min
    if (delta == 0f) return 0f
    val h = when (max) {
        r -> (g - b) / delta
        g -> (b - r) / delta + 2f
        else -> (r - g) / delta + 4f
    } * 60f
    return if (h < 0f) h + 360f else h
}

/** Цвет без насыщенности (серый/чёрный/белый) — для него палитра монохромная. */
fun Color.isNeutral(): Boolean = maxOf(red, green, blue) - minOf(red, green, blue) < 0.08f

private val LibraShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(34.dp),
)

private fun libraTypography(): Typography {
    val t = Typography()
    return t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.Bold),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    )
}

/**
 * Палитра из цвета считается один раз и вне главного потока. Плавный переход палитры пересчитывал её на каждом кадре
 * и заставлял заново перекрашиваться всё приложение; плавным остаётся только фон большого плеера.
 */
@Composable
fun rememberSeedScheme(seed: Color, isDark: Boolean, isAmoled: Boolean = false, style: PaletteStyle): ColorScheme {
    var scheme by remember {
        val key = SchemeKey(seed, isDark, isAmoled, style)
        mutableStateOf(schemeCache[key] ?: key.make().also { rememberScheme(key, it) })
    }
    LaunchedEffect(seed, isDark, isAmoled, style) {
        val key = SchemeKey(seed, isDark, isAmoled, style)
        scheme = schemeCache[key] ?: withContext(Dispatchers.Default) { key.make() }.also { rememberScheme(key, it) }
    }
    return scheme
}

/**
 * Тот же кэш палитр, но новая палитра готова в момент смены цвета, а не кадром позже.
 * Нужна фону большого плеера: асинхронный вариант запаздывал в кадре окончания туманного
 * перехода, и фон на кадр возвращался к старому цвету. Расчёт ~5 мс один раз на цвет.
 */
@Composable
fun rememberSeedSchemeSync(seed: Color, isDark: Boolean, isAmoled: Boolean = false, style: PaletteStyle): ColorScheme {
    val key = SchemeKey(seed, isDark, isAmoled, style)
    return remember(key) { schemeCache[key] ?: key.make().also { rememberScheme(key, it) } }
}

private data class SchemeKey(val seed: Color, val dark: Boolean, val amoled: Boolean, val style: PaletteStyle) {
    fun make(): ColorScheme = dynamicColorScheme(seedColor = seed, isDark = dark, isAmoled = amoled, style = style)
}

/**
 * Готовые палитры: расчёт занимает ~5 мс, а обложки повторяются (треки одного альбома, мини-плеер и большой плеер),
 * поэтому повторно он не делается. Кэш трогается только с главного потока; сам расчёт идёт в фоне.
 */
private val schemeCache = LinkedHashMap<SchemeKey, ColorScheme>()
private const val SCHEME_CACHE_SIZE = 64

private fun rememberScheme(key: SchemeKey, scheme: ColorScheme) {
    schemeCache[key] = scheme
    if (schemeCache.size > SCHEME_CACHE_SIZE) schemeCache.remove(schemeCache.keys.first())
}

/** Сколько ждать после закрытия плеера, прежде чем перекрасить приложение: пусть сначала доиграет анимация. */
private const val THEME_AFTER_PLAYER_MS = 400L

@Composable
fun LibraTheme(content: @Composable () -> Unit) {
    val dark = when (ThemeState.dark) {
        DarkMode.SYSTEM -> platformDarkTheme() ?: isSystemInDarkTheme()
        DarkMode.LIGHT -> false
        DarkMode.DARK, DarkMode.AMOLED -> true
    }
    SyncSystemBars(dark)
    val system = if (ThemeState.source == ThemeSource.WALLPAPER) systemDynamicScheme(dark) else null
    val seed = when (ThemeState.source) {
        ThemeSource.COVER -> ThemeState.coverSeed ?: ThemeState.customSeed
        ThemeSource.CUSTOM -> ThemeState.customSeed
        ThemeSource.WALLPAPER -> ThemeState.wallpaperSeed ?: ThemeState.coverSeed ?: ThemeState.customSeed
    }
    // под открытым большим плеером приложения не видно (у плеера свои цвета обложки): перекрашивать его на каждой
    // смене трека незачем — это пересборка всех экранов и заметный рывок. Цвет догоняет после закрытия плеера
    var shownSeed by remember { mutableStateOf(seed) }
    val hidden = AppState.playerMorphProgress > 0.5f
    var wasHidden by remember { mutableStateOf(hidden) }
    LaunchedEffect(seed, hidden) {
        val justClosed = wasHidden && !hidden
        wasHidden = hidden
        if (hidden || shownSeed == seed) return@LaunchedEffect
        if (justClosed) delay(THEME_AFTER_PLAYER_MS)
        shownSeed = seed
    }
    val generated = rememberSeedScheme(shownSeed, dark, ThemeState.dark == DarkMode.AMOLED,
        if (ThemeState.source == ThemeSource.COVER && shownSeed.isNeutral()) PaletteStyle.Monochrome else PaletteStyle.TonalSpot)
    val scheme = system?.let { if (ThemeState.dark == DarkMode.AMOLED) it.copy(background = Color.Black, surface = Color.Black) else it }
        ?: generated
    MaterialTheme(colorScheme = scheme, shapes = LibraShapes, typography = libraTypography(), content = content)
}

/** Во сколько раз уменьшен интерфейс (телефон и узкое окно ПК); 1 — без уменьшения. */
val LocalUiScale = androidx.compose.runtime.staticCompositionLocalOf { 1f }
