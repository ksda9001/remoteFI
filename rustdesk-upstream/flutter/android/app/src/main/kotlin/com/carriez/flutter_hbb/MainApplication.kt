package com.carriez.flutter_hbb

import android.app.Application
import android.util.Log
import ffi.FFI
import kotlin.concurrent.thread

class MainApplication : Application() {
    internal val documentStorage by lazy { DocumentStorage(this) }

    @androidx.annotation.Keep
    fun rustDocumentStorage(request: String): String = documentStorage.request(request)

    companion object {
        private const val TAG = "MainApplication"
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "App start")
        FFI.configureCompassRole(BuildConfig.COMPASS_RECEIVER)
        FFI.onAppStart(applicationContext)
        thread(name = "compass-easytier-init") {
            CompassEasyTier.ensureStarted(applicationContext)
        }
    }
}
