// One small reader for each kind of field.
@file:Suppress("TooManyFunctions")

package com.novage.p2pml.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

// Reads the bridge's JSON (native/src/polyfills/player.js). A field that JS left undefined is
// absent; the readers here give null for it, as for a JSON null and for a value of another type.

/** The object that [json] is. Throws [IllegalArgumentException] when it is not one. */
internal fun jsonObjectOf(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

/** The array that [json] is. Throws [IllegalArgumentException] when it is not one. */
internal fun jsonArrayOf(json: String): JsonArray = Json.parseToJsonElement(json).jsonArray

internal fun JsonObject.value(name: String): JsonElement? = get(name)?.takeIf { it != JsonNull }

internal fun JsonObject.objectOrNull(name: String): JsonObject? = get(name) as? JsonObject

/** Throws [IllegalArgumentException] when there is no object [name]. */
internal fun JsonObject.objectOf(name: String): JsonObject =
    requireNotNull(objectOrNull(name)) { "No object $name" }

internal fun JsonObject.arrayOrNull(name: String): JsonArray? = get(name) as? JsonArray

/** A value that is not text, such as a number, gives its JSON. */
internal fun JsonObject.textOrNull(name: String): String? =
    value(name)?.let { (it as? JsonPrimitive)?.content ?: it.toString() }

/** The text, or the empty one where the core always gives one. */
internal fun JsonObject.text(name: String): String = textOrNull(name).orEmpty()

/** A string only: null for a value of another type. */
internal fun JsonObject.stringOrNull(name: String): String? =
    (value(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

/** A JS number, which is a double also where the field is a whole number. */
internal fun JsonObject.numberOrNull(name: String): Double? =
    (value(name) as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

/** NaN where JS had NaN, which JSON gives as null, and where there is no number. */
internal fun JsonObject.number(name: String): Double = numberOrNull(name) ?: Double.NaN

/** Throws [IllegalArgumentException] when there is no number [name]. */
internal fun JsonObject.requiredNumber(name: String): Double =
    requireNotNull(numberOrNull(name)) { "No number $name" }

/** 0 where there is no number. */
internal fun JsonObject.long(name: String): Long = numberOrNull(name)?.toLong() ?: 0

internal fun JsonObject.booleanOrNull(name: String): Boolean? =
    (value(name) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
