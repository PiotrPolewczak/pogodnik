package pl.pogodnik.data.net

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Pomocnicze odczyty tolerujące brak pól, `null` oraz liczby zapisane jako tekst
 * (IMGW i GIOŚ zwracają np. "93.0" w cudzysłowie).
 */

fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

fun JsonElement?.primitiveOrNull(): JsonPrimitive? =
    (this as? JsonPrimitive)?.takeUnless { it is JsonNull }

fun JsonElement?.doubleOrNull(): Double? =
    primitiveOrNull()?.content?.trim()?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it.isFinite() }

fun JsonElement?.longOrNull(): Long? {
    val content = primitiveOrNull()?.content?.trim() ?: return null
    return content.toLongOrNull() ?: content.toDoubleOrNull()?.toLong()
}

fun JsonElement?.intOrNull(): Int? = longOrNull()?.toInt()

fun JsonElement?.stringOrNull(): String? =
    primitiveOrNull()?.content?.trim()?.takeIf { it.isNotEmpty() }

fun JsonObject.double(key: String): Double? = this[key].doubleOrNull()

fun JsonObject.long(key: String): Long? = this[key].longOrNull()

fun JsonObject.int(key: String): Int? = this[key].intOrNull()

fun JsonObject.string(key: String): String? = this[key].stringOrNull()

/** Pierwsza tablica obiektów pod jednym z podanych kluczy (GIOŚ używa długich polskich nazw kluczy). */
fun JsonObject.objects(key: String): List<JsonObject> =
    arr(key)?.mapNotNull { it as? JsonObject }.orEmpty()
