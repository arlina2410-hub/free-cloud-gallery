package com.fcg.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.video.VideoFrameDecoder
import com.fcg.core.work.QueuePumpWorkerFactory
import okio.Path.Companion.toOkioPath

class FcgApplication : Application(), Configuration.Provider, SingletonImageLoader.Factory {
    private val containerDelegate = lazy {
        AppContainer(this, activityProvider = { currentActivity })
    }

    val container: AppContainer by containerDelegate

    private var startedActivities = 0

    @Volatile
    private var currentActivity: Activity? = null

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) {
                    startedActivities++
                    currentActivity = activity
                }

                override fun onActivityResumed(activity: Activity) {
                    currentActivity = activity
                }
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) {
                    startedActivities = (startedActivities - 1).coerceAtLeast(0)
                    if (currentActivity === activity) currentActivity = null
                    // A configuration change (rotation, theme, size) must not relock the Backup
                    // Gallery; only a real background transition does (OD-13 / T01).
                    if (startedActivities == 0 && !activity.isChangingConfigurations) {
                        container.backupAuthController.onAppBackgrounded()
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

    /**
     * Bounded thumbnail caches (20% memory ceiling, 64 MiB disk ceiling) with Coil's video frame
     * decoder registered for local video thumbnails. No crossfade is configured, so thumbnails
     * appear immediately and reduced-motion users see no decorative animation.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            }
            .build()
}
