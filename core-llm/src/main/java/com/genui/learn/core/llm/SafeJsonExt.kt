package com.genui.learn.core.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

internal fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject
internal fun JsonElement?.asArrayOrNull(): JsonArray? = this as? JsonArray
internal fun JsonElement?.asPrimitiveOrNull(): JsonPrimitive? =
    if (this == null || this is JsonNull) null else this as? JsonPrimitive

internal fun JsonElement?.strOrNull(): String? = asPrimitiveOrNull()?.contentOrNull
internal fun JsonElement?.intValOrNull(): Int? = asPrimitiveOrNull()?.intOrNull
internal fun JsonElement?.boolValOrNull(): Boolean? = asPrimitiveOrNull()?.booleanOrNull
