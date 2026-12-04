package com.sambasync.tool.core.storage

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser

/** Durable SAF journal shared between app versions. Its on-disk keys must not depend on R8 or reflection. */
internal data class SafOperationReceipt(val root: String, val path: String, val id: String, val token: String,
    val hash: String, val size: Long, val operation: String, val stage: Boolean) {
    fun encode(): String = JsonObject().apply {
        addProperty("root", root)
        addProperty("path", path)
        addProperty("id", id)
        addProperty("token", token)
        addProperty("hash", hash)
        addProperty("size", size)
        addProperty("operation", operation)
        addProperty("stage", stage)
    }.toString()

    companion object {
        private val published = listOf("root", "path", "id", "token", "hash", "size", "operation", "stage")
        private val legacy = listOf("a", "b", "c", "d", "e", "f", "g", "h")

        fun decode(json: String): SafOperationReceipt? {
            val obj = try { JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject }
                catch (_: JsonParseException) { null } ?: return null
            val fields = when {
                published.all(obj::has) && legacy.none(obj::has) -> published
                legacy.all(obj::has) && published.none(obj::has) -> legacy
                else -> return null
            }
            fun primitive(index: Int) = obj[fields[index]].takeIf { it.isJsonPrimitive }?.asJsonPrimitive
            fun string(index: Int) = primitive(index)?.takeIf { it.isString }?.asString?.takeIf { it.isNotEmpty() }
            val size = primitive(5)?.takeIf { it.isNumber }?.asString?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val stage = primitive(7)?.takeIf { it.isBoolean }?.asBoolean ?: return null
            return SafOperationReceipt(string(0) ?: return null, string(1) ?: return null, string(2) ?: return null,
                string(3) ?: return null, string(4) ?: return null, size, string(6) ?: return null, stage)
        }
    }
}
