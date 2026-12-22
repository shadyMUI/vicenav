package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.search.MvtPoiDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MvtReaderTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    /** Field 3 with length -6 used to move the reader back to the start, forever. */
    @Test(timeout = 5_000)
    fun `negative length is rejected instead of looping`() {
        val corrupt = bytes(0x1A, 0xFA, 0xFF, 0xFF, 0xFF, 0x0F)
        assertThrows(IllegalArgumentException::class.java) { MvtReader.read(corrupt, setOf("poi")) }
        assertThrows(IllegalArgumentException::class.java) { MvtPoiDecoder.decode(corrupt, 14, 0, 0) }
    }

    @Test
    fun `truncated layer is rejected`() {
        val truncated = bytes(0x1A, 0x10, 0x0A, 0x03, 'p'.code, 'o'.code, 'i'.code)
        assertThrows(IllegalArgumentException::class.java) { MvtReader.read(truncated, setOf("poi")) }
    }

    @Test
    fun `unknown length delimited fields are skipped exactly`() {
        // Field 5 (3 bytes, unknown) followed by an empty layer named "poi".
        val tile = bytes(0x2A, 0x03, 0x1A, 0x01, 0x02, 0x1A, 0x05, 0x0A, 0x03, 'p'.code, 'o'.code, 'i'.code)
        assertEquals(setOf("poi"), MvtReader.read(tile, setOf("poi")).keys)
    }
}
