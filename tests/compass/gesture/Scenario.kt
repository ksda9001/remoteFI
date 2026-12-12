package com.carriez.flutter_hbb

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.os.Handler

const val LEFT_DOWN = 9
const val LEFT_MOVE = 8
const val LEFT_UP = 10
const val RIGHT_UP = 18
const val BACK_UP = 66
const val WHEEL_BUTTON_UP = 34
const val WHEEL_DOWN = 523331
const val WHEEL_UP = 963
const val MOUSE_TYPE_WHEEL = 3
const val MOUSE_WHEEL_STEP = 90
const val TOUCH_PAN_START = 4
const val TOUCH_PAN_UPDATE = 5
const val TOUCH_PAN_END = 6
const val WHEEL_STEP = 120
const val WHEEL_DURATION = 50L
object SCREEN_INFO { const val scale = 1; const val width = 500; const val height = 500 }

class InputService : AccessibilityService() {
    data class Dispatch(val description: GestureDescription, val callback: GestureResultCallback) {
        fun complete() = callback.onCompleted(description)
        fun cancel() = callback.onCancelled(description)
    }
    val dispatched = mutableListOf<Dispatch>()
    fun dispatchGesture(description: GestureDescription, callback: GestureResultCallback, handler: Handler): Boolean {
        dispatched.add(Dispatch(description, callback))
        return true
    }
    fun onMouseInput(mask: Int, x: Int, y: Int) {}
}

fun main() {
    val service = InputService()
    val control = CompassGestures(service, true)
    fun mouse(client: Int, mask: Int, x: Int = 0) = control.input(client, 1, mask, x, 100)
    fun point(client: Int, x: Int) = mouse(client, 0, x)
    val events = service.dispatched
    point(1, 50)
    point(2, 100)
    mouse(1, LEFT_DOWN)
    mouse(2, LEFT_DOWN)
    control.requestArbitration(false)
    mouse(2, LEFT_DOWN)
    check(events.size == 1)
    point(1, 60)
    events.last().complete()
    check(events.size == 2 && events.last().description.stroke.path.endX == 60f)
    mouse(1, LEFT_UP)
    events.last().complete()
    check(events.size == 3 && !events.last().description.stroke.continues)
    mouse(2, LEFT_DOWN)
    check(events.size == 3)
    events.last().complete()

    mouse(1, LEFT_DOWN)
    val interrupted = events.last()
    mouse(1, LEFT_DOWN)
    check(events.size == 4) { "duplicate press restarted the current gesture with arbitration off" }
    mouse(2, LEFT_DOWN)
    check(events.size == 5 && events.last().description.stroke.path.endX == 100f)
    interrupted.cancel()
    control.requestArbitration(true)
    val second = events.last()
    mouse(1, LEFT_DOWN)
    check(events.size == 6)
    second.cancel()
    control.disconnected(1)
    events.last().complete()
    check(!events.last().description.stroke.continues)
    events.last().complete()

    mouse(2, LEFT_DOWN)
    val count = events.size
    mouse(1, LEFT_DOWN)
    check(events.size == count)
    events.last().complete()
    mouse(2, LEFT_UP)
    events.last().complete()
    mouse(1, LEFT_DOWN)
    check(events.size == count + 2)
    println("PASS: gesture ownership, interruption when off, both deferred transitions, disconnect and handoff")
}
