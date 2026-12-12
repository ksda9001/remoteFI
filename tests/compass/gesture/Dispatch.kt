package android.accessibilityservice

import android.graphics.Path

open class AccessibilityService {
    open class GestureResultCallback {
        open fun onCompleted(description: GestureDescription) {}
        open fun onCancelled(description: GestureDescription) {}
    }
}

class GestureDescription(val stroke: StrokeDescription) {
    class StrokeDescription(val path: Path, start: Long, duration: Long, val continues: Boolean) {
        fun continueStroke(path: Path, start: Long, duration: Long, continues: Boolean): StrokeDescription {
            check(this.continues && this.path.endX == path.startX)
            return StrokeDescription(path, start, duration, continues)
        }
    }
    class Builder {
        private var stroke: StrokeDescription? = null
        fun addStroke(stroke: StrokeDescription) = apply { this.stroke = stroke }
        fun build() = GestureDescription(stroke!!)
    }
}
