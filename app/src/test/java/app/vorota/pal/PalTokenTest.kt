package app.vorota.pal

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Эталоны посчитаны по схеме из открытого pylgate (рукописный AES, сверенный с OpenSSL),
 * номера и ключи — выдуманные.
 */
class PalTokenTest {
    @Test
    fun matchesReferenceForAllTokenTypes() {
        val st = PalToken.fromHex("00112233445566778899AABBCCDDEEFF")
        val tail = "00126E609487B062C594F569A3BFADD5CCD2AC054634"
        assertEquals("01$tail", PalToken.generate(st, 79161234567L, 0, 1764180000L))
        assertEquals("11$tail", PalToken.generate(st, 79161234567L, 1, 1764180000L))
        assertEquals("21$tail", PalToken.generate(st, 79161234567L, 2, 1764180000L))
    }

    @Test
    fun matchesReferenceSecondVector() {
        val st = PalToken.fromHex("0F1E2D3C4B5A69788796A5B4C3D2E1F0")
        assertEquals(
            "2100E26D973387DCC7BD1FCE8548266D1EF66931B78F8C",
            PalToken.generate(st, 972501234567L, 2, 1700000000L),
        )
    }
}
