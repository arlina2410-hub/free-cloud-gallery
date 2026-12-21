package com.fcg.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.work.Configuration
import com.fcg.core.work.QueuePumpWorkerFactory

class FcgApplication : Application(), Configuration.Provider {
    private val containerDelegate = lazy { AppContainer(this) }

    val container: AppContainer by containerDelegate

    private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) {
                    startedActivities++
                }

                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) {
                    startedActivities = (startedActivities - 1).coerceAtLeast(0)
                    if (startedActivities == 0) {
                        container.backupGalleryAuthGate.onAppBackgrounded()
                    }
                }

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(QueuePumpWorkerFactory(container.queueWorkRunner))
            .build()
}
