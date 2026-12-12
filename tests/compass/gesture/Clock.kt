package android.os

object Build { object VERSION_CODES { const val O = 26 } }
class Looper { companion object { fun getMainLooper() = Looper() } }
class Handler(looper: Looper) {
    fun removeCallbacks(task: Runnable) {}
    fun postDelayed(task: Runnable, delay: Long) = true
}
