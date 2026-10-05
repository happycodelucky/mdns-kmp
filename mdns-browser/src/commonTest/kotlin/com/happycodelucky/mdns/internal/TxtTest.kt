package com.happycodelucky.mdns.internal

import kotlin.test.Test
import kotlin.test.assertEquals

class TxtTest {
    private fun strings(vararg s: String) = s.map { it.encodeToByteArray() }

    @Test
    fun decodesKeyValuesBooleansAndEmptyValues() {
        assertEquals(
            mapOf("model" to "AppleTV14,1", "flag" to "", "empty" to "", "eq" to "a=b"),
            decodeTxtStrings(strings("model=AppleTV14,1", "flag", "empty=", "eq=a=b")),
        )
    }

    @Test
    fun skipsEmptyAndKeylessStringsAndKeepsFirstDuplicate() {
        assertEquals(
            mapOf("pk" to "first"),
            decodeTxtStrings(strings("", "=nokey", "pk=first", "PK=second")),
        )
    }

    @Test
    fun decodesAndroidAttributes() {
        assertEquals(
            mapOf("rpMd" to "AppleTV14,1", "flag" to ""),
            decodeTxtAttributes(mapOf("rpMd" to "AppleTV14,1".encodeToByteArray(), "flag" to null, "" to ByteArray(0))),
        )
    }
}
