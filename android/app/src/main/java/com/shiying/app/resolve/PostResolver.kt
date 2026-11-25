package com.shiying.app.resolve

import com.shiying.app.core.log.LogStage
import com.shiying.app.core.log.Logger

/**
 * 解析总入口：按平台分发。
 *
 * 只做分发和统一错误包装，具体解析各归各的 Resolver——
 * 两个平台的实现差异极大（一个读 JSON、一个读 HTML 里的 JSON 片段），
 * 硬塞进一个类只会让后面维护的人痛苦。
 */
class PostResolver(
    private val xhsResolver: XhsResolver,
    private val igResolver: IgResolver,
    private val logger: Logger,
) {

    suspend fun resolve(link: ExtractedLink): ResolvedPost {
        logger.info(LogStage.RESOLVE, "开始解析", "platform" to link.platform.label)
        return when (link.platform) {
            Platform.XIAOHONGSHU -> xhsResolver.resolve(link)
            Platform.INSTAGRAM -> igResolver.resolve(link)
            Platform.UNKNOWN -> throw ResolveFailure.InvalidInput()
        }
    }

    /** 从原始文本一步到位：抽链接 → 解析。UI 只调这一个方法。 */
    suspend fun resolveText(text: String): ResolvedPost {
        val link = LinkExtractor.extract(text) ?: run {
            logger.warn(LogStage.INPUT, "未识别到链接", "length" to text.length)
            throw ResolveFailure.InvalidInput()
        }
        logger.info(LogStage.INPUT, "识别到链接", "url" to link.url.take(100), "platform" to link.platform.label)
        return resolve(link)
    }
}
