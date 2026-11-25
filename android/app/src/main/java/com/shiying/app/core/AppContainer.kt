package com.shiying.app.core

import android.content.Context
import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger
import com.shiying.app.data.ai.AnalyzeClient
import com.shiying.app.data.ai.GenerateClient
import com.shiying.app.data.image.GallerySaver
import com.shiying.app.data.image.ImageProcessor
import com.shiying.app.data.settings.SettingsRepository
import com.shiying.app.data.store.AlbumStore
import com.shiying.app.data.store.ImageStore
import com.shiying.app.data.store.PersonCardStore
import com.shiying.app.data.store.TaskStore
import com.shiying.app.data.store.UsageStore
import com.shiying.app.resolve.IgResolver
import com.shiying.app.resolve.PostResolver
import com.shiying.app.resolve.XhsResolver
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 全局依赖容器。
 *
 * 刻意不引 Hilt：这个 App 的依赖是几条直线（Logger → Resolver → Repository），
 * 手动装配每根线都看得见，出问题不用先理解框架。
 */
class AppContainer(context: Context) {

    val logger = Logger(context)

    val settings = SettingsRepository(context)

    /**
     * 解析走这一个 client。
     * 超时给得偏宽松——图文页体积不小，网络差时 10s 容易误判成失败。
     */
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    val postResolver = PostResolver(
        xhsResolver = XhsResolver(httpClient, logger),
        igResolver = IgResolver(httpClient, logger),
        logger = logger,
    )

    val imageProcessor = ImageProcessor(httpClient, logger)

    val analyzeClient = AnalyzeClient(httpClient, settings, logger)

    val generator = GenerateClient(httpClient, settings, logger)

    // ---------------------------------------------------------------- 本地存储

    val images = ImageStore(context, httpClient, logger)

    val cards = PersonCardStore(context, images, logger)

    val album = AlbumStore(context, images, logger)

    val tasks = TaskStore(context, logger)

    val usage = UsageStore(context, logger)

    val gallery = GallerySaver(context, httpClient, logger)

    val taskRunner = TaskRunner(
        context = context,
        tasks = tasks,
        album = album,
        images = images,
        cards = cards,
        usage = usage,
        generator = generator,
        analyzeClient = analyzeClient,
        processor = imageProcessor,
        settings = settings,
        logger = logger,
    )

    /** 启动时把几个存储读进内存。都是小 JSON，同步读没有感知。 */
    fun bootstrap() {
        // 临时参考脸没有任何索引会回收它：每次启动清一次，语义即「只活到这次运行」。
        // 顺手也兜住了「写到一半进程被杀」留下的残留文件。
        val cleared = images.deleteByPrefix(Constants.FACE_TEMP_PREFIX)
        if (cleared > 0) logger.info(LogStage.STORE, "已清理临时参考脸", "count" to cleared)

        cards.load()
        album.load()
        tasks.load()
        usage.load()
    }
}
