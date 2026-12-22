package dev.onlydzzy.dizzydesktop.ui

import android.view.KeyEvent
import android.view.inputmethod.*
import android.text.InputType
import dev.onlydzzy.dizzydesktop.runtime.BrowserInput
import android.view.TextureView
import android.view.Surface
import android.graphics.SurfaceTexture
import java.util.concurrent.atomic.AtomicReference
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dev.onlydzzy.dizzydesktop.runtime.WaylandPreview
import dev.onlydzzy.dizzydesktop.runtime.DebianRuntimeManager
import dev.onlydzzy.dizzydesktop.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel

@Composable
internal fun WaylandPreviewView(
    modifier: Modifier, desktopArgs: List<String>? = null, firefox: Boolean, russian: Boolean,
    manager: DebianRuntimeManager, active: Boolean,
    onWindowAction: (Int) -> Unit,
    onReady: ((Boolean) -> Unit) -> Unit,
    onPresented: () -> Unit,
    onFailure: (String?) -> Unit,
) {
    val focused by rememberUpdatedState(active)
    val viewport = androidx.compose.runtime.remember { AtomicReference<BrowserInput>() }
    fun updateViewport(view: TextureView) {
        if (view.width <= 0 || view.height <= 0) return
        val scale = (view.resources.displayMetrics.density / 1.65f).coerceAtLeast(1f)
        viewport.set(BrowserInput(if (focused) -2 else -3, view.width / scale, view.height / scale))
    }
    val action by rememberUpdatedState(onWindowAction)
    val ru by rememberUpdatedState(russian)
    val scope = rememberCoroutineScope()
    val reportPresented by rememberUpdatedState(onPresented)
    val reportFailure by rememberUpdatedState(onFailure)
    AndroidView(modifier = modifier, factory = { context ->
        val inputs = Channel<BrowserInput>(256)
        fun key(code: Int) = focused && inputs.trySend(BrowserInput(2 + code)).isSuccess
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
            override fun onKeyDown(code: Int, event: KeyEvent): Boolean = when (code) {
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
        }.also { view ->
            view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateViewport(view) }
            view.isFocusableInTouchMode = true
            view.contentDescription = context.getString(R.string.wayland_surface)
            fun pointer(event: MotionEvent, click: Boolean) {
                if (focused && view.width > 0 && view.height > 0) {
                    inputs.trySend(BrowserInput(if (click) 1 else 0,
                        (event.x / view.width).coerceIn(0f, 1f),
                        (event.y / view.height).coerceIn(0f, 1f)))
                }
            }
            view.setOnGenericMotionListener { _, event ->
                if (focused && firefox && event.actionMasked == MotionEvent.ACTION_SCROLL) {
                    inputs.trySend(BrowserInput(0, -1f, -event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 32))
                    true
                } else false
            }
            view.setOnHoverListener { _, event -> pointer(event, false); true }
            var moved = false
            var startX = 0f
            var startY = 0f
            var lastY = 0f
            view.setOnTouchListener { target, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        target.requestFocus()
                        startX = event.x
                        startY = event.y
                        lastY = startY
                        moved = false
                    }
                    MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(startX-event.x) + kotlin.math.abs(startY-event.y) > 12) moved = true
                    MotionEvent.ACTION_UP -> {
                        target.performClick()
                        if (!moved && firefox && desktopArgs == null && event.y / context.resources.displayMetrics.density in 22f..54f &&
                            event.x in view.width * .19f..view.width * .83f) {
                            context.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0)
                        }
                    }
                }
                if (firefox && moved && event.actionMasked == MotionEvent.ACTION_MOVE && !event.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
                    inputs.trySend(BrowserInput(0, -1f, (lastY - event.y) * 576 / view.height.coerceAtLeast(1)))
                    lastY = event.y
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
                private var session: Job? = null

                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                    val surface = Surface(texture)
                    session = scope.launch {
                        try {
                            WaylandPreview.show(surface, firefox, desktopArgs, context.cacheDir, manager, inputs, viewport, { event ->
                                withContext(Dispatchers.Main) { action(event) }
                            }) {
                                withContext(Dispatchers.Main) { reportPresented() }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            reportFailure(error.message)
                        } catch (error: UnsatisfiedLinkError) {
                            reportFailure(error.message)
                        }
                    }.also { job -> job.invokeOnCompletion { surface.release() } }
                }

                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    session?.cancel()
                    return true
                }
            }
        }
    }, update = { view ->
        if (active) view.requestFocus() else view.clearFocus()
        updateViewport(view)
    })
}
