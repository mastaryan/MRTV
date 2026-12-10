package com.ipvio.stream

import android.app.Application
import android.os.Build

/**
 * MR TV 2 (fork addition): installs the crash handlers as early as possible – before any screen, service or
 * receiver runs – and sends reports saved by an earlier crash right away (see [CrashReporter]).
 */
class MrtvApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        // Compose states of every singleton (Sports, guide, Live TV, search, ...) are created here on the main thread,
        // never lazily from a worker thread (see MainThread.kt)
        runCatching { SportWatch.init(); SportFeed.latest.size }
        StateWarmup.init()
        // 2.0.17: the cached, verified server address is read right away (no network); the file itself is fetched in the
        // background and never holds up launch or sign-in
        runCatching { ServerAddress.init(this) }
        // Only the main process sends saved reports (the short-lived ":restart" helper process must not send them twice)
        val main = Build.VERSION.SDK_INT < 28 || getProcessName() == packageName
        CrashReporter.install(this, upload = main)
        if (main) runCatching { ServerAddress.fetchAsync(this) }
    }
}
