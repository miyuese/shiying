package com.shiying.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import com.shiying.app.core.AppContainer

/**
 * 应用入口。
 *
 * 这里只做两件事：
 * 1. 装配全局依赖容器（[AppContainer]）——不引 Hilt，手动装配，一眼看得清依赖关系。
 * 2. 配置 Coil 的全局图片加载器（网络图走我们自己的 OkHttp，共享连接池与 UA 策略）。
 */
class ShiYingApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.bootstrap()
        SingletonImageLoader.setSafe(::buildImageLoader)
    }

    private fun buildImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(
                    coil3.network.okhttp.OkHttpNetworkFetcherFactory(
                        callFactory = { container.httpClient }
                    )
                )
            }
            .crossfade(true)
            .build()
}
