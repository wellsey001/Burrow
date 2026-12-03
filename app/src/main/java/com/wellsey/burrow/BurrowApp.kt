package com.wellsey.burrow

import android.app.Activity
import android.app.Application
import android.os.Bundle
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.wellsey.burrow.data.FileThumbFetcher
import com.wellsey.burrow.data.FileThumbKeyer

class BurrowApp : Application(), ImageLoaderFactory {
    companion object {
        /** True while any Burrow screen is showing. */
        val isVisible get() = started > 0
        @Volatile private var started = 0
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++ }
            override fun onActivityStopped(a: Activity) { started = (started - 1).coerceAtLeast(0) }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                add(FileThumbFetcher.Factory())
                add(FileThumbKeyer())
            }
            .crossfade(120)
            .build()
}
