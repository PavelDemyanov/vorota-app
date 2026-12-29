package app.vorota.pal

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Одноразовый токен для заголовка `x-bt-token` PalGate.
 *
 * Так его считает `FaceDetectNative.getFacialLandmarks` в libnative-lib.so приложения PalGate
 * (проверено на 1.6.0079: константа ключа лежит в либе по смещению 0xEA570):
 *  1. key1 = FA D3 25 72 81 29 | телефон (6 байт, big-endian) | 3A B4 5A 65
 *  2. k    = AES-128-ECB-decrypt(key1, сессионный ключ 16 байт)
 *  3. blk  = 16 нулей, blk[1] = blk[2] = 0x0A, blk[10..13] = uint32 BE (время + 2)
 *  4. out  = AES-128-ECB-encrypt(k, blk)
 *  5. токен = HEX( тип | телефон 6 байт | out ), тип 0x01 / 0x11 / 0x21 для tokenType 0 / 1 / 2.
 * Время — секунды эпохи по часам сервера (свои часы + дельта из `un/ts`).
 */
object PalToken {
    private val KEY_HEAD = bytes(0xFA, 0xD3, 0x25, 0x72, 0x81, 0x29)
    private val KEY_TAIL = bytes(0x3A, 0xB4, 0x5A, 0x65)
    private const val TIME_SKEW = 2L

    /** tokenType: 0 — основное устройство (SMS), 1 и 2 — первый и второй «связанные» слоты. */
    fun generate(sessionToken: ByteArray, phone: Long, tokenType: Int, serverEpochSeconds: Long): String {
        require(sessionToken.size == 16) { "сессионный ключ должен быть 16 байт" }
        val typeByte = when (tokenType) {
            0 -> 0x01
            1 -> 0x11
            2 -> 0x21
            else -> throw IllegalArgumentException("неизвестный тип токена $tokenType")
        }
        val phone6 = phone48(phone)

        val key1 = ByteArray(16)
        KEY_HEAD.copyInto(key1, 0)
        phone6.copyInto(key1, 6)
        KEY_TAIL.copyInto(key1, 12)
        val k = aes(Cipher.DECRYPT_MODE, key1, sessionToken)

        val t = serverEpochSeconds + TIME_SKEW
        val blk = ByteArray(16)
        blk[1] = 0x0A
        blk[2] = 0x0A
        blk[10] = (t ushr 24).toByte()
        blk[11] = (t ushr 16).toByte()
        blk[12] = (t ushr 8).toByte()
        blk[13] = t.toByte()
        val out = aes(Cipher.ENCRYPT_MODE, k, blk)

        val token = ByteArray(23)
        token[0] = typeByte.toByte()
        phone6.copyInto(token, 1)
        out.copyInto(token, 7)
        return toHex(token)
    }

    private fun phone48(phone: Long) = ByteArray(6) { i -> (phone ushr (8 * (5 - i))).toByte() }

    private fun aes(mode: Int, key: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/ECB/NoPadding").run {
            init(mode, SecretKeySpec(key, "AES"))
            doFinal(data)
        }

    fun toHex(b: ByteArray): String {
        val hex = "0123456789ABCDEF"
        val sb = StringBuilder(b.size * 2)
        for (x in b) {
            val v = x.toInt() and 0xFF
            sb.append(hex[v ushr 4]).append(hex[v and 0x0F])
        }
        return sb.toString()
    }

    fun fromHex(s: String): ByteArray {
        val clean = s.trim()
        require(clean.length % 2 == 0) { "нечётная длина hex" }
        return ByteArray(clean.length / 2) { i -> clean.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
    }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
}
