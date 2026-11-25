package com.shiying.app.resolve

/**
 * 从分享文本里抽链接。
 *
 * 小红书的分享文本长这样：
 *   「38 个显瘦穿搭公式，照着穿就行 http://xhslink.com/a/AbCdEf，复制本条信息，打开【小红书】App查看精彩内容！」
 * Instagram 一般是纯链接，或者带一句「Check this out」。
 *
 * 所以不能整段当 URL 用，必须靠正则从文本里捞。捞出来后：
 * - 小红书要**保留 query**（xsec_token 就藏在里面，丢了直接 404）
 * - Instagram 短代码即可
 */
object LinkExtractor {

    /**
     * 2026 年小红书已启用国际域名 `rednote.com`：请求 xiaohongshu.com 会被 302 过去，
     * 所以两个域名都要认，否则用户分享的链接会被判成「未知平台」。
     */
    private val XHS_FULL = Regex(
        """https?://(?:www\.)?(?:xiaohongshu\.com|rednote\.com)/(?:explore|discovery/item)/[0-9a-zA-Z]+(?:\?[^\s，,。、）)】\]]*)?""",
        RegexOption.IGNORE_CASE
    )
    private val XHS_SHORT = Regex(
        """https?://xhslink\.(?:com|cn)/[^\s，,。、）)】\]]+""",
        RegexOption.IGNORE_CASE
    )
    private val IG_POST = Regex(
        """https?://(?:www\.)?instagram\.com/(?:p|reel|reels|tv)/[A-Za-z0-9_-]+""",
        RegexOption.IGNORE_CASE
    )

    /**
     * 按平台优先级依次匹配，命中即返回。
     * 一条文本里可能同时有多个链接（比如同时粘了小红书和 ins），这里只取第一条——
     * 自己用的场景，一次解析一篇笔记比批量更常见，批量留给后续版本。
     */
    fun extract(text: String): ExtractedLink? {
        val normalized = text.trim()
        if (normalized.isEmpty()) return null

        XHS_SHORT.find(normalized)?.let {
            return ExtractedLink(trimTail(it.value), Platform.XIAOHONGSHU)
        }
        XHS_FULL.find(normalized)?.let {
            return ExtractedLink(trimTail(it.value), Platform.XIAOHONGSHU)
        }
        IG_POST.find(normalized)?.let {
            return ExtractedLink(trimTail(it.value), Platform.INSTAGRAM)
        }
        return null
    }

    /** 分享文本里的链接常跟中文标点连着，正则边界不一定切干净，这里再清一次尾部。 */
    private fun trimTail(url: String): String =
        url.trimEnd('.', ',', '，', '。', '、', ')', '）', '】', ']', '!', '！', '?', '？')
}
