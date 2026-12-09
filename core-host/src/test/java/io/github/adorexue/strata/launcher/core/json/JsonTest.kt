package io.github.adorexue.strata.launcher.core.json

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonTest {

    @Test
    fun `parses nested objects and arrays`() {
        val value = Json.parse("""{"a":{"b":[1,2,3]},"c":true,"d":null}""")
        assertEquals(3, value["a"]?.get("b").asArray()?.size)
        assertEquals(2, value["a"]?.get("b").asArray()?.get(1).asInt())
        assertTrue(value["c"] is JsonValue.Bool)
        assertTrue(value["d"] is JsonValue.Null)
    }

    @Test
    fun `decodes string escapes`() {
        val value = Json.parse("""{"s":"a\nb\u00e9\\c\"d"}""")
        assertEquals("a\nb\u00e9\\c\"d", value["s"].asString())
    }

    @Test
    fun `parses negative and exponent numbers`() {
        val value = Json.parse("""{"n":-12,"e":1.5e3}""")
        assertEquals(-12, value["n"].asInt())
        assertEquals(1500, value["e"].asInt())
    }

    @Test
    fun `rejects trailing content`() {
        assertThrows(JsonException::class.java) { Json.parse("""{"a":1} trailing""") }
    }

    @Test
    fun `parseOrNull swallows malformed input`() {
        assertNull(Json.parseOrNull("{"))
        assertNull(Json.parseOrNull(""))
    }

    @Test
    fun `missing keys read as null`() {
        val value = Json.parse("""{"a":1}""")
        assertNull(value["missing"].asString())
        assertNull(value?.get("a")?.get("deeper").asString())
    }
}
