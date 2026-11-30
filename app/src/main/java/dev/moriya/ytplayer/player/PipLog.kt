package dev.moriya.ytplayer.player

import android.util.Log

/**
 * PiP debug logging (tag `YtPip`) that survives the release
 * build's R8 pass.
 *
 * The release build uses proguard-android-optimize.txt,
 * whose -assumenosideeffects rule treats android.util.Log as
 * side-effect free and strips every call whose result is
 * unused. That silently removed all of the v0.2.5 YtPip
 * lines (Media3's own Log.i output is stripped the same
 * way, which is how the cause was pinned down). Feeding
 * each call's result into a counter that is itself read
 * back into the next line keeps the calls alive.
 */
object PipLog {
    private const val TAG = "YtPip"

    private var emitted = 0

    fun i(msg: String) {
        emitted += Log.i(TAG, "#$emitted $msg")
    }

    fun d(msg: String) {
        emitted += Log.d(TAG, "#$emitted $msg")
    }

    fun w(msg: String, t: Throwable) {
        emitted += Log.w(TAG, "#$emitted $msg", t)
    }
}
