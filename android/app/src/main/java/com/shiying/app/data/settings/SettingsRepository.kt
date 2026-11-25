package com.shiying.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.shiying.app.BuildConfig
import com.shiying.app.core.Prompts
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "shiying-settings")

/** 一套 OpenAI 兼容接口的凭据。反推和生图各有一套，互不干扰。 */
data class ApiConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
) {
    val isConfigured: Boolean get() = apiKey.isNotBlank()
}

data class AppSettings(
    val analyze: ApiConfig,
    val image: ApiConfig,
    /** 反推方案 id，见 [Prompts.Profile]。 */
    val analyzeProfileId: String,
    /** 生图画质档位 1K / 2K / 4K。 */
    val quality: String,
    val debugLog: Boolean,
) {
    val analyzeProfile: Prompts.Profile get() = Prompts.Profile.fromId(analyzeProfileId)
}

/**
 * 应用设置。
 *
 * 为什么把反推和生图拆成两套配置：
 * 这两件事的最佳模型根本不是同一类——反推要的是「看得准」，生图要的是「画得好」，
 * 而且现实里常常是不同服务商（一个便宜文本站 + 一个生图站）。
 * PC 端把它们混在一套，排查「是排队慢还是生成慢」时要靠猜；分开之后日志里
 * `model=` 一眼就能分清是哪一侧的账。
 *
 * API Key 用 DataStore 落盘在应用私有区，其他 App 读不到，
 * 但严格说系统内仍可被 root 读取——够用即可，暂不引 Keystore。
 */
class SettingsRepository(private val context: Context) {

    val settings: Flow<AppSettings> = context.settingsStore.data.map { prefs ->
        AppSettings(
            analyze = ApiConfig(
                baseUrl = prefs[KEY_ANALYZE_BASE] ?: DEFAULT_ANALYZE_BASE,
                apiKey = prefs[KEY_ANALYZE_KEY] ?: DEFAULT_API_KEY,
                model = prefs[KEY_ANALYZE_MODEL] ?: DEFAULT_ANALYZE_MODEL,
            ),
            image = ApiConfig(
                baseUrl = prefs[KEY_IMAGE_BASE] ?: DEFAULT_IMAGE_BASE,
                apiKey = prefs[KEY_IMAGE_KEY] ?: DEFAULT_API_KEY,
                model = prefs[KEY_IMAGE_MODEL] ?: DEFAULT_IMAGE_MODEL,
            ),
            analyzeProfileId = prefs[KEY_PROFILE] ?: DEFAULT_ANALYZE_PROFILE,
            quality = prefs[KEY_QUALITY] ?: "1K",
            debugLog = prefs[KEY_DEBUG_LOG] ?: false,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setAnalyzeBaseUrl(v: String) = put(KEY_ANALYZE_BASE, v.trim())
    suspend fun setAnalyzeApiKey(v: String) = put(KEY_ANALYZE_KEY, v.trim())
    suspend fun setAnalyzeModel(v: String) = put(KEY_ANALYZE_MODEL, v.trim())

    suspend fun setImageBaseUrl(v: String) = put(KEY_IMAGE_BASE, v.trim())
    suspend fun setImageApiKey(v: String) = put(KEY_IMAGE_KEY, v.trim())
    suspend fun setImageModel(v: String) = put(KEY_IMAGE_MODEL, v.trim())

    /** 反推接口默认跟随生图接口——多数人只有一个中转站，不填也能直接用。 */
    suspend fun copyImageToAnalyze() {
        val s = current()
        context.settingsStore.edit {
            it[KEY_ANALYZE_BASE] = s.image.baseUrl
            it[KEY_ANALYZE_KEY] = s.image.apiKey
        }
    }

    suspend fun setProfile(id: String) = put(KEY_PROFILE, id)

    suspend fun setQuality(v: String) = put(KEY_QUALITY, v)

    suspend fun setDebugLog(enabled: Boolean) {
        context.settingsStore.edit { it[KEY_DEBUG_LOG] = enabled }
    }

    private suspend fun put(key: Preferences.Key<String>, value: String) {
        context.settingsStore.edit { it[key] = value }
    }

    private companion object {
        /**
         * 默认值对齐 PC 端实际在用的那一套（2026-11 从扩展存储里读出来的）。
         *
         * Key 本身不写在源码里：构建时从 local.properties 的 SHIYING_PRESET_API_KEY
         * 注入 BuildConfig，仓库是公开的，密钥不该进来。自己打包时填一次就能装完即用，
         * clone 下来的人拿到空串，到设置页填自己的即可。
         *
         * 想换站/换号时不用改代码：设置页填过之后，prefs 里的值会覆盖这里。
         */
        const val DEFAULT_BASE = "https://717333.xyz/v1"

        /** 空串表示「没有预设」，设置页必须填一次才能生成。 */
        val DEFAULT_API_KEY: String = BuildConfig.PRESET_API_KEY

        // 反推要「看得准」，生图要「画得好」，所以是同一个中转站上的两个不同模型。
        const val DEFAULT_ANALYZE_BASE = DEFAULT_BASE
        const val DEFAULT_ANALYZE_MODEL = "mimo-v2.5"
        const val DEFAULT_IMAGE_BASE = DEFAULT_BASE
        const val DEFAULT_IMAGE_MODEL = "gpt-image-2.6-sunburst"

        /** PC 端当前用的就是这套方案（人像特调），默认跟过去保持一致。 */
        const val DEFAULT_ANALYZE_PROFILE = "preset-gpt-portrait-tuned"

        val KEY_ANALYZE_BASE = stringPreferencesKey("analyze_base_url")
        val KEY_ANALYZE_KEY = stringPreferencesKey("analyze_api_key")
        val KEY_ANALYZE_MODEL = stringPreferencesKey("analyze_model")
        val KEY_IMAGE_BASE = stringPreferencesKey("image_base_url")
        val KEY_IMAGE_KEY = stringPreferencesKey("image_api_key")
        val KEY_IMAGE_MODEL = stringPreferencesKey("image_model")
        val KEY_PROFILE = stringPreferencesKey("analyze_profile")
        val KEY_QUALITY = stringPreferencesKey("generate_quality")
        val KEY_DEBUG_LOG = booleanPreferencesKey("debug_log")
    }
}
