# 拾影 ShiYing · Android

> 网页图片 AI 工具的原生安卓版。小红书 / Instagram 帖子链接 → 提取照片 → 选一张 → 反推提示词 / 换脸 / 重绘 / 拍一套。

技术方案见 `../docs/方案-拾影安卓版-技术方案-2026-11-21.md`，
链接提取的调研过程见 `../docs/调研-链接提取技术方案-2026-11-21.md`。

---

## 当前进度

阶段一、二、三已全部落地（2026-11-21），可安装的 debug APK 已构建通过。

### 提取侧

- 小红书解析：链接抽取 → 短链跟随 → 笔记页 → `__INITIAL_STATE__` → imageList → 原图还原
  - **新旧两套页面结构都支持**（`XhsStateParser`）：新版 `rednote.com`（Vue SSR，`noteData.data.noteData`）+ 旧版 `xiaohongshu.com`（React SSR，`noteDetailMap`）
  - 新结构的明文 `http://` 图片地址自动升级为 `https://`（OkHttp 在 Android 上会拒绝明文）
- Instagram 解析：Googlebot UA → `data-sjs` JSON → `image_versions2`
- 入口三条：粘贴、系统分享（`ACTION_SEND`）、**剪贴板自动识别**（绕开小红书自绘分享面板的限制）
- 原画质下载：单张 / 整篇，直写 MediaStore（`Pictures/拾影`），不重编码不缩放

### 工作台（选中一张图之后）

| 操作 | 需要什么 | 说明 |
|---|---|---|
| 反推提示词 | 无 | 最轻的一条路，只吃「场景侧」信息 |
| 重绘 | 人物卡 | 这张图当构图参考，出全新画面 |
| 换脸 | 人物卡 | 这张图管场景，脸从卡来 |
| 拍一套 | 可选人物卡 | 4 人像 / 2+2 / 4 配图，自动切分成单张 |
| 自定义 | 可选人物卡 | 自己写提示词 + 画幅 |
| 存原图 | 无 | 直接进系统相册 |

- 反推结果**可直接编辑**，「改词生成」把改后的词带进自定义流程
- 换脸 / 重绘若还没反推过，会在提交后自动先反推一次，用户只需按一次
- 拍一套按张数自适应画幅（1 张 3:4、2 张 3:2、4 张 1:1），切分用 `GridSplitter` 等分，**比例天然不变**

### 数据与任务

- 人物卡：源图 1~5 张 → 三视图生成 / 成品卡直接导入、设默认、重做、删除
- 相册：生成结果与原图统一入库，超过 400 张自动清最旧（连文件一起删）
- 任务：串行执行（中转站对并发不友好）、进度落 `TaskStore`、**前台服务保活**（`TaskService`，切出去也不会被系统回收）
- 设置：**反推 / 生图两套独立接口**（地址 / Key / 模型）、10 档反推方案、画质 1K/2K/4K、DEBUG 开关、存储占用
- 日志：9 个阶段标签 + 耗时 + 键值对，按阶段色标渲染，可复制

### 内置预设（自用）

`SettingsRepository` 的默认值对齐 PC 端实际在用的那一套，装完不填任何东西就能直接生成：

| 项 | 值 |
|---|---|
| 接口地址 | `https://717333.xyz/v1`（生图与反推同一个） |
| 生图模型 | `gpt-image-2.6-sunburst` |
| 反推模型 | `mimo-v2.5` |
| 反推方案 | `preset-gpt-portrait-tuned`（GPT人像特调） |
| API Key | 硬编码在 `DEFAULT_API_KEY` |

代价是 Key 明文躺在 APK 里，谁拿到安装包都能反编译看到——这是自用场景下刻意的取舍，不对外分发。设置页填过值之后会覆盖默认值，换号不用改代码。

### 尚未做

- **WebView 兜底层**：解析失败且页面需要登录态时的最后一条路（代码里已留 `ResolveFailure.RequiresWebView` 分类，未接 UI）
- 人物卡重命名 UI（store 有 `rename`，界面未开口）
- 拍一套「3 张」档位（服务商/prompt 层面 3 张等价于 4 宫格，故未开放）
- Android 9 及以下的存储运行时权限（只在 `maxSdkVersion=28` 声明了 `WRITE_EXTERNAL_STORAGE`，未请求）

---

## 环境与构建

| 项 | 版本 |
|---|---|
| JDK | 25（Android Studio 自带的 JBR） |
| Android SDK | Platform 37.2（`compileSdk = 37` + `compileSdkMinor = 2`） |
| Gradle | 9.9.2（wrapper 已生成） |
| AGP | 9.5.2 |
| Kotlin | 2.4.21（通过根 buildscript 覆盖 AGP 内置的 KGP 2.2.10） |
| minSdk | 26 |

```bash
cd android
./gradlew :app:assembleDebug      # 产物 app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest  # 单元测试
```

> 用 Android Studio 打开 `android/` 目录也可以直接构建，`local.properties` 已指向本机 SDK。

### 两个踩过的坑（供以后参考）

1. **AGP 9 内置 Kotlin，不能再 apply `org.jetbrains.kotlin.android`**——会直接报错让你移除。同时 `kotlinx-serialization` 插件也不需要：本项目只用 `JsonElement` 手动读写 JSON，没有 `@Serializable` 类。
2. **KGP 版本必须手动提到 2.4.x**。AGP 9.5 内置的是 2.2.10，但 Compose 1.13 和 kotlinx-serialization 1.13 的 stdlib 已经是 2.4.x，编译器版本低了会读不了它们的 metadata，报满屏的 `incompatible version of Kotlin`。解法是在根 `build.gradle.kts` 的 `buildscript.dependencies` 里 `classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")`。

---

## 目录结构

```
app/src/main/java/com/shiying/app/
├── ShiYingApp.kt            应用入口（装配 AppContainer + 启动加载 + Coil）
├── MainActivity.kt          单 Activity；接系统分享 Intent 与剪贴板
├── core/
│   ├── AppContainer.kt      手动依赖装配（不引 Hilt）
│   ├── TaskRunner.kt        任务编排：换脸/重绘/拍一套/人物卡，串行 + 保活
│   ├── TaskService.kt       生成期前台服务（防进程被回收）
│   ├── Prompts.kt           提示词模板（10 档反推方案 + 换脸/重绘/拍一套/人物卡）
│   ├── Constants.kt         画幅、画质、超时、上限
│   └── log/Logger.kt        结构化日志（阶段/耗时/脱敏/滚动落盘）
├── data/
│   ├── ai/AnalyzeClient.kt  反推：chat/completions
│   ├── ai/GenerateClient.kt 生图：images/edits（多图、同步/异步、四种返回结构）
│   ├── image/ImageProcessor.kt  下载 → 缩放 → base64（喂视觉模型）
│   ├── image/GridSplitter.kt    拍一套拼图切分（等分，比例不变）
│   ├── image/GallerySaver.kt    原画质直写系统相册
│   ├── store/               ImageStore / PersonCardStore / AlbumStore / TaskStore / JsonFile
│   └── settings/SettingsRepository.kt  DataStore 设置（反推与生图两套）
├── resolve/
│   ├── LinkExtractor.kt     从分享文本里抽链接（含单元测试）
│   ├── PostResolver.kt      按平台分发
│   ├── XhsResolver.kt       小红书：发请求、拿页面
│   ├── XhsStateParser.kt    小红书：state 的纯解析（新旧两套结构，含单元测试）
│   ├── IgResolver.kt        Instagram
│   └── ResolvedPost.kt      模型 + 失败分类
└── ui/                      Compose 界面
    ├── AppRoot.kt           外壳 + 底部四页签 + 提示条
    ├── ExtractScreen.kt     提取：输入 / 网格 / 全屏预览 / 三个操作面板
    ├── AlbumScreen.kt       相册 + 任务进度
    ├── PersonCardScreen.kt  人物卡
    ├── SettingsScreen.kt    设置
    ├── LogScreen.kt         日志
    └── Components.kt        共用小组件
```

### 为什么存储不用 Room

人物卡、相册、任务三个表加起来最多几百条，全量读写 JSON 只要几毫秒，
却省掉 schema、迁移、DAO 三层样板。图片本体走文件系统 + 相对文件名
（存绝对路径会在升级后让图片「凭空消失」）。写文件一律「先写 `.tmp` 再 rename」。

---

## 实测记录（2026-11-21）

写代码时顺手用 curl 打了几个真实请求，结论如下——这些比任何文档都可信：

### 小红书

- **域名已变更**：请求 `xiaohongshu.com` 会 302 到 **`rednote.com`**（国际域名）。链接识别必须两个域名都认。
- **UA 带 `xiaohongshu` 有效**：能拿到完整笔记页。
- **缺 `xsec_token` 必定 404**：不带 token 访问 `/explore/{id}` 会被导到 `/404/sec_xxx` 页面，且 `xsec_token` 无法事后补——只能从分享链接里带过来。这也验证了「解析前不要清洗 query」这条设计。

#### 页面上有两套结构（2026-11-21 用真实分享链接验证）

| | 旧版 | 新版（当前 302 落点） |
|---|---|---|
| 域名 | `xiaohongshu.com` | **`rednote.com`** |
| 渲染 | React SSR | **Vue SSR**（`window.__SSR__=true`） |
| 笔记路径 | `noteDetailMap[noteId].note` | **`noteData.data.noteData`** |
| 图片字段 | `urlDefault` / `urlPre` | **`infoList[]` / `url` / `fileId`** |
| 作者字段 | `user.nickname` | **`user.nickName`** |

其他实测要点：

- 新结构的 `imageList[].fileId` **直接就是原图文件名**，不用再从 URL 里抠。
- 现有三个原图域名（`sns-img-bd.xhscdn.com` / `ci.xiaohongshu.com` / `sns-img-hw.xhscdn.com`）**全部仍然可用**，实测各返回 2,011,161 字节。
- 新结构的展示地址是 **明文 `http://`**，OkHttp 在 Android 上会拒绝 → 统一升级为 `https://`（同路径同后缀仍 200）。
- 展示地址尾巴上的 `!rnh5jpg` **不能删**，删了直接 403；`?` 后的 `imageView2` 参数也不属于文件名。
- `infoList` 里 `H5_DTL` 是详情大图（约 242KB），`H5_PRV` 是 240px 缩略图；**PRV 的 https 版本实测 403**，所以优先用 DTL。
- `__INITIAL_STATE__` 里会混入 JS 的 `undefined` 字面量（不是合法 JSON），解析前必须消毒。

### Instagram

- 网络本身通（`instagram.com` HTTP 200）。
- 但无论用 **Googlebot UA**、**facebookexternalhit UA** 还是 **embed/captioned 页**，
  返回的都是同一个 541KB 的通用壳页面，里面 `checkpoint` 出现 4 次、`login` 19 次，
  **没有任何 `image_versions2` / `display_url` / `og:image`**。
- 结论：当前网络环境下，Instagram 的匿名抓取被风控全面拦截，与短码是否存在无关。
- 待验证：真机 + 可用线路下是否放行。若仍被拦，后备方案有两个——
  ① 先访问首页建立匿名 session（拿 `csrftoken` / `mid`）再带 cookie 请求（参考 `Orang-Studio/InstaDownload`）；
  ② 降级到内置 WebView 抓取。

---

## 依赖

| 用途 | 库 |
|---|---|
| UI | Compose BOM 2026.11.01 + Material 3 |
| 图片 | Coil 3.6.3（网络走自家 OkHttp） |
| 网络 | OkHttp 5.5.1 |
| JSON | kotlinx-serialization-json 1.13.0（仅用 JsonElement，无需插件） |
| 设置 | DataStore Preferences 1.3.0 |
