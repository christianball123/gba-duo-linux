package com.khumam.gbaduo.linux

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.App as AndroidApp
import androidx.compose.ui.input.pointer.PointerEventType
import org.lwjgl.opengles.GLES
import org.lwjgl.opengles.GLES20.*
import org.lwjgl.sdl.SDLEvents.*
import org.lwjgl.sdl.SDLHints.*
import org.lwjgl.sdl.SDLInit.*
import org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT
import org.lwjgl.sdl.SDLMouse.SDL_HideCursor
import org.lwjgl.sdl.SDLMouse.SDL_ShowCursor
import org.lwjgl.sdl.SDLKeyboard.SDL_StartTextInput
import org.lwjgl.sdl.SDLKeyboard.SDL_StopTextInput
import org.lwjgl.sdl.SDLTouch.SDL_TOUCH_MOUSEID
import org.lwjgl.sdl.SDLVideo.*
import org.lwjgl.sdl.SDL_Event
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.Platform

/** A full-window screen: the library, or a game. The top of [App]'s stack gets the keys and draws. */
interface Screen {
    /** A key from [Input]; true when used. */
    fun onKey(key: Input.Key): Boolean
    fun onPointer(type: PointerEventType, x: Float, y: Float, touch: Boolean) {}
    fun onScroll(x: Float, y: Float, dy: Float) {}
    /** Whether the screen wants to be drawn now (it changed, or plays continuously). */
    val needsDraw: Boolean
    /** Draws every frame regardless (a running game): the loop then paces on the display's refresh. */
    val continuous: Boolean get() = false
    fun draw(w: Int, h: Int)
    fun onResume() {}
    fun onPause() {}
    fun onClose() {}
    /** The GL context is new: drop GL objects. */
    fun onContextLost() {}
}

/** The window, its GL ES context, the screen stack and the main loop. */
object App {
    var window = 0L
        private set
    private var gl = 0L
    var width = 1280
        private set
    var height = 720
        private set
    /** Compose density: 1 at 540 pixels of height (2 on the Thor's 1080p top screen). */
    val density: Float get() = (height / 540f).coerceIn(0.75f, 4f)
    var es3 = true
        private set

    private val stack = ArrayList<Screen>()
    private var running = true
    private var forceDraw = true
    val overlay: Overlay by lazy { Overlay() }

    val context get() = AndroidApp

    fun start(args: Args, first: () -> Screen) {
        MainThread.install()
        SDL_SetHint(SDL_HINT_VIDEO_FORCE_EGL, "1")
        SDL_SetHint(SDL_HINT_APP_NAME, "GBADuo")
        SDL_SetHint(SDL_HINT_APP_ID, "io.github.gbaduo.linux")
        SDL_SetHint(SDL_HINT_JOYSTICK_ALLOW_BACKGROUND_EVENTS, "1")
        SDL_SetHint(SDL_HINT_VIDEO_ALLOW_SCREENSAVER, "0")
        if (!SDL_Init(SDL_INIT_VIDEO or SDL_INIT_GAMEPAD or SDL_INIT_AUDIO or SDL_INIT_EVENTS)) error("SDL_Init: " + org.lwjgl.sdl.SDLError.SDL_GetError())
        System.getenv("SDL_GAMECONTROLLERCONFIG_FILE")?.let { org.lwjgl.sdl.SDLGamepad.SDL_AddGamepadMappingsFromFile(it) }
        MainThread.wake = { MemoryStack.stackPush().use { s -> val e = SDL_Event.calloc(s); e.type(SDL_EVENT_USER); SDL_PushEvent(e) } }

        SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_ES)
        SDL_GL_SetAttribute(SDL_GL_RED_SIZE, 8)
        SDL_GL_SetAttribute(SDL_GL_GREEN_SIZE, 8)
        SDL_GL_SetAttribute(SDL_GL_BLUE_SIZE, 8)
        SDL_GL_SetAttribute(SDL_GL_DOUBLEBUFFER, 1)
        var flags = SDL_WINDOW_OPENGL or SDL_WINDOW_RESIZABLE or SDL_WINDOW_HIGH_PIXEL_DENSITY
        if (!args.windowed) flags = flags or SDL_WINDOW_FULLSCREEN
        window = SDL_CreateWindow("GBADuo", args.width, args.height, flags.toLong())
        if (window == 0L) error("SDL_CreateWindow: " + org.lwjgl.sdl.SDLError.SDL_GetError())
        for (version in listOf(3, 2)) {
            SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, version)
            SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 0)
            gl = SDL_GL_CreateContext(window)
            if (gl != 0L) { es3 = version == 3; break }
        }
        if (gl == 0L) error("no GL ES context: " + org.lwjgl.sdl.SDLError.SDL_GetError())
        SDL_GL_MakeCurrent(window, gl)
        runCatching { GLES.create { name -> SDL_GL_GetProcAddress(name) } }   // LWJGL may have loaded libGLESv2 itself already
        GLES.createCapabilities()
        SDL_GL_SetSwapInterval(1)
        android.util.Log.i("App", "GL ES: ${glGetString(GL_VERSION)} on ${glGetString(GL_RENDERER)}")
        GlQuad.init()
        updateSize()
        if (!args.windowed) SDL_HideCursor()
        push(first())
        loop()
        while (stack.isNotEmpty()) stack.removeAt(stack.lastIndex).apply { onPause(); onClose() }
        SDL_GL_DestroyContext(gl)
        SDL_DestroyWindow(window)
        SDL_Quit()
    }

    private fun updateSize() {
        MemoryStack.stackPush().use { s ->
            val w = s.mallocInt(1); val h = s.mallocInt(1)
            SDL_GetWindowSizeInPixels(window, w, h)
            width = w[0].coerceAtLeast(1); height = h[0].coerceAtLeast(1)
        }
        forceDraw = true
    }

    val top: Screen? get() = stack.lastOrNull()

    fun push(screen: Screen) {
        top?.onPause()
        stack += screen
        screen.onResume()
        forceDraw = true
    }

    /** Closes [screen] (the top one, normally) and resumes the one under it. */
    fun pop(screen: Screen) {
        val i = stack.indexOf(screen)
        if (i < 0) return
        val wasTop = i == stack.lastIndex
        if (wasTop) screen.onPause()
        stack.removeAt(i)
        screen.onClose()
        if (wasTop) top?.onResume()
        if (stack.isEmpty()) running = false
        forceDraw = true
    }

    fun quit() { running = false }

    /** Bumped when the language changes; every [ComposeScreen] reads it. */
    var languageRevision by androidx.compose.runtime.mutableStateOf(0)
        private set

    /** After a language change: open screens build their texts again. */
    fun relayout() {
        languageRevision++
        for (s in stack) (s as? MenuScreen)?.state?.rebuild()
        top?.onResume()
        forceDraw = true
    }
    fun requestDraw() { forceDraw = true }

    private var cursorShown = false
    private fun showCursor(on: Boolean) {
        if (on == cursorShown) return
        cursorShown = on
        if (on) SDL_ShowCursor() else SDL_HideCursor()
    }

    private fun loop() {
        val event = SDL_Event.malloc()
        val keys = ArrayList<Input.Key>()
        var lastFrame = System.nanoTime()
        while (running) {
            val screen = top ?: break
            val busy = screen.continuous || forceDraw || screen.needsDraw || overlay.needsDraw
            val waitMs = if (busy || TestScript.active) 0 else (MainThread.runPending() / 1_000_000).coerceIn(0, 50).toInt()
            var have = if (waitMs > 0) SDL_WaitEventTimeout(event, waitMs) else SDL_PollEvent(event)
            while (have) {
                handleEvent(event, keys)
                have = SDL_PollEvent(event)
            }
            Input.tick(keys)
            TestScript.tick(keys)
            for (k in keys) {
                if (overlay.onKey(k)) continue
                top?.onKey(k)
            }
            keys.clear()
            MainThread.runPending()
            val s = top ?: break
            if (s.continuous || forceDraw || s.needsDraw || overlay.needsDraw) {
                forceDraw = false
                glBindFramebuffer(GL_FRAMEBUFFER, 0)
                glViewport(0, 0, width, height)
                s.draw(width, height)
                overlay.draw(width, height)
                TestScript.afterDraw(width, height)
                SDL_GL_SwapWindow(window)
                lastFrame = System.nanoTime()
            } else if (System.nanoTime() - lastFrame > 2_000_000_000L) {
                lastFrame = System.nanoTime()
            }
        }
        event.free()
    }

    private fun handleEvent(e: SDL_Event, keys: MutableList<Input.Key>) {
        when (e.type()) {
            SDL_EVENT_QUIT -> {
                // Closing the window during a game goes through the game's own exit (saves first).
                if (stack.size > 1) top?.onKey(Input.Key(android.view.KeyEvent.KEYCODE_BACK, true)) else running = false
                if (stack.size > 1) top?.let { if (it is PlayerScreen) it.quit() }
            }
            SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED, SDL_EVENT_WINDOW_RESIZED -> updateSize()
            SDL_EVENT_WINDOW_EXPOSED -> forceDraw = true
            SDL_EVENT_WINDOW_FOCUS_LOST -> Input.releaseAll(keys)
            SDL_EVENT_MOUSE_MOTION -> {
                val m = e.motion()
                if (m.which() == SDL_TOUCH_MOUSEID) return
                showCursor(true)
                pointer(PointerEventType.Move, m.x(), m.y(), false)
            }
            SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                val b = e.button()
                if (b.which() == SDL_TOUCH_MOUSEID || b.button().toInt() != SDL_BUTTON_LEFT) return
                pointer(if (b.down()) PointerEventType.Press else PointerEventType.Release, b.x(), b.y(), false)
            }
            SDL_EVENT_MOUSE_WHEEL -> {
                val w = e.wheel()
                val (x, y) = toPixels(w.mouse_x(), w.mouse_y())
                if (!overlay.onScroll(x, y, -w.y())) top?.onScroll(x, y, -w.y())
            }
            SDL_EVENT_FINGER_DOWN, SDL_EVENT_FINGER_MOTION, SDL_EVENT_FINGER_UP -> {
                val f = e.tfinger()
                if (f.windowID() != 0 && f.windowID() != SDL_GetWindowID(window)) return
                showCursor(false)
                val type = when (e.type()) { SDL_EVENT_FINGER_DOWN -> PointerEventType.Press; SDL_EVENT_FINGER_UP -> PointerEventType.Release; else -> PointerEventType.Move }
                val x = f.x() * width; val y = f.y() * height
                if (!overlay.onPointer(type, x, y, true)) top?.onPointer(type, x, y, true)
            }
            SDL_EVENT_TEXT_INPUT -> overlay.onText(e.text().textString() ?: "")
            else -> Input.handle(e, keys).also { if (e.type() == SDL_EVENT_GAMEPAD_BUTTON_DOWN || e.type() == SDL_EVENT_KEY_DOWN) showCursor(false) }
        }
    }

    private fun toPixels(x: Float, y: Float): Pair<Float, Float> = MemoryStack.stackPush().use { s ->
        val w = s.mallocInt(1); val h = s.mallocInt(1)
        SDL_GetWindowSize(window, w, h)
        (x * width / w[0].coerceAtLeast(1)) to (y * height / h[0].coerceAtLeast(1))
    }

    private fun pointer(type: PointerEventType, wx: Float, wy: Float, touch: Boolean) {
        val (x, y) = toPixels(wx, wy)
        if (!overlay.onPointer(type, x, y, touch)) top?.onPointer(type, x, y, touch)
    }

    fun startTextInput() { SDL_StartTextInput(window) }
    fun stopTextInput() { SDL_StopTextInput(window) }

    val isLinuxArm: Boolean get() = Platform.getArchitecture() == Platform.Architecture.ARM64
}
