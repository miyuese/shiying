package com.shiying.app.data.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File

/**
 * 元数据持久化的公共部分。
 *
 * 为什么不用 Room：这几个表加起来最多几十条记录，全量读写 JSON 文件只要几毫秒，
 * 却省掉了 schema、迁移和 DAO 三层样板。图片本体走文件系统，数据库在这里本来就没优势。
 *
 * 写文件一律「先写 .tmp 再 rename」——中途断电/被杀进程时，宁可丢最后一次改动，
 * 也不能留下半截 JSON 让下次启动直接崩。
 */
internal object JsonFile {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = false
    }

    fun readElements(file: File): List<JsonElement> {
        if (!file.exists()) return emptyList()
        return runCatching {
            (json.parseToJsonElement(file.readText()) as? JsonArray)?.toList() ?: emptyList()
        }.getOrElse { emptyList() }
    }

    fun writeElements(file: File, elements: List<JsonElement>) {
        val text = buildJsonArray { elements.forEach { add(it) } }.toString()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }
}

// ---------------------------------------------------------------- JsonObject 取值

internal fun JsonObject.strOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

internal fun JsonObject.str(key: String, default: String = ""): String = strOrNull(key) ?: default

internal fun JsonObject.intOr(key: String, default: Int = 0): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: default

internal fun JsonObject.longOr(key: String, default: Long = 0L): Long =
    (this[key] as? JsonPrimitive)?.longOrNull ?: default

internal fun JsonObject.boolOr(key: String, default: Boolean = false): Boolean =
    (this[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: default

internal fun JsonObject.strList(key: String): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        ?: emptyList()

internal fun jsonStringArray(values: Collection<String>): JsonArray =
    buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }
