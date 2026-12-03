package local.animesources

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** Keep exchanging while any app screen is visible, including title and settings screens. */
internal fun installLibrarySync(application: Application) {
    val handler = Handler(Looper.getMainLooper())
    var started = 0
    val tick = object : Runnable {
        override fun run() {
            if (started == 0) return
            LibrarySync.request(application)
            handler.postDelayed(this, SYNC_INTERVAL_MS)
        }
    }
    application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) { if (++started == 1) tick.run() }
        override fun onActivityStopped(activity: Activity) {
            if (--started == 0) { handler.removeCallbacks(tick); LibrarySync.request(application) }
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    })
}
