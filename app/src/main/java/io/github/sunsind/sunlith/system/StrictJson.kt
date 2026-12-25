package io.github.sunsind.sunlith.system

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

internal fun strictText(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) { null }

/** Reads one strict UTF-8 JSON value or throws [IOException]. The factory must limit nesting and reject duplicate names. */
internal fun JsonFactory.parseStrict(bytes: ByteArray, maxItems: Int): Any? =
    createParser(strictText(bytes) ?: throw invalid()).use { parser ->
        val value = read(parser, parser.nextToken() ?: throw invalid(), maxItems)
        if (parser.nextToken() != null) throw invalid()
        value
    }

private fun read(parser: JsonParser, token: JsonToken, maxItems: Int): Any? = when (token) {
    JsonToken.START_OBJECT -> {
        val map = LinkedHashMap<String, Any?>()
        while (true) {
            val next = parser.nextToken() ?: throw invalid()
            if (next == JsonToken.END_OBJECT) break
            if (next != JsonToken.FIELD_NAME) throw invalid()
            val name = parser.currentName() ?: throw invalid()
            map[name] = read(parser, parser.nextToken() ?: throw invalid(), maxItems)
        }
        map
    }
    JsonToken.START_ARRAY -> {
        val list = ArrayList<Any?>()
        while (true) {
            val next = parser.nextToken() ?: throw invalid()
            if (next == JsonToken.END_ARRAY) break
            if (list.size >= maxItems) throw invalid()
            list += read(parser, next, maxItems)
        }
        list
    }
    JsonToken.VALUE_STRING -> parser.text
    JsonToken.VALUE_NUMBER_INT -> when (parser.numberType) {
        JsonParser.NumberType.INT, JsonParser.NumberType.LONG -> parser.longValue
        else -> throw invalid()
    }
    JsonToken.VALUE_NUMBER_FLOAT -> parser.doubleValue
    JsonToken.VALUE_TRUE -> true
    JsonToken.VALUE_FALSE -> false
    JsonToken.VALUE_NULL -> null
    else -> throw invalid()
}

private fun invalid() = IOException("Invalid JSON")
