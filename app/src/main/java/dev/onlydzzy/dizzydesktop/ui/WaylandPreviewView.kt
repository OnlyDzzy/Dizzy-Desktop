package dev.onlydzzy.dizzydesktop.ui

import android.view.KeyEvent
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import android.widget.PopupWindow
import android.widget.LinearLayout
import android.widget.TextView
import android.view.Gravity
import android.graphics.Color
import android.view.inputmethod.*
import android.text.InputType
import dev.onlydzzy.dizzydesktop.runtime.BrowserInput
import dev.onlydzzy.dizzydesktop.runtime.SteamPageScroll
import android.view.TextureView
import android.view.Surface
import android.graphics.SurfaceTexture
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import dev.onlydzzy.dizzydesktop.R

@Composable
internal fun WaylandPreviewView(
    modifier: Modifier, session: LinuxSession, resolution: Int, desktopArgs: List<String>? = null, firefox: Boolean, russian: Boolean,
    manager: DebianRuntimeManager, active: Boolean,
    onWindowAction: (Int) -> Unit,
    onReady: ((Boolean) -> Unit) -> Unit,
    onPresented: () -> Unit,
    onFailure: (String?) -> Unit,
    onUpdaterFrame: (Boolean) -> Unit = {},
) {
    val isSteam = desktopArgs == dev.onlydzzy.dizzydesktop.runtime.DesktopBackend.steamLinux
    val context = androidx.compose.ui.platform.LocalContext.current
    val graphics = remember(context) { context.getSharedPreferences("graphics", android.content.Context.MODE_PRIVATE) }
    val fastSteam = remember(session) {
        isSteam && graphics.getBoolean("steamFast", true)
    }
    val updaterProbe = remember(session) { SteamFrameProbe() }
    val focused by rememberUpdatedState(active)
    val viewport = session.viewport
    val renderPercent by rememberUpdatedState(resolution)
    fun updateViewport(view: TextureView) {
        if (view.width <= 0 || view.height <= 0) return
        // Compose may resize the Android view without recreating it. The Linux
        // client must receive the exact current content geometry every time.
        // Wayland buffers and XWayland geometry are measured in physical
        // pixels. Using dp here makes the client render only part of a
        // fullscreen TextureView and leaves a black strip on high-density
        // phones.
        val width = view.width * renderPercent / 100f
        val height = view.height * renderPercent / 100f
        val (w, h) = dev.onlydzzy.dizzydesktop.runtime.clientViewport(
            width.toInt(), height.toInt(), fastSteam)
        // Scale once in Android's compositor instead of drawing a second
        // full-monitor EGL buffer from the smaller Steam texture.
        if (fastSteam && view.isAvailable) view.surfaceTexture?.setDefaultBufferSize(w, h)
        viewport.set(BrowserInput(if (focused) -2 else -3, w.toFloat(), h.toFloat()))
    }
    val action by rememberUpdatedState(onWindowAction)
    val ru by rememberUpdatedState(russian)
    val reportPresented by rememberUpdatedState(onPresented)
    val reportFailure by rememberUpdatedState(onFailure)
    AndroidView(modifier = modifier, factory = { context ->
        val popupVisible = session.popupVisible
        val inputs = session.inputs
        fun key(code: Int) = focused && inputs.trySend(BrowserInput(2 + code)).isSuccess
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        fun paste(): Boolean {
            if (!focused) return false
            val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
            if (text.isNullOrEmpty()) message("В буфере нет текста")
            else if (text.length > 262144 || text.toByteArray().size > 262144) message("Текст больше 256 КиБ")
            else return inputs.trySend(BrowserInput(2 + 1024 + 47, paste = text)).isSuccess
            return true
        }
        fun shortcut(code: Int): Boolean = when (code) {
            KeyEvent.KEYCODE_A -> key(1024 + 30)
            KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_COPY -> key(1024 + 46)
            KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_PASTE -> paste()
            else -> false
        }
        fun type(text: CharSequence): Boolean {
            val plain = "1234567890-=  qwertyuiop[]  asdfghjkl;'` \\zxcvbnm,./"
            val shifted = "!@#$%^&*()_+  QWERTYUIOP{}  ASDFGHJKL:\"~ |ZXCVBNM<>?"
            val layout = "йцукенгшщзхъ  фывапролджэё  ячсмитьбю"
            return text.all { c ->
                val lower = c.lowercaseChar()
                val code = plain.indexOf(lower) + 2
                when {
                    firefox && lower in layout && c != ' ' -> key(512 + 16 + layout.indexOf(lower) + if (c.isUpperCase()) 256 else 0)
                    firefox && ru && c != ' ' && code in 16..52 && layout[code-16] != ' ' -> key(512 + code + if (c in shifted) 256 else 0)
                    c == ' '  -> key(57)
                    c == '\n' -> key(28)
                    c in plain -> key(2 + plain.indexOf(c))
                    c in shifted -> key(256 + 2 + shifted.indexOf(c))
                    else -> false
                }
            }
        }
        object : TextureView(context) {
            override fun onCheckIsTextEditor() = true
            override fun onCreateInputConnection(info: EditorInfo): InputConnection {
                info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                info.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                return object : BaseInputConnection(this, false) {
                    override fun commitText(text: CharSequence, newCursorPosition: Int) = type(text)
                    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                        repeat(beforeLength.coerceIn(0, 256)) { key(14) }
                        return true
                    }
                    override fun performEditorAction(actionCode: Int) = key(28)
                }
            }
            override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
                if (firefox && (event.isCtrlPressed || code == KeyEvent.KEYCODE_COPY || code == KeyEvent.KEYCODE_PASTE) && shortcut(code)) return true
                return when (code) {
                KeyEvent.KEYCODE_ENTER -> key(28)
                KeyEvent.KEYCODE_DEL -> key(14)
                KeyEvent.KEYCODE_ESCAPE -> key(1)
                KeyEvent.KEYCODE_TAB -> key(15)
                KeyEvent.KEYCODE_DPAD_UP -> key(103)
                KeyEvent.KEYCODE_DPAD_DOWN -> key(108)
                KeyEvent.KEYCODE_DPAD_LEFT -> key(105)
                KeyEvent.KEYCODE_DPAD_RIGHT -> key(106)
                else -> type(event.unicodeChar.toChar().toString()) || super.onKeyDown(code, event)
            }
            }
        }.also { view ->
            session.frames.reset()
            view.isFocusableInTouchMode = true
            view.contentDescription = context.getString(R.string.wayland_surface)
            fun pointer(event: MotionEvent, click: Boolean) {
                if (focused && view.width > 0 && view.height > 0) {
                    inputs.trySend(BrowserInput(if (click) 1 else 0,
                        (event.x / view.width).coerceIn(0f, 1f),
                        (event.y / view.height).coerceIn(0f, 1f)))
                }
            }
            val pages = SteamPageScroll()
            fun pageMode() = isSteam && graphics.getBoolean("steamPageScroll", false)
            view.setOnGenericMotionListener { _, event ->
                if (focused && event.actionMasked == MotionEvent.ACTION_SCROLL) {
                    val steps = -event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                    if (steps == 0f || !steps.isFinite()) return@setOnGenericMotionListener false
                    pointer(event, false)
                    if (pageMode()) {
                        pages.send(steps, event.eventTime, ::key)
                        true
                    } else {
                        pages.reset()
                        inputs.trySend(BrowserInput(-6, -1f, steps)).isSuccess
                    }
                } else false
            }
            view.setOnHoverListener { _, event -> pointer(event, false); true }
            var menuOpen = false
            var moved = false
            var startX = 0f
            var startY = 0f
            var lastY = 0f
            var scrollDistance = 0f
            var popup: PopupWindow? = null
            fun contextMenu(x: Float, y: Float) {
                if (focused && view.width > 0 && view.height > 0)
                    inputs.trySend(BrowserInput(-4, x / view.width, y / view.height))
            }
            var secondary = false
            var popupTouch = false
            val showMenu = Runnable {
                if (!focused || !view.hasWindowFocus()) return@Runnable
                menuOpen = true
                val density = context.resources.displayMetrics.density
                val width = (248 * density).toInt()
                val height = (132 * density).toInt()
                val panel = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(Color.rgb(38, 17, 56))
                }
                val window = PopupWindow(panel, width, height, false)
                window.isOutsideTouchable = true
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                window.elevation = 8 * density
                fun row(first: Pair<String,Int>, second: Pair<String,Int>) {
                    val buttons = LinearLayout(context)
                    for ((label, code) in listOf(first, second)) {
                        buttons.addView(TextView(context).apply {
                            text = label
                            gravity = Gravity.CENTER
                            setTextColor(Color.rgb(95, 250, 227))
                            textSize = 14f
                            setOnClickListener {
                                window.dismiss()
                                if (code == -4) contextMenu(startX, startY)
                                else if (code == -1) key(1)
                                else if (code != 0) shortcut(code)
                                else {
                                    view.requestFocus()
                                    context.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0)
                                }
                            }
                        }, width / 2, height / 3)
                    }
                    panel.addView(buttons)
                }
                row("Выделить всё" to KeyEvent.KEYCODE_A, "Копировать" to KeyEvent.KEYCODE_C)
                row("Вставить" to KeyEvent.KEYCODE_V, "Клавиатура" to 0)
                row("Меню страницы" to -4, "Esc" to -1)
                val origin = IntArray(2)
                view.getLocationInWindow(origin)
                val x = (startX.toInt() - width/2).coerceIn(0, (view.width-width).coerceAtLeast(0))
                val y = (startY.toInt() - height).coerceIn(0, (view.height-height).coerceAtLeast(0))
                popup?.dismiss()
                popup = window
                window.showAtLocation(view, Gravity.TOP or Gravity.LEFT, origin[0]+x, origin[1]+y)
            }
            view.setOnTouchListener { target, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) menuOpen = false
                if (menuOpen) return@setOnTouchListener true
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        target.requestFocus()
                        popupTouch = popupVisible.get()
                        secondary = event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)
                        if (firefox && !secondary) target.postDelayed(showMenu, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                        startX = event.x
                        startY = event.y
                        lastY = startY
                        scrollDistance = 0f
                        pages.reset()
                        moved = false
                    }
                    MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(startX-event.x) + kotlin.math.abs(startY-event.y) > 12) {
                        moved = true
                        target.removeCallbacks(showMenu)
                    }
                    MotionEvent.ACTION_CANCEL -> { target.removeCallbacks(showMenu); return@setOnTouchListener true }
                    MotionEvent.ACTION_UP -> {
                        target.removeCallbacks(showMenu)
                        if (secondary) {
                            if (!moved) contextMenu(event.x, event.y)
                            return@setOnTouchListener true
                        }
                        target.performClick()
                        if (!popupTouch && !moved && firefox && desktopArgs == null && event.y / context.resources.displayMetrics.density in 22f..54f &&
                            event.x in view.width * .19f..view.width * .83f) {
                            context.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0)
                        }
                    }
                }
                if (moved && event.actionMasked == MotionEvent.ACTION_MOVE && !event.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
                    val delta = lastY - event.y
                    scrollDistance += delta
                    if (kotlin.math.abs(scrollDistance) >= 2f) {
                        val scale = 576f / view.height.coerceAtLeast(1)
                        if (pageMode()) {
                            pages.send(scrollDistance * scale / 144f, event.eventTime, ::key)
                            scrollDistance = 0f
                        } else if (inputs.trySend(BrowserInput(-5, -1f, scrollDistance * scale)).isSuccess) {
                            scrollDistance = 0f
                        }
                    }
                    lastY = event.y
                    // The initial down already selected the scroll target.
                    return@setOnTouchListener true
                }
                pointer(event, !moved && event.actionMasked == MotionEvent.ACTION_UP)
                true
            }
            onReady { address ->
                view.requestFocus()
                if (address) key(if (firefox) 1024 + 38 else 34)
                context.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0)
            }
            view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                private var output: Surface? = null

                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                    updateViewport(view)
                    val surface = Surface(texture)
                    output = surface
                    session.attach(surface, LinuxSession.Observer({ text ->
                        if (focused && view.isAttachedToWindow) {
                            if (text.isEmpty()) message("Нет выделенного текста или буфер недоступен")
                            else clipboard.setPrimaryClip(ClipData.newPlainText("Dizzy", text))
                        }
                    }, { action(it) }, { reportPresented() }, { reportFailure(it) }),
                        context.applicationContext, manager, firefox, desktopArgs)
                }

                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
                    session.frames.record(System.nanoTime())
                }
                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                    updateViewport(view)
                }
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    view.removeCallbacks(showMenu)
                    popup?.dismiss()
                    session.frames.reset()
                    output?.let(session::detach)
                    output = null
                    return true
                }
            }
            view.addOnLayoutChangeListener { changed, _, _, _, _, _, _, _, _ ->
                updateViewport(view)
            }
        }
    }, update = { view ->
        if (isSteam) onUpdaterFrame(session.steamStage.nativeWindow && updaterProbe.visible(view))
        if (active) view.requestFocus() else view.clearFocus()
        updateViewport(view)
    })
}

// Probe only during a graphical Steam update, never on every rendered frame.
// The X root can be mapped before there is an actual dialog to display.
private class SteamFrameProbe {
    private var nextSample = 0L
    private var hasContent = false

    fun visible(view: TextureView): Boolean {
        if (!view.isAvailable) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < nextSample) return hasContent
        nextSample = now + 500
        val bitmap = view.getBitmap(32, 18) ?: return false
        try {
            var low = 255
            var high = 0
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val intensity = maxOf(pixel shr 16 and 255, pixel shr 8 and 255, pixel and 255)
                low = minOf(low, intensity)
                high = maxOf(high, intensity)
            }
            hasContent = high - low > 24
            return hasContent
        } finally {
            bitmap.recycle()
        }
    }
}
