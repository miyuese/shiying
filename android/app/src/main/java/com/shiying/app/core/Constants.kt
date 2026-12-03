package com.shiying.app.core

import kotlin.math.roundToInt

/**
 * 常量（对齐 PC 端 `src/shared/constants.ts`）。
 *
 * 数值都是实测调出来的，改之前先看注释里的理由。
 */
object Constants {

    // ---------------------------------------------------------------- 图片

    /** 送进 AI 前的最长边。和 PC 端一致，保证两端拿到的提示词对得上。 */
    const val MAX_IMAGE_EDGE = 2048
    const val IMAGE_JPEG_QUALITY = 90

    /** 相册缩略图最长边。 */
    const val THUMB_MAX_EDGE = 480

    // ---------------------------------------------------------------- 人物卡

    const val PERSON_CARD_MAX_SOURCES = 5
    const val PERSON_CARD_MAX_COUNT = 20

    /** 三视图卡固定 16:9——三张并排正好填满。 */
    const val PERSON_CARD_ASPECT = "16:9"

    /** 卡名字数上限，与 PC 端输入框的 maxlength 一致。 */
    const val PERSON_CARD_NAME_MAX = 30

    /**
     * 临时参考脸的文件名前缀。
     *
     * 这类图不属于任何人物卡，没有任何索引会回收它，所以 App 启动时按前缀一次清空——
     * 语义就是「只活到这次运行」。也因此**绝对不能直接拿它建卡**：
     * 下次启动清理会把卡里的图删掉，留下一个永远转圈的空壳卡。
     */
    const val FACE_TEMP_PREFIX = "face_tmp"

    // ---------------------------------------------------------------- 相册与任务

    const val ALBUM_PAGE_SIZE = 50
    const val TASK_MAX_KEEP = 50

    /**
     * 使用记录条数上限。
     *
     * 记录只存引用不存图，一条约 300 字节，300 条也在 100KB 内，
     * 所以上限的意义是「别让列表无限长」，不是省空间。
     */
    const val USAGE_MAX_KEEP = 300

    // ---------------------------------------------------------------- 超时（毫秒）

    /**
     * 视觉模型「看图 + 输出约 1200 token」本来就慢，经中转站常超 15 秒。
     * 按 ×2 余量给 120 秒。
     */
    const val ANALYZE_TIMEOUT = 120_000L

    /**
     * 生图超时：同步型中转站是「等生成完才回响应」，实测慢时 5~6 分钟。
     * 给 400 秒，超时后自动重试一次。
     */
    const val GENERATE_TIMEOUT = 400_000L

    /**
     * 人物卡「等响应头」单独上限：实测同一接口成功只需 26~35 秒。
     * 服务商受理后失败却不回响应时，旧逻辑要白等 400 秒，再叠加一次重试约 13 分钟，
     * 用户侧就是「一直生成中」。按实测值留 4 倍余量。
     */
    const val PERSON_CARD_SUBMIT_TIMEOUT = 120_000L

    /** 响应头到了但 body 迟迟不流完时的兜底。 */
    const val BODY_READ_TIMEOUT = 60_000L

    /** 下载生成结果图。 */
    const val DOWNLOAD_TIMEOUT = 90_000L

    const val POLL_INTERVAL = 3_000L

    // ---------------------------------------------------------------- 画幅

    /** UI 选项 → OpenAI size。 */
    val ASPECT_RATIOS: Map<String, String> = linkedMapOf(
        "1:1" to "1024x1024",
        "3:4" to "768x1024",
        "4:3" to "1024x768",
        "9:16" to "768x1344",
        "16:9" to "1344x768",
    )

    val ASPECT_OPTIONS: List<String> = ASPECT_RATIOS.keys.toList()

    /**
     * 配图的输出尺寸：**跟着底图的比例走**，不再固定 3:4。
     *
     * 为什么按比例算而不是查表：底图可能是 3:4、4:5、9:16、甚至横图，
     * 旧实现一律按 3:4 出，竖图被压扁、横图被掰成竖的，用户一眼就看出来"不是这张图的比例"。
     *
     * 算法：长边固定 [SUITE_LONG_EDGE]，短边等比换算后取 8 的倍数（多数服务商要求 8/16 对齐），
     * 再把短边夹进 [SUITE_SHORT_MIN] ~ [SUITE_SHORT_MAX]，防止极端长条图把短边压到没法看。
     */
    fun sizeForSource(width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return FALLBACK_PORTRAIT_SIZE
        val portrait = height >= width
        val shortEdge = (SUITE_LONG_EDGE.toDouble() * minOf(width, height) / maxOf(width, height))
            .roundToInt()
            .coerceIn(SUITE_SHORT_MIN, SUITE_SHORT_MAX)
            .let { it / DIMENSION_STEP * DIMENSION_STEP }
        return if (portrait) "${shortEdge}x$SUITE_LONG_EDGE" else "${SUITE_LONG_EDGE}x$shortEdge"
    }

    /**
     * 接口不认自定义尺寸时的退路。
     *
     * 中转站对 `size` 的宽容度不一样：有的接受任意 8 倍数，有的只认官方三档。
     * 失败后按底图比例挑最近的一档重试一次，总比"改完直接生成不了"好。
     */
    fun officialSizeFor(width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return FALLBACK_PORTRAIT_SIZE
        val ratio = width.toDouble() / height
        return when {
            ratio < 0.85 -> FALLBACK_PORTRAIT_SIZE   // 竖图
            ratio > 1.18 -> "1536x1024"              // 横图
            else -> "1024x1024"                      // 方图
        }
    }

    /** 配图长边。1024x1536 是 gpt-image 系原生竖图档，比旧的 768x1024 多一倍像素。 */
    private const val SUITE_LONG_EDGE = 1536
    private const val SUITE_SHORT_MIN = 512
    private const val SUITE_SHORT_MAX = 1536
    private const val DIMENSION_STEP = 8
    private const val FALLBACK_PORTRAIT_SIZE = "1024x1536"

    /** 生图画质档位（UI 顺序：1K 标准 / 2K 高清 / 4K 超清）。 */
    val GENERATE_QUALITIES = listOf("1K", "2K", "4K")

    /** 画质档位 → API `quality` 字段。1K 保持具体像素、不传 quality。 */
    val QUALITY_TO_API = mapOf(
        "1K" to "auto",
        "2K" to "medium",
        "4K" to "high",
    )

    fun usesRatioQuality(quality: String?): Boolean = quality == "2K" || quality == "4K"
}
