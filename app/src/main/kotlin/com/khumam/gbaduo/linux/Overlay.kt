package com.khumam.gbaduo.linux

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Toasts and modal dialogs, over whatever screen is up. They take the controller while shown. */
class Overlay {
    private class Toast(val text: String, val until: Long)

    sealed class Dialog {
        var onDismiss: (() -> Unit)? = null
    }

    /** A message with buttons; B picks [cancelIndex] (none: B does nothing). */
    class Message(val title: String, val message: String, val buttons: List<Pair<String, () -> Unit>>, val cancelIndex: Int? = buttons.lastIndex) : Dialog() {
        var index by mutableStateOf(0)
    }

    /** Work in progress (a download): a line of text and a bar; B cancels when [cancellable]. Update from any thread. */
    class Progress(val title: String, text: String, val cancellable: Boolean = true) : Dialog() {
        var text by mutableStateOf(text)
            private set
        var fraction by mutableStateOf(-1f)
            private set
        @Volatile var cancelled = false
            private set

        fun update(text: String, fraction: Float = this.fraction) = runOnMain {
            this.text = text; this.fraction = fraction
            App.overlay.layer.invalidate()
            App.requestDraw()
        }

        fun cancel() { cancelled = true; update("Cancelling…") }
    }

    /** A list to pick from. */
    class Choice(val title: String, val menu: MenuState) : Dialog()

    /** Text entry: an on-screen keyboard for the controller; a real keyboard types too. */
    class TextEntry(val title: String, initial: String, val secret: Boolean, val onDone: (String) -> Unit) : Dialog() {
        var text by mutableStateOf(initial)
        var row by mutableStateOf(0)
        var col by mutableStateOf(0)
        var shift by mutableStateOf(false)
    }

    private val toasts = mutableStateListOf<Toast>()
    private val dialogs = mutableStateListOf<Dialog>()
    internal val layer = ComposeLayer(App.width, App.height, App.density) { Content() }

    val showing: Boolean get() = dialogs.isNotEmpty()

    fun toast(text: String, long: Boolean = false) = runOnMain {
        toasts += Toast(text, System.currentTimeMillis() + if (long) 4500 else 2500)
        MainThread.post({ App.requestDraw() }, if (long) 4600 else 2600)
    }

    fun show(d: Dialog) = runOnMain {
        if (d is TextEntry) App.startTextInput()
        dialogs += d
        layer.invalidate()
    }

    fun dismiss(d: Dialog) = runOnMain {
        if (dialogs.remove(d)) {
            if (d is TextEntry) App.stopTextInput()
            d.onDismiss?.invoke()
        }
        App.requestDraw()
    }

    fun message(title: String, message: String, vararg buttons: Pair<String, () -> Unit>, cancelIndex: Int? = buttons.lastIndex) =
        Message(title, message, buttons.toList(), cancelIndex).also(::show)

    fun confirm(title: String, message: String, yes: String = "OK", no: String = "Cancel", onYes: () -> Unit) =
        message(title, message, yes to onYes, no to {})

    fun <T> pick(title: String, options: List<T>, name: (T) -> String, current: T? = null, onPick: (T) -> Unit): Choice {
        lateinit var d: Choice
        val menu = MenuState({ options.map { o -> action(name(o), { if (o == current) "●" else null }) { dismiss(d); onPick(o) } } })
        menu.index = options.indexOf(current).coerceAtLeast(0)
        d = Choice(title, menu)
        menu.onBack = { dismiss(d) }
        show(d)
        return d
    }

    fun textEntry(title: String, initial: String = "", secret: Boolean = false, onDone: (String) -> Unit) = show(TextEntry(title, initial, secret, onDone))

    private fun visibleToasts(): List<Toast> {
        val now = System.currentTimeMillis()
        toasts.removeAll { it.until < now }
        return toasts
    }

    val needsDraw: Boolean get() = layer.needsRender && (dialogs.isNotEmpty() || toasts.isNotEmpty() || wasShowing)
    private var wasShowing = false

    fun draw(w: Int, h: Int) {
        val now = System.currentTimeMillis()
        if (toasts.any { it.until < now }) toasts.removeAll { it.until < now }
        val any = dialogs.isNotEmpty() || toasts.isNotEmpty()
        if (!any && !wasShowing) return
        wasShowing = any
        layer.resize(w, h, App.density)
        if (any) layer.draw(0f, 0f, w.toFloat(), h.toFloat(), w, h) else layer.invalidate()
    }

    fun onPointer(type: PointerEventType, x: Float, y: Float, touch: Boolean): Boolean {
        if (dialogs.isEmpty()) return false
        layer.pointer(type, x, y, touch)
        return true
    }

    fun onScroll(x: Float, y: Float, dy: Float): Boolean {
        if (dialogs.isEmpty()) return false
        layer.scroll(x, y, dy); return true
    }

    fun onText(text: String) {
        val d = dialogs.lastOrNull() as? TextEntry ?: return
        d.text += text
        layer.invalidate()
    }

    fun onKey(key: Input.Key): Boolean {
        val d = dialogs.lastOrNull() ?: return false
        layer.invalidate()
        if (!key.down) return true
        when (d) {
            is Message -> when (key.code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> d.index = (d.index - 1).coerceAtLeast(0)
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> d.index = (d.index + 1).coerceAtMost(d.buttons.lastIndex)
                KeyEvent.KEYCODE_BUTTON_A -> if (key.repeat == 0) { dismiss(d); d.buttons.getOrNull(d.index)?.second?.invoke() }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> if (key.repeat == 0) d.cancelIndex?.let { dismiss(d); d.buttons[it].second() }
            }
            is Choice -> d.menu.onKey(key)
            is TextEntry -> textKey(d, key)
            is Progress -> if (d.cancellable && !d.cancelled && key.repeat == 0 &&
                (key.code == KeyEvent.KEYCODE_BUTTON_B || key.code == KeyEvent.KEYCODE_BACK)) d.cancel()
        }
        return true
    }

    private val rows = listOf("1234567890", "qwertyuiop", "asdfghjkl-", "zxcvbnm_.@")

    private fun textKey(d: TextEntry, key: Input.Key) {
        when (key.code) {
            KeyEvent.KEYCODE_DPAD_UP -> d.row = (d.row - 1 + 5) % 5
            KeyEvent.KEYCODE_DPAD_DOWN -> d.row = (d.row + 1) % 5
            KeyEvent.KEYCODE_DPAD_LEFT -> d.col = (d.col - 1 + 10) % 10
            KeyEvent.KEYCODE_DPAD_RIGHT -> d.col = (d.col + 1) % 10
            KeyEvent.KEYCODE_BUTTON_A -> pressKey(d, d.row, d.col)
            KeyEvent.KEYCODE_BUTTON_X -> d.text = d.text.dropLast(1)
            KeyEvent.KEYCODE_BUTTON_Y -> d.text += " "
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_SELECT -> d.shift = !d.shift
            KeyEvent.KEYCODE_BUTTON_START -> { dismiss(d); d.onDone(d.text) }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> if (key.repeat == 0) dismiss(d)
        }
    }

    private fun pressKey(d: TextEntry, row: Int, col: Int) {
        if (row < 4) {
            val c = rows[row][col]
            d.text += if (d.shift) c.uppercaseChar() else c
            return
        }
        when (col) {
            in 0..1 -> d.shift = !d.shift
            in 2..5 -> d.text += " "
            in 6..7 -> d.text = d.text.dropLast(1)
            else -> { dismiss(d); d.onDone(d.text) }
        }
    }

    @Composable
    private fun Content() {
        Box(Modifier.fillMaxSize()) {
            val top = dialogs.lastOrNull()
            if (top != null) {
                Box(Modifier.fillMaxSize().background(Color(0xB0000000)), contentAlignment = Alignment.Center) {
                    when (top) {
                        is Message -> MessageBox(top)
                        is Choice -> ChoiceBox(top)
                        is TextEntry -> TextBox(top)
                        is Progress -> ProgressBox(top)
                    }
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                for (t in visibleToasts()) {
                    Box(Modifier.padding(4.dp).background(Color(0xE0201A30), RoundedCornerShape(10.dp)).border(1.dp, Theme.accent, RoundedCornerShape(10.dp))
                        .padding(horizontal = 18.dp, vertical = 10.dp)) {
                        Txt(t.text, Theme.body(14.sp))
                    }
                }
            }
        }
    }

    @Composable
    private fun Panel(title: String, width: androidx.compose.ui.unit.Dp = 520.dp, content: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.widthIn(max = width).fillMaxWidth(0.85f).background(Theme.panel, RoundedCornerShape(14.dp))
            .border(2.dp, Theme.accent, RoundedCornerShape(14.dp)).padding(22.dp)) {
            Txt(title, Theme.title(16.sp, Theme.gold))
            Spacer(Modifier.height(12.dp))
            content()
        }
    }

    @Composable
    private fun MessageBox(d: Message) = Panel(d.title) {
        Txt(d.message, Theme.body(14.sp, Theme.dim))
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            d.buttons.forEachIndexed { i, (label, action) ->
                val sel = i == d.index
                Box(Modifier.padding(start = 10.dp).background(if (sel) Theme.accent else Theme.card, RoundedCornerShape(8.dp))
                    .clickable { dismiss(d); action() }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Txt(label, Theme.body(14.sp, Theme.text, FontWeight.SemiBold))
                }
            }
        }
    }

    @Composable
    private fun ProgressBox(d: Progress) = Panel(d.title) {
        Txt(d.text, Theme.body(14.sp, Theme.dim))
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(10.dp).background(Theme.card, RoundedCornerShape(5.dp))) {
            if (d.fraction >= 0f) Box(Modifier.fillMaxWidth(d.fraction.coerceIn(0f, 1f)).fillMaxHeight().background(Theme.accent, RoundedCornerShape(5.dp)))
        }
        if (d.cancellable) {
            Spacer(Modifier.height(12.dp))
            Txt(if (d.cancelled) "Cancelling…" else "B  Cancel", Theme.body(12.sp, Theme.dim))
        }
    }

    @Composable
    private fun ChoiceBox(d: Choice) = Panel(d.title) {
        MenuList(d.menu, Modifier.heightIn(max = 380.dp))
    }

    @Composable
    private fun TextBox(d: TextEntry) = Panel(d.title, 640.dp) {
        Box(Modifier.fillMaxWidth().background(Theme.bg, RoundedCornerShape(8.dp)).padding(12.dp)) {
            Txt((if (d.secret) "•".repeat(d.text.length) else d.text) + "▏", Theme.body(16.sp))
        }
        Spacer(Modifier.height(12.dp))
        for (r in 0 until 5) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                if (r < 4) {
                    for (c in 0 until 10) {
                        val ch = rows[r][c].let { if (d.shift) it.uppercaseChar() else it }
                        KeyCap(ch.toString(), r == d.row && c == d.col, 1f) { pressKey(d, r, c) }
                    }
                } else {
                    KeyCap(if (d.shift) "abc" else "ABC", d.row == 4 && d.col in 0..1, 2f) { pressKey(d, 4, 0) }
                    KeyCap("space", d.row == 4 && d.col in 2..5, 4f) { pressKey(d, 4, 2) }
                    KeyCap("⌫", d.row == 4 && d.col in 6..7, 2f) { pressKey(d, 4, 6) }
                    KeyCap("Done", d.row == 4 && d.col in 8..9, 2f) { pressKey(d, 4, 8) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Hints("A" to "Type", "X" to "Delete", "Y" to "Space", "L" to "Shift", "Start" to "Done", "B" to "Cancel")
    }

    @Composable
    private fun KeyCap(label: String, selected: Boolean, units: Float, onClick: () -> Unit) {
        Box(Modifier.padding(2.dp).width(44.dp * units + 4.dp * (units - 1)).height(40.dp)
            .background(if (selected) Theme.accent else Theme.card, RoundedCornerShape(6.dp)).clickable(onClick = onClick),
            contentAlignment = Alignment.Center) {
            Txt(label, Theme.body(15.sp, Theme.text, FontWeight.Medium))
        }
    }
}

fun toast(text: String, long: Boolean = false) = App.overlay.toast(text, long)
