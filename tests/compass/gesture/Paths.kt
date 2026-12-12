package android.graphics

class Path {
    var startX = 0f
    var endX = 0f
    fun moveTo(x: Float, y: Float) { startX = x; endX = x }
    fun lineTo(x: Float, y: Float) { endX = x }
}
