package dev.ismeraldo.audiomixer

import android.app.Application
import dev.ismeraldo.audiomixer.routing.MixerRuntime

class MixerApp : Application() {
    lateinit var runtime: MixerRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        runtime = MixerRuntime(this)
        runtime.start()
    }
}
