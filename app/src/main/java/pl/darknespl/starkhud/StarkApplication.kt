package pl.darknespl.starkhud

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Applies the same system-bar policy to every Stark activity, not only the
 * launcher. External apps keep Android's bars because this process cannot and
 * should not rewrite another app's window.
 */
class StarkApplication : Application(), Application.ActivityLifecycleCallbacks {

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityResumed(activity: Activity) {
        val prefs = Prefs(activity)
        Holo.apply(prefs.theme)
        activity.applySystemBars(
            fullHud = prefs.tylkoStark || prefs.fullHud,
            hideStatusBar = prefs.hideStatusBar
        )
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
