package com.shiying.app.resolve

/** 支持的两个平台。 */
enum class Platform(val label: String) {
    XIAOHONGSHU("小红书"),
    INSTAGRAM("Instagram"),
    UNKNOWN("未知"),
}

/** 从任意分享文本里抽出来的一条链接。 */
data class ExtractedLink(
    val url: String,
    val platform: Platform,
)

/**
 * 帖子里的单张图。
 *
 * `displayUrl` 给界面预览、`originalCandidates` 给下载和送 AI，两者默认指向同一个源图地址——
 * 小红书平台下发的展示地址是服务端叠过水印的版本，不能拿来当预览，否则用户会以为素材提下来就是脏图。
 * 只有拿不到源图文件名时，`displayUrl` 才退回平台展示地址。
 */
data class ResolvedImage(
    val displayUrl: String,
    val originalCandidates: List<String>,
    val width: Int? = null,
    val height: Int? = null,
) {
    val originalUrl: String get() = originalCandidates.firstOrNull() ?: displayUrl
}

/** 解析结果。`images` 为空即视为解析失败，由调用方决定是否降级到 WebView。 */
data class ResolvedPost(
    val platform: Platform,
    val postId: String,
    val sourceUrl: String,
    val title: String? = null,
    val author: String? = null,
    val images: List<ResolvedImage> = emptyList(),
) {
    val isEmpty: Boolean get() = images.isEmpty()
}

/** 解析过程中的失败分类——每一类对应一句不同的提示文案。 */
sealed class ResolveFailure(message: String) : Exception(message) {
    /** 没从文本里认出链接。 */
    class InvalidInput : ResolveFailure("没有识别到小红书或 Instagram 的帖子链接")

    /** 链接有效但平台不认（笔记被删、权限受限）。 */
    class PostUnavailable(detail: String) : ResolveFailure(detail)

    /** 网络层失败。ins 在国内最常见的就是这一类。 */
    class Network(detail: String) : ResolveFailure(detail)

    /** 页面拿到了，但结构变了、抠不出图。 */
    class StructureChanged(detail: String) : ResolveFailure(detail)

    /** 直连失败，建议降级到内置浏览器。 */
    class RequiresWebView(reason: String) : ResolveFailure(reason)
}
