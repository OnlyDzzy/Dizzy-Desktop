package dev.onlydzzy.dizzydesktop

import android.app.Presentation
import androidx.activity.compose.LocalActivityResultRegistryOwner
import android.os.Bundle
import android.os.SystemClock
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.onlydzzy.dizzydesktop.ui.*

internal class MonitorDesktop(
    private val host: MainActivity, display: Display, private val stack: WindowStack
) : Presentation(host, display) {
    val activeTask get() = stack.active
    var switch: ((Boolean) -> Unit)? = null
    var editing = false
    private lateinit var root: FrameLayout
    private var point by mutableStateOf(Offset.Zero)
    private var down: Long? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window!!.decorView.apply {
            setViewTreeLifecycleOwner(host)
            setViewTreeViewModelStoreOwner(host)
            setViewTreeSavedStateRegistryOwner(host)
        }
        window!!.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        root = FrameLayout(context)
        root.addOnLayoutChangeListener { _, _, _, w, h, _, _, oldW, oldH ->
            if (w > 0 && h > 0 && (w != oldW || h != oldH)) {
                point = if (oldW == 0 || oldH == 0) Offset(w/2f,h/2f)
                    else Offset(point.x*w/oldW, point.y*h/oldH)
            }
        }
        root.addView(ComposeView(context).apply {
            setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides host) {
                    DizzyTheme { DizzyWorkspace(stack, true) { switch = it } }
                }
                Canvas(Modifier.fillMaxSize()) {
                    val p = point
                    val arrow = Path().apply {
                        moveTo(p.x,p.y)
                        relativeLineTo(4.dp.toPx(),22.dp.toPx())
                        relativeLineTo(5.dp.toPx(),-8.dp.toPx())
                        relativeLineTo(9.dp.toPx(),-2.dp.toPx())
                        close()
                    }
                    drawPath(arrow, Color.Black, style = Stroke(3.dp.toPx()))
                    drawPath(arrow, Color(0xff53f9de))
                }
            }
        })
        setContentView(root)
    }

    fun move(dx: Float, dy: Float) {
        if (!isShowing || root.width < 1 || root.height < 1) return
        point = Offset((point.x + dx).coerceIn(0f,root.width-1f), (point.y + dy).coerceIn(0f,root.height-1f))
        motion(if (down == null) MotionEvent.ACTION_HOVER_MOVE else MotionEvent.ACTION_MOVE)
    }

    fun mouse(event: MotionEvent, captured: Boolean, x: Float = 0f, y: Float = 0f): Boolean {
        if (!isShowing) return false
        val action = event.actionMasked
        if (!captured && action != MotionEvent.ACTION_CANCEL && action != MotionEvent.ACTION_HOVER_EXIT) {
            move(root.width * x - point.x, root.height * y - point.y)
        }
        when (action) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> if (captured) {
                for (i in 0 until event.historySize) move(event.getHistoricalX(i), event.getHistoricalY(i))
                move(event.x, event.y)
            }
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_BUTTON_PRESS ->
                press(event.isButtonPressed(MotionEvent.BUTTON_SECONDARY) ||
                    event.actionButton == MotionEvent.BUTTON_SECONDARY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_BUTTON_RELEASE -> release()
            MotionEvent.ACTION_CANCEL -> release(cancel = true)
            MotionEvent.ACTION_SCROLL -> scroll(event.getAxisValue(MotionEvent.AXIS_VSCROLL))
        }
        return true
    }

    fun press(right: Boolean = false) {
        if (down != null || !isShowing) return
        down = SystemClock.uptimeMillis()
        motion(MotionEvent.ACTION_DOWN, right)
    }

    fun release(cancel: Boolean = false) {
        if (down == null) return
        motion(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP)
        down = null
    }

    fun click(right: Boolean = false) {
        if (down == null) { press(right); release() }
    }

    fun scroll(amount: Float) = motion(MotionEvent.ACTION_SCROLL, wheel = amount)

    private fun motion(action: Int, right: Boolean = false, wheel: Float = 0f) {
        if (!isShowing) return
        val now = SystemClock.uptimeMillis()
        val buttons = when {
            right -> MotionEvent.BUTTON_SECONDARY
            action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE -> MotionEvent.BUTTON_PRIMARY
            else -> 0
        }
        val coords = MotionEvent.PointerCoords().apply {
            x = point.x
            y = point.y
            pressure = if (buttons == 0) 0f else 1f
            setAxisValue(MotionEvent.AXIS_VSCROLL, wheel)
        }
        val prop = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val event = MotionEvent.obtain(down ?: now, now, action, 1, arrayOf(prop), arrayOf(coords),
            0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        try {
            if (action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_SCROLL)
                root.dispatchGenericMotionEvent(event)
            else root.dispatchTouchEvent(event)
        } finally { event.recycle() }
    }

    fun sendKey(event: KeyEvent) = isShowing && root.dispatchKeyEvent(event)
    fun key(code: Int) {
        sendKey(KeyEvent(KeyEvent.ACTION_DOWN,code))
        sendKey(KeyEvent(KeyEvent.ACTION_UP,code))
    }

    fun type(text: String): Boolean {
        if (!isShowing) return false
        val editor = root.findFocus() ?: return false
        val connection = editor.onCreateInputConnection(EditorInfo()) ?: return false
        return connection.commitText(text, 1)
    }
}
