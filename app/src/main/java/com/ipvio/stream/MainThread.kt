package com.ipvio.stream

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * MR TV 2 (2.0.17): Compose state is created and written on the main thread only.
 *
 * Crash seen on 2.0.16 (Android 14): "Reading a state that was created after the snapshot was taken or in a snapshot that has
 * not yet been applied" at Xmltv.channelCount. The guide object (and many other singletons) created their Compose states the
 * first time any thread touched them; when that was a worker thread (guide loader, prewarm on Dispatchers.Default) while the
 * screen was composing, the screen read a state "from the future". Two rules fix the class of bug:
 *  1. every singleton that owns Compose state is created once at app start on the main thread ([StateWarmup]);
 *  2. background loaders publish to Compose with [post] / [MainState] only after their data is ready.
 */
object MainThread {
    private val main: Looper? get() = try { Looper.getMainLooper() } catch (_: Throwable) { null }

    fun isMain(): Boolean { val m = main; return m == null || Looper.myLooper() === m }

    /** Runs [block] now on the main thread, otherwise posts it to the main looper (plain JVM tests without a looper run it at once). */
    fun post(block: () -> Unit) {
        val m = main
        if (m == null || Looper.myLooper() === m) block() else Handler(m).post(block)
    }
}

/**
 * A Compose-visible property that background threads may assign. Compose (main thread) reads the state, which is only ever
 * written on the main thread; other threads read the newest value from a plain field. Speed: the data a loader fills in is
 * ready before the assignment, so the screen sees the new value in the next frame.
 */
class MainState<T>(initial: T) : ReadWriteProperty<Any?, T> {
    private val state = mutableStateOf(initial)
    @Volatile private var latest = initial

    override fun getValue(thisRef: Any?, property: KProperty<*>): T = if (MainThread.isMain()) state.value else latest

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        latest = value
        MainThread.post { state.value = value }
    }
}

/** Creates every singleton that owns Compose state on the main thread at app start (see [MainThread]). */
object StateWarmup {
    /** Source of truth for the regression test: every `object` with Compose state must be listed here. */
    val objects: List<() -> Any> = listOf(
        { AdultGate },
        { AppNav },
        { AppSettings },
        { AppUpdate },
        { AreaSource },
        { Billboard },
        { Boomer },
        { BrowsePrefs },
        { CatFavs },
        { CatPrefs },
        { Catchup },
        { ChannelLists },
        { Classifier },
        { DeadLinks },
        { Design },
        { DesignPreview },
        { Diag },
        { DualPrefs },
        { General },
        { GuidePrefs },
        { HiddenCats },
        { HiddenChannels },
        { History },
        { HomeEdit },
        { IgnoredGroups },
        { LangFilter },
        { Library },
        { LiveCats },
        { LiveFlags },
        { LiveSettings },
        { LiveSource },
        { LiveTimeshift },
        { com.ipvio.stream.locals.LocalsFeature },
        { com.ipvio.stream.locals.LocalsStore },
        { Look },
        { MobilePrefs },
        { NewEpisodes },
        { Parental },
        { PlaybackPrefs },
        { PlaylistStore },
        { Profiles },
        { Recorder },
        { Reminders },
        { RemoteHub },
        { RemoteUi },
        { Renewal },
        { ResumeLog },
        { ScreenAwake },
        { SearchState },
        { SettingsNav },
        { SidebarPrefs },
        { SportAlerts },
        { SportFavs },
        { PayCode },
        { SportFeed },
        { SportFix },
        { SportHubFavs },
        { SportLeagues },
        { SportWatch },
        { ViewLive },
        { WatchStore },
        { Xmltv },
    )

    /** One object at a time, so a failure in one never keeps the others from being created here. */
    fun init() {
        for (o in objects) runCatching { o() }
    }
}
