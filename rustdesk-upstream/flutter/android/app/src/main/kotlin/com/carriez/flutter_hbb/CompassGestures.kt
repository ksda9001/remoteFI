package com.carriez.flutter_hbb

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ViewConfiguration
import androidx.annotation.RequiresApi

internal const val COMPASS_ARBITRATION = "compass_arbitration"

/** Runs on the Android main thread. Each segment waits for Android's callback. */
@RequiresApi(Build.VERSION_CODES.O)
internal class CompassGestures(private val service: InputService, initialMode: Boolean) {
    private data class Position(val x: Float, val y: Float)

    private class Gesture(val client: Int, val kind: Int, start: Position, duration: Long = 16) {
        var current = start
        var target = start
        var stroke: GestureDescription.StrokeDescription? = null
        var busy = false
        var ending = false
        var duration = duration
    }

    private val handler = Handler(Looper.getMainLooper())
    private val cursor = mutableMapOf<Int, Position>()
    private var gesture: Gesture? = null
    private var requestedMode = initialMode
    private var effectiveMode = initialMode
    private val dispatched = mutableSetOf<Gesture>()
    private val expiry = Runnable { gesture?.let(::end) }

    fun requestArbitration(enabled: Boolean) {
        requestedMode = enabled
        applyModeIfIdle()
    }

    fun disconnected(client: Int) {
        cursor.remove(client)
        gesture?.takeIf { it.client == client }?.let(::end)
    }

    fun input(client: Int, kind: Int, mask: Int, x: Int, y: Int) {
        if (kind == -1) {
            disconnected(client)
            return
        }
        val active = gesture?.takeIf { it.client == client && !it.ending }
        val scale = SCREEN_INFO.scale.toFloat()
        if (kind == 0) {
            when (mask) {
                TOUCH_PAN_START -> begin(Gesture(client, kind, position(x * scale, y * scale)))
                TOUCH_PAN_UPDATE -> if (active?.kind == kind) {
                    update(active, position(active.target.x - x * scale, active.target.y - y * scale))
                }
                TOUCH_PAN_END -> if (active?.kind == kind) end(active)
            }
            return
        }
        val point = cursor[client] ?: position(x * scale, y * scale)
        when (mask) {
            0, LEFT_MOVE -> {
                val moved = position(x * scale, y * scale)
                cursor[client] = moved
                if (active?.kind == kind) update(active, moved)
            }
            // Older controllers can repeat DOWN when a press resolves to a tap or pan.
            LEFT_DOWN -> if (active?.kind != kind) begin(Gesture(client, kind, point))
            LEFT_UP -> if (active?.kind == kind) end(active)
            RIGHT_UP -> atomicGesture(
                client, point, point, ViewConfiguration.getLongPressTimeout().toLong() + 100
            )
            MOUSE_TYPE_WHEEL, WHEEL_DOWN, WHEEL_UP -> {
                val distance = when (mask) {
                    WHEEL_DOWN -> -WHEEL_STEP
                    WHEEL_UP -> WHEEL_STEP
                    else -> if (y < 0) -MOUSE_WHEEL_STEP else if (y > 0) MOUSE_WHEEL_STEP else return
                }
                atomicGesture(client, point, position(point.x, point.y + distance), WHEEL_DURATION)
            }
            BACK_UP, WHEEL_BUTTON_UP -> {
                if (!effectiveMode || gesture == null) service.onMouseInput(mask, x, y)
            }
        }
    }

    private fun position(x: Float, y: Float): Position {
        val info = SCREEN_INFO
        val right = (info.width * info.scale - 1).coerceAtLeast(0).toFloat()
        val bottom = (info.height * info.scale - 1).coerceAtLeast(0).toFloat()
        return Position(x.coerceIn(0f, right), y.coerceIn(0f, bottom))
    }

    private fun atomicGesture(client: Int, start: Position, finish: Position, duration: Long) {
        begin(Gesture(client, 2, start, duration).apply {
            target = finish
            ending = true
        })
    }

    private fun begin(next: Gesture) {
        val previous = gesture
        if (effectiveMode && previous != null) return
        gesture = next
        armExpiry(next)
        dispatch(next)
    }

    private fun update(touch: Gesture, point: Position) {
        touch.target = point
        armExpiry(touch)
        advance(touch)
    }

    private fun end(touch: Gesture) {
        touch.ending = true
        handler.removeCallbacks(expiry)
        advance(touch)
    }

    private fun armExpiry(touch: Gesture) {
        handler.removeCallbacks(expiry)
        if (!touch.ending) handler.postDelayed(expiry, 10_000)
    }

    private fun advance(touch: Gesture) {
        if (!touch.busy && (touch.ending || touch.current != touch.target)) dispatch(touch)
    }

    private fun dispatch(touch: Gesture) {
        val path = Path().apply {
            moveTo(touch.current.x, touch.current.y)
            lineTo(touch.target.x, touch.target.y)
        }
        val last = touch.ending
        try {
            val stroke = touch.stroke?.continueStroke(path, 0, touch.duration, !last)
                ?: GestureDescription.StrokeDescription(path, 0, touch.duration, !last)
            touch.current = touch.target
            touch.stroke = stroke
            touch.busy = true
            dispatched.add(touch)
            val callback = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(description: GestureDescription) = completed(touch, last)
                override fun onCancelled(description: GestureDescription) = completed(touch, true)
            }
            val description = GestureDescription.Builder().addStroke(stroke).build()
            if (!service.dispatchGesture(description, callback, handler)) completed(touch, true)
        } catch (error: IllegalArgumentException) {
            completed(touch, true)
        }
    }

    private fun completed(touch: Gesture, last: Boolean) {
        touch.busy = false
        dispatched.remove(touch)
        if (gesture === touch) {
            if (last) {
                gesture = null
                handler.removeCallbacks(expiry)
            } else {
                advance(touch)
            }
        }
        applyModeIfIdle()
    }

    private fun applyModeIfIdle() {
        if (gesture == null && dispatched.isEmpty()) effectiveMode = requestedMode
    }
}
