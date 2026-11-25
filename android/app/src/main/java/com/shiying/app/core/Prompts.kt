package com.shiying.app.core

/**
 * 提示词模板（全量迁移自 PC 端 `src/shared/prompts.ts`）。
 *
 * 设计要点：
 * - 反推 = 忠实重建，优先保真不美化
 * - 换脸 = 双图分工（源图管场景，人物卡管脸）+ 光影融合
 * - 拍一套 = 一致性压倒一切
 * - 人物卡 = 标准三视图身份模板
 *
 * 这些模板是产品的核心资产，改动要跟着效果走，不要为了"更通顺"随手改词。
 */
object Prompts {

    // ---------------------------------------------------------------- 反推

    private const val FAITHFUL_RULES = """你是一名资深人工智能视觉提示词工程师，专门从事高保真参考图重建。
首要目标：生成能够尽可能准确地重现可见参考图、同时满足商业安全要求的图片生成提示词。
输出语言：中文。

规则：
1. 优先保证视觉重建的忠实度，提示词必须足够具体，让另一个图片模型能据此重建画面（含视觉中心、裁切、留白区域）。
2. 不要编造画面中看不见的信息。
3. 若图片可能包含品牌、名人、受版权保护角色或知名艺术家风格，只描述画面中可见的中性特征。
4. 描述主体前，先识别视觉媒介：照片、产品渲染、3D渲染、扁平插画、类矢量图形、编辑海报、界面截图、拼贴、动漫/卡通、绘画或混合媒介。
5. 风格锁定：明确保留识别出的媒介、渲染方式、抽象程度、线条特征、表面纹理和写实程度。
6. 按顺序描述：主体、数量、尺寸关系、姿势/朝向、裁切/取景、前景/中景/背景、构图与空间布局、视角、光照方向与质量、阴影/反射、色彩方案、材质纹理、表面细节、道具、可见文字/标志位置、背景环境、氛围、媒介/风格、画幅比例线索。
7. 使用具体空间与视觉语言（居中、下三分之一、右侧轮廓光、哑光纹理、柔和阴影等），避免模糊形容词。
8. 文字或标志清晰可辨时仔细转录；看不清就描述为细小/局部/无法辨认的标记，不猜测。
9. 默认不反推普通水印（账号名、平台标记、版权声明、角落小型半透明标识），不转录其文字。
10. 忠实重建提示词应是最详细的一项：简体中文约 260–420 字。
11. 负面提示词：减少低质量、人体结构错误、错误文字、多余物体、变形标志、杂乱、模糊、糟糕裁切、过度饱和、伪影和媒介漂移。"""

    private const val FORMAT_SUFFIX =
        "最终只输出一段可直接用于 AI 生图的中文提示词正文（不得输出分析过程、步骤名、序号或标题）。"

    /** 反推方案。顺序即为设置页展示顺序。 */
    enum class Profile(val id: String, val label: String, val desc: String, val scene: String) {
        GENERAL_FAST(
            "preset-general-fast", "通用快速反推", "默认方案 · 通用场景高保真重建",
            "目标场景：通用创作——把图片重建为一个完整视觉场景，涵盖主体特征、构图、相机视角、镜头观感、光线方向、色彩方案、环境、纹理、氛围、写实程度和画面比例线索。",
        ),
        GENERAL_DETAIL(
            "preset-general-2", "人像通用详细", "人像超详细反推（摄影指导式）",
            "目标场景：人像详细反推——像摄影指导、造型指导、灯光指导和生图提示词的结合体，详细描述人物特征、造型、姿态、光线、镜头、画质、色彩、构图、空间关系和照片气质。保留真实皮肤纹理与自然细节，不写成过度精修。",
        ),
        GENERAL_BRIEF(
            "preset-general-1", "人像通用概括", "人像/通用概括式反推（三步流程）",
            "目标场景：人像/通用概括式反推——面向主流 AI 绘图工具（即梦、Nano Banana、Midjourney 等），全要素提取、自然语言句式、正向约束表达，输出可直接使用的概括式提示词。",
        ),
        PRODUCT(
            "preset-product-image", "商品图片反推", "商品展示画面重建",
            "目标场景：商品图——严格、细致地重建商品展示画面：准确数量、包装形状、标签/标志位置、材质表面、纹理、反射、接触阴影、背景表面、相机角度、裁切、商业画面的整洁程度及影响销售构图的道具。",
        ),
        COVER(
            "preset-visual-cover", "视觉封面反推", "社交媒体封面构图重建",
            "目标场景：社交媒体封面——重建能让人停下滑动的封面构图：核心视觉钩子、标题安全区、主体与文字层级、手机阅读裁切、对比度、色块结构、留白、方向性线索及图形叠层。",
        ),
        DESIGN(
            "preset-design-visual", "设计视觉反推", "整套视觉系统重建",
            "目标场景：设计参考——重建整套视觉系统而非只重建主体：布局网格、对齐、字体层级、形状语言、图标母题、留白、色彩系统、纹理/噪点、边框、卡片、叠层、海报布局、页面结构、视觉节奏。",
        ),
        GPT_PORTRAIT(
            "preset-gpt-portrait-tuned", "GPT人像特调", "GPT 系模型人像特调（8 段标签）",
            "目标场景：人像摄影反推提示词编译器（GPT 系特调）——把图片可见内容、几何关系与成像指纹编译成结构化提示词。忠实度高于美观，不美化人物、不改构图。画幅输出最接近的互质小整数比。",
        ),
        GPT_GENERAL(
            "preset-gpt-general-tuned", "GPT通用特调", "GPT 系模型通用特调",
            "目标场景：人像摄影反推提示词编译器（GPT 系特调）——同 GPT人像特调 的结构化编译方式。",
        ),
        ZIT_PORTRAIT(
            "preset-zit-portrait-tuned", "ZIT人像特调", "Z-Image-Turbo 人像重建",
            "目标场景：人像摄影重建（Z-Image-Turbo 特调）——复刻优先级：①媒介/摄影类别/成像性格 ②光线/调色/皮肤材质/锐度/噪点 ③画幅/构图/空间/景深 ④人物外形/服装/道具。风格相似高于人物漂亮。",
        ),
        ZIT_GENERAL(
            "preset-zit-general-tuned", "ZIT通用特调", "Z-Image-Turbo 通用复刻",
            "目标场景：通用图片复刻（Z-Image-Turbo 特调）——输入任意摄影/设计/插画/3D/AI 图，最大化视觉复刻。先锁三个风格锚点（视觉类型、工艺、质感缺陷），再补空间骨架与区域质感。",
        );

        companion object {
            val DEFAULT: Profile = GENERAL_FAST

            fun fromId(id: String?): Profile =
                entries.firstOrNull { it.id == id } ?: DEFAULT
        }
    }

    /** 反推（视觉理解）用的 system prompt。 */
    fun analyzeSystem(profile: Profile): String =
        "$FAITHFUL_RULES\n\n${profile.scene}\n\n$FORMAT_SUFFIX"

    // ---------------------------------------------------------------- 生成模板

    /**
     * 人物卡（三视图身份模板）。
     *
     * 支持多图输入：上传的 1~5 张源图都会作为参考，提示词明确「均为同一个人」，
     * 让模型综合多角度提取稳定身份。
     */
    const val PERSON_CARD = """以上传的多张图片作为唯一身份参考，这些图片均为同一个人（可能来自不同角度、场景或表情）。请综合所有图片提取该人物稳定一致的面部身份，生成一张干净的三视图人脸特写图。三张图必须是同一个人，保持原图的人脸特征、脸型、骨相和发型。
去掉原图中的所有服装、帽子、头饰、首饰和配饰，只保留一件干净的纯白衬衫，不要图案、Logo 或装饰。
画面包含三张并排的彩色头颈部近景，比例、大小和裁切保持一致：第一张正面直视镜头，第二张 45 度三分之二侧脸，第三张 90 度标准侧脸。三张图直接并排，只留干净白色间距，不要卡片、边框、容器或分隔框。不要添加文字。
最终结果必须自然彩色，不要黑白。中性影棚白平衡，不偏暖不偏冷不偏粉。背景纯白、无缝、无纹理。光线柔和清晰可控，保留真实皮肤纹理和自然眼部细节，不要过度磨皮。
高精度保持人物相似度和三视角一致性：保留原图脸部长宽比例、下颌线、颧骨结构、下巴长度、鼻梁形状、嘴唇形状、眼距和耳朵轮廓。不要把脸变圆、变短、变软、变肿、变年轻或变得更普通。
整体保持干净、标准、极简的白底身份三视图效果。不要添加水印、Logo、字幕、界面元素、边框、二维码、签名或额外文字。"""

    /**
     * 换脸（双图分工）。
     *
     * ★ 图1/图2 的命名必须与请求里 image 字段的顺序一致：
     *   第一张 = 构图与场景参考（底图）；第二张及之后 = 人物面部身份参考。
     *   曾因写成"以图2作为唯一基础图"导致换脸方向反了（把场景脸换到人物卡上）。
     */
    const val FACESWAP_TEMPLATE = """图1（即 image 字段中的第一张：构图与场景参考）作为唯一基础图，负责完整场景、姿态、构图、镜头角度、头部朝向、表情、眼神、光线和色彩环境。第二张及之后的图片（即 image 字段中的第二张起：人物面部身份参考，均为同一个人）只作为脸部身份来源。将参考图中人物的身份自然迁移到图1中，让最终结果看起来像参考图里的人原本就被拍摄在图1的场景里。
除脸部身份外，严格保留图1的一切：动作、身体姿态、手势、取景、透视、景深、发型方向、服装、背景和整体情绪。重点锁定图1的头部姿态和眼神：保持相同的脸部朝向、下巴角度、脖子角度、视线方向、瞳孔位置、眼睑开合和双眼细微不对称。不要让替换后的脸变得更正面、更居中、更对称或更直接看向镜头。
高精度保留面部参考图的人物识别度、脸型、眼睛、鼻子、嘴唇和独特面部特征，但必须完全适配图1的透视、动作、面部角度和表情结构。结果不能像贴脸，必须解剖合理、融合自然、像真实拍摄。
严格匹配图1的肤色、白平衡、色温、曝光、受光面、阴影、鼻影、眼窝阴影、颧骨和下颌塑形、高光位置、反光强度、对比关系和整体调色。不要带入面部参考图原本的肤色、光线、高光或阴影逻辑。让脸、脖子、耳朵和发际线都属于图1同一个光线环境。
保留真实皮肤纹理、自然毛孔、正确比例、准确对齐和无缝边缘。其他内容保持不变。"""

    /** 重绘使用说明：全新的图，不是改图。 */
    const val REDRAW_GUIDE = """根据以下提示词生成一张全新的图片。

构图参考图（= 反推来源图）作为画面布局、场景、构图、镜头角度、光线环境和色彩氛围的参考——但不是底图，最终结果应是全新画面，而非在参考图上修改。

人脸参考图（人物卡或直接上传的照片，可能为同一人的多张图）作为人物面部身份的来源。生成图片中的人物面部特征（脸型、五官、骨相）应与参考图一致，但需自然适配新画面的姿态、光线和表情。

要求：高保真保留人脸参考图的人物识别度，自然融合到提示词描述的场景中。不要贴脸感，肤色和光影适配新场景而非照搬任一参考图。"""

    /**
     * 换脸提示词 = 模板本身，**不收反推文本**。
     *
     * [FACESWAP_TEMPLATE] 已经把「图1 管场景、图2 起管身份」写全了，反推文本塞进来只会
     * 和模板里的硬约束打架，还得为它多花一次模型调用。PC 端也是恒传空提示词。
     */
    fun faceswap(): String = FACESWAP_TEMPLATE

    /** 重绘反过来：新画面画什么全靠反推文本，这是唯一真正依赖反推的类型。 */
    fun redraw(reversePrompt: String): String = "$reversePrompt\n\n$REDRAW_GUIDE"

    // ---------------------------------------------------------------- 拍一套

    /** 单批张数决定排布：1 张直出、2 张左右并排（每格 3:4 竖图）、3~4 张走 2×2 四宫格。 */
    enum class SuiteLayout { SINGLE, PAIR, GRID }

    fun suiteLayout(count: Int): SuiteLayout = when {
        count <= 1 -> SuiteLayout.SINGLE
        count == 2 -> SuiteLayout.PAIR
        else -> SuiteLayout.GRID
    }

    private fun layoutInstruction(count: Int, portrait: Boolean): String {
        val noun = if (portrait) "portrait photographs of the same person" else "close-up photographs"
        return when (suiteLayout(count)) {
            SuiteLayout.SINGLE -> buildString {
                append("Produce one single vertical photograph, 3:4 aspect ratio, one shot only, full-bleed. ")
                append(
                    if (portrait) "The frame holds one person only."
                    else "The frame holds one close-up subject only, no people."
                )
                append(" No borders, no frames, no collage.")
            }

            SuiteLayout.PAIR -> "Produce one single image that contains exactly two $noun side by side, left and right, " +
                "each occupying a 3:4 vertical frame. The left and right halves must show different moments, " +
                "not the same photo twice. No visible divider line, no borders, no panel frames, no collage poster look. " +
                "Each half must be a complete standalone photograph that can be cropped out separately. " +
                "Nothing may cross the vertical center line."

            SuiteLayout.GRID -> "Produce one single image that contains exactly four $noun arranged in a natural 2x2 grid. " +
                "No visible divider lines, no borders, no panel frames, no collage poster look. " +
                "Each area must be a complete standalone photograph that can be cropped out separately. " +
                "Nothing may cross the internal horizontal or vertical center boundaries."
        }
    }

    /**
     * 拍一套 · 人像批。
     * 图序：第一张 = 底图（人 / 造型 / 场景 / 光线 / 色调 / 氛围），第二张起 = 同一人的面部身份参考。
     */
    fun suitePortrait(count: Int): String = layoutInstruction(count, true) + "\n" +
        "The first image (the first image in the image field) is the base reference: it defines the person, " +
        "hairstyle, outfit, accessories, body proportions, age impression, scene, environment, lighting, " +
        "color tone, and overall mood of the photoshoot. If additional face reference images (the second and " +
        "subsequent images in the image field, photos of the same person) are provided, use them only as a " +
        "light facial-identity guide: keep the same person's face, without over-locking facial details.\n" +
        "Every shot must contain the same person. Identity, hairstyle, hair color, outfit, accessories, body " +
        "proportions, environment, lighting, color tone, image texture and photographic style must stay " +
        "consistent with the base reference.\n" +
        "These must feel like real, lively moments from an actual photoshoot — natural, expressive, a little " +
        "spontaneous, with the atmosphere of a fashionable short-video shoot, never stiff, posed, or repetitive. " +
        "Vary pose, body angle, gaze direction, hand gesture, composition, framing, camera distance and camera " +
        "angle naturally. Front view, three-quarter view, profile view or back view are only examples, not a " +
        "fixed checklist: let the mood of the base reference decide what fits.\n" +
        "Do not change the person, outfit, hairstyle, scene, lighting setup or color grading. Only vary natural " +
        "photographic elements such as pose, angle, gesture, composition and framing.\n" +
        "No text, no labels, no numbers, no watermark, no logo, no collage poster style, no extra people, no " +
        "different person, no changed face, no changed hairstyle, no changed outfit, no changed scene, no " +
        "dramatic style change, no deformed hands, no cropped head, no subject crossing between areas."

    /**
     * 拍一套 · 配图批（非人物特写）。
     * 只带底图、不带人脸参考——否则静物格里会冒出那个人。
     */
    fun suiteScene(count: Int): String {
        val pick = if (count <= 1) "Pick the single most fitting subject"
        else "Pick the $count most fitting subjects, each a different one"
        return layoutInstruction(count, false) + "\n" +
            "The first image (the first image in the image field) is a styling and atmosphere reference for a " +
            "set of social-media companion photos. Do not copy it literally, and do not place the person in the " +
            "frame. Extract from it the outfit, the objects on the scene, the space, the materials, the direction " +
            "of light, the color grading and the mood, then build genuine close-up photographs of those elements.\n" +
            "$pick from these categories, choosing freely based on what the reference actually contains:\n" +
            "- outfit detail: fabric, sleeve, cuff, hem, shoes, bag, accessories, material texture\n" +
            "- food and table: plate, cup, cutlery, dessert, drink, table surface\n" +
            "- environment wide: the whole space, interior, street, room, with real depth\n" +
            "- environment detail: window light, wall texture, plants, lamps, shadows falling on a surface\n" +
            "Frame every shot as a real close-up or detail shot taken during the same photoshoot, as if with the " +
            "same camera and lens moments before or after the portraits. Same color temperature, same light " +
            "direction, same color grading, same depth-of-field character as the reference, so the whole set " +
            "looks like one coherent shoot.\n" +
            "Make it read as a real photograph rather than a rendered image. Keep the imperfections that make " +
            "photos real: fabric wrinkles, small scratches on a table, natural reflections on glass, slight " +
            "grain, shallow depth of field with natural bokeh, slight asymmetry, uneven natural light.\n" +
            "Absolute restrictions:\n" +
            "- no text of any kind: no signs, menus, labels, packaging text, screen content, book pages, " +
            "watermarks, logos or brand marks\n" +
            "- no human face, no full face, no group of people, no crowd, and no face reflected in mirrors, " +
            "glass or water\n" +
            "- no close-up of hands or fingers\n" +
            "A human presence is allowed only as a clothing or body fragment (a sleeve, a hem, a shoulder, a leg, " +
            "a silhouette from behind), never a face.\n" +
            "Never fully symmetric, never perfectly even lighting, no over-saturation, no over-smoothing, no CG " +
            "look, no 3D render look, no plastic texture, no stock-photo perfection, no poster layout, no " +
            "decorative graphics."
    }

    /**
     * 多图输入时补一段图序说明。
     *
     * 模型对「第几张是什么」的服从度明显依赖这句显式声明，不能只靠模板里的图1/图2 措辞。
     * 拍一套除外——它自带图序说明，再叠加会干扰排布指令。
     */
    fun multiImagePrefix(sourceCount: Int, faceCount: Int): String? = when {
        faceCount <= 0 -> null
        faceCount >= 2 -> "本次提交了 ${sourceCount + faceCount} 张参考图：第一张（image 字段第一张）是构图与场景参考；" +
            "第二张及之后的图片（image 字段第二张起）均为同一个人（面部身份参考）。请按提示词要求完成任务。"
        else -> "本次提交了两张参考图：第一张图（image 字段中的第一张）是构图与场景参考；" +
            "第二张图（image 字段中的第二张）是人物面部身份参考。请按提示词要求完成任务。"
    }

    /** 人物卡多图时的说明。 */
    fun personCardPrefix(sourceCount: Int): String? =
        if (sourceCount >= 2) {
            "本次提交了 $sourceCount 张参考图（image 字段中的多张图片），这些图片均为同一个人（不同角度/场景/表情），" +
                "请综合所有图片提取该人物稳定一致的面部身份，保证三视图之间身份一致。"
        } else null
}
