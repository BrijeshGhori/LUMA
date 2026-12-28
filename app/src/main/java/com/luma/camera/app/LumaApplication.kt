package com.luma.camera.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.video.VideoFrameDecoder

class LumaApplication : Application(), SingletonImageLoader.Factory {

    lateinit var container: LumaAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = LumaAppContainer(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::container.isInitialized) {
            container.onTrimMemory(level)
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(VideoFrameDecoder.Factory())
            }
            .build()
}
