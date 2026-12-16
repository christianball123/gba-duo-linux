package com.khumam.gbaduo.linux

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** GBADuo's look: upstream's pixel fonts and colours, sized for a handheld held at arm's length. */
object Theme {
    val bg = Color(0xFF14121C)
    val panel = Color(0xFF1E1A2B)
    val card = Color(0xFF2A2440)
    val cardHi = Color(0xFF3B3160)
    val accent = Color(0xFF8C6BE0)
    val gold = Color(0xFFE3A008)
    val text = Color(0xFFEDEAF6)
    val dim = Color(0xFFB2ABC8)
    val faint = Color(0xFF7D7598)
    val ok = Color(0xFF5BD18B)
    val warn = Color(0xFFF2A65A)

    val pixel: FontFamily by lazy {
        runCatching { FontFamily(Font("silkscreen.ttf", FontWeight.Normal), Font("silkscreen_bold.ttf", FontWeight.Bold)) }.getOrDefault(FontFamily.Monospace)
    }
    val mono: FontFamily by lazy {
        runCatching {
            FontFamily(Font("plex_mono.ttf", FontWeight.Normal), Font("plex_mono_medium.ttf", FontWeight.Medium), Font("plex_mono_semibold.ttf", FontWeight.SemiBold))
        }.getOrDefault(FontFamily.Monospace)
    }

    fun title(size: TextUnit = 22.sp, color: Color = text) = TextStyle(fontFamily = pixel, fontSize = size, color = color)
    fun body(size: TextUnit = 14.sp, color: Color = text, weight: FontWeight = FontWeight.Normal) =
        TextStyle(fontFamily = mono, fontSize = size, color = color, fontWeight = weight)
}

@Composable
fun Txt(text: String, style: TextStyle = Theme.body(), modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, style, overflow = TextOverflow.Ellipsis, maxLines = maxLines)

/** One row of a menu. [value] is shown on the right; left/right change it when [onChange] is set. */
class MenuItem(
    val label: String,
    val value: () -> String? = { null },
    val hint: (() -> String?)? = null,
    val enabled: () -> Boolean = { true },
    val header: Boolean = false,
    val onChange: ((Int) -> Unit)? = null,
    val onSelect: (() -> Unit)? = null,
)

fun header(text: String) = MenuItem(text, header = true)

fun action(label: String, value: () -> String? = { null }, hint: (() -> String?)? = null, enabled: () -> Boolean = { true }, onSelect: () -> Unit) =
    MenuItem(label, value, hint, enabled, onSelect = onSelect)

fun toggle(label: String, get: () -> Boolean, hint: (() -> String?)? = null, enabled: () -> Boolean = { true }, set: (Boolean) -> Unit) =
    MenuItem(label, { if (get()) "On" else "Off" }, hint, enabled, onChange = { set(!get()) }, onSelect = { set(!get()) })

fun <T> choice(label: String, options: List<T>, name: (T) -> String, get: () -> T, hint: (() -> String?)? = null,
               enabled: () -> Boolean = { true }, set: (T) -> Unit): MenuItem {
    fun step(d: Int) {
        if (options.isEmpty()) return
        val i = options.indexOf(get()).coerceAtLeast(0)
        set(options[(i + d + options.size) % options.size])
    }
    return MenuItem(label, { name(get()) }, hint, enabled, onChange = ::step, onSelect = { step(1) })
}

/** A list of [MenuItem]s driven by the controller: up/down move, left/right change, A selects, B goes back. */
class MenuState(private val build: () -> List<MenuItem>, var onBack: (() -> Unit)? = null) {
    var items by mutableStateOf(build())
        private set
    var index by mutableStateOf(0)
    /** Bumped after every change, so values are read again. */
    var revision by mutableStateOf(0)
        private set

    init { index = firstSelectable(0, 1) }

    fun rebuild() {
        items = build()
        index = index.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        if (items.getOrNull(index)?.header == true) index = firstSelectable(index, 1)
        revision++
    }

    fun refresh() { revision++ }

    private fun firstSelectable(from: Int, dir: Int): Int {
        var i = from
        while (i in items.indices) { if (!items[i].header) return i; i += dir }
        return from.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    }

    private fun move(dir: Int) {
        var i = index + dir
        while (i in items.indices && items[i].header) i += dir
        if (i in items.indices) index = i
    }

    fun select(i: Int) {
        val item = items.getOrNull(i) ?: return
        if (item.header || !item.enabled()) return
        index = i
        item.onSelect?.invoke()
        refresh()
    }

    fun onKey(key: Input.Key): Boolean {
        if (!key.down) return false
        val item = items.getOrNull(index)
        when (key.code) {
            KeyEvent.KEYCODE_DPAD_UP -> move(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> move(1)
            KeyEvent.KEYCODE_BUTTON_L1 -> repeat(6) { move(-1) }
            KeyEvent.KEYCODE_BUTTON_R1 -> repeat(6) { move(1) }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (item?.enabled() == true) { item.onChange?.invoke(-1); refresh() }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (item?.enabled() == true) { item.onChange?.invoke(1); refresh() }
            KeyEvent.KEYCODE_BUTTON_A -> if (key.repeat == 0) select(index)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> if (key.repeat == 0) onBack?.invoke() ?: return false
            else -> return false
        }
        return true
    }
}

@Composable
fun MenuList(state: MenuState, modifier: Modifier = Modifier, rowHeight: Dp = 40.dp) {
    val list = rememberLazyListState()
    val rev = state.revision
    LaunchedEffect(state.index) {
        val visible = list.layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) return@LaunchedEffect
        val first = visible.first().index
        val last = visible.last().index
        if (state.index <= first) list.animateScrollToItem((state.index - 1).coerceAtLeast(0))
        else if (state.index >= last) list.animateScrollToItem((state.index - (last - first) + 2).coerceAtLeast(0))
    }
    LazyColumn(modifier, state = list) {
        itemsIndexed(state.items) { i, item ->
            key(rev) { MenuRow(item, i == state.index, rowHeight) { state.select(i) } }
        }
    }
}

@Composable
private fun MenuRow(item: MenuItem, selected: Boolean, height: Dp, onClick: () -> Unit) {
    if (item.header) {
        Txt(item.label.uppercase(), Theme.title(11.sp, Theme.gold), Modifier.padding(start = 14.dp, top = 14.dp, bottom = 6.dp))
        return
    }
    val enabled = item.enabled()
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).heightIn(min = height)
            .background(if (selected) Theme.cardHi else Color.Transparent, shape)
            .then(if (selected) Modifier.border(2.dp, Theme.accent, shape) else Modifier)
            .clickable(remember { MutableInteractionSource() }, null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(item.label, Theme.body(15.sp, if (enabled) Theme.text else Theme.faint, FontWeight.Medium), maxLines = 1)
            item.hint?.invoke()?.let { Txt(it, Theme.body(11.sp, Theme.faint), maxLines = 2) }
        }
        item.value()?.let { v ->
            Spacer(Modifier.width(12.dp))
            val arrows = item.onChange != null && selected && enabled
            Txt(if (arrows) "◂ $v ▸" else v, Theme.body(14.sp, if (enabled) Theme.gold else Theme.faint, FontWeight.SemiBold), maxLines = 1)
        }
    }
}

/** The row of button hints at the bottom of a screen, e.g. "A Play · X Options · B Back". */
@Composable
fun Hints(vararg hints: Pair<String, String>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().background(Theme.panel).padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
        for ((button, what) in hints) {
            Box(Modifier.background(Theme.card, RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 2.dp)) {
                Txt(button, Theme.body(12.sp, Theme.gold, FontWeight.SemiBold))
            }
            Spacer(Modifier.width(6.dp))
            Txt(what, Theme.body(12.sp, Theme.dim), Modifier.align(Alignment.CenterVertically))
            Spacer(Modifier.width(18.dp))
        }
    }
}

/** A titled page with a menu: most settings screens. */
@Composable
fun MenuPage(title: String, state: MenuState, subtitle: String? = null, side: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxSize().background(Theme.bg)) {
        Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
            Txt(title, Theme.title(22.sp))
            subtitle?.let { Spacer(Modifier.width(16.dp)); Txt(it, Theme.body(12.sp, Theme.faint), maxLines = 1) }
        }
        Row(Modifier.weight(1f).padding(horizontal = 20.dp)) {
            MenuList(state, Modifier.weight(1f).fillMaxHeight())
            side?.let { Spacer(Modifier.width(20.dp)); Box(Modifier.weight(0.8f).fillMaxHeight()) { it() } }
        }
        Hints("A" to App.context.getString(com.khumam.gbaduo.R.string.hint_select), "◂ ▸" to App.context.getString(com.khumam.gbaduo.R.string.hint_change), "B" to App.context.getString(com.khumam.gbaduo.R.string.hint_back))
    }
}

/** A [Screen] that is one Compose page, full window. */
open class ComposeScreen(private val content: @Composable () -> Unit) : Screen {
    // Keyed on the language, so a change of language builds every text again (Settings > Language).
    protected val layer = ComposeLayer(App.width, App.height, App.density) { androidx.compose.runtime.key(App.languageRevision) { content() } }
    override val needsDraw: Boolean get() = layer.needsRender
    override fun draw(w: Int, h: Int) {
        layer.resize(w, h, App.density)
        org.lwjgl.opengles.GLES20.glClearColor(0f, 0f, 0f, 1f)
        org.lwjgl.opengles.GLES20.glClear(org.lwjgl.opengles.GLES20.GL_COLOR_BUFFER_BIT)
        layer.draw(0f, 0f, w.toFloat(), h.toFloat(), w, h)
    }
    override fun onKey(key: Input.Key): Boolean = false
    override fun onPointer(type: androidx.compose.ui.input.pointer.PointerEventType, x: Float, y: Float, touch: Boolean) = layer.pointer(type, x, y, touch)
    override fun onScroll(x: Float, y: Float, dy: Float) = layer.scroll(x, y, dy)
    override fun onResume() = layer.invalidate()
    override fun onClose() = layer.close()
}

/** A settings page: [title] and the menu [items] builds; B closes it. */
class MenuScreen(title: String, subtitle: String? = null, items: () -> List<MenuItem>) : Screen {
    val state = MenuState(items)
    private val screen = object : ComposeScreen({ MenuPage(title, state, subtitle) }) {}
    /** Keys the page handles itself before the menu (e.g. Y to clear). */
    var extraKey: ((Input.Key) -> Boolean)? = null
    var onClosed: (() -> Unit)? = null
    init { state.onBack = { App.pop(this) } }
    override fun onKey(key: Input.Key): Boolean = extraKey?.invoke(key) == true || state.onKey(key)
    override val needsDraw get() = screen.needsDraw
    override fun draw(w: Int, h: Int) = screen.draw(w, h)
    override fun onPointer(type: androidx.compose.ui.input.pointer.PointerEventType, x: Float, y: Float, touch: Boolean) = screen.onPointer(type, x, y, touch)
    override fun onScroll(x: Float, y: Float, dy: Float) = screen.onScroll(x, y, dy)
    override fun onResume() { state.rebuild(); screen.onResume() }
    override fun onClose() { onClosed?.invoke(); screen.onClose() }
}
