package app.vorota.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.vorota.pal.LinkedAccount
import app.vorota.pal.PalGate
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Всё, что приложение помнит. Учётка PalGate (телефон + сессионный ключ) хранится зашифрованной
 * ключом из Android Keystore — как у самого PalGate; остальное (список ворот, кнопки виджета) — открыто.
 */
class Store(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("vorota", Context.MODE_PRIVATE)

    // ---- учётка ----------------------------------------------------------------------------------

    var account: LinkedAccount?
        get() {
            val blob = prefs.getString(KEY_ACCOUNT, null) ?: return null
            return try {
                val j = JSONObject(decrypt(blob))
                LinkedAccount(
                    phone = j.getLong("phone"),
                    sessionToken = j.getString("token"),
                    tokenType = j.getInt("type"),
                    firstName = j.optString("first"),
                    lastName = j.optString("last"),
                )
            } catch (_: Exception) {
                null // ключ Keystore потерян (сброс) — нужна новая привязка
            }
        }
        set(value) {
            if (value == null) {
                prefs.edit().remove(KEY_ACCOUNT).remove(KEY_DELTA).remove(KEY_DELTA_AT).apply()
                return
            }
            val j = JSONObject()
                .put("phone", value.phone)
                .put("token", value.sessionToken)
                .put("type", value.tokenType)
                .put("first", value.firstName)
                .put("last", value.lastName)
            prefs.edit().putString(KEY_ACCOUNT, encrypt(j.toString())).apply()
        }

    /** Разница «часы сервера − наши часы», секунды. */
    var timeDelta: Long
        get() = prefs.getLong(KEY_DELTA, 0L)
        set(v) {
            prefs.edit().putLong(KEY_DELTA, v).putLong(KEY_DELTA_AT, System.currentTimeMillis()).apply()
        }
    val timeDeltaAgeMs: Long get() = System.currentTimeMillis() - prefs.getLong(KEY_DELTA_AT, 0L)

    // ---- ворота ----------------------------------------------------------------------------------

    var gates: List<PalGate>
        get() {
            val raw = prefs.getString(KEY_GATES, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    val raw = PalGate(
                        deviceId = o.getString("id"),
                        output = o.getInt("out"),
                        name = o.getString("name"),
                        address = o.optString("addr"),
                        icon = o.optString("icon", "barrier"),
                        color = o.optString("color"),
                    )
                    raw.copy(
                        name = prefs.getString("name_${raw.key}", null) ?: raw.palName,
                        kind = prefs.getString("kind_${raw.key}", null),
                    )
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(list) {
            val arr = JSONArray()
            list.forEach {
                arr.put(
                    JSONObject().put("id", it.deviceId).put("out", it.output).put("name", it.palName)
                        .put("addr", it.address).put("icon", it.icon).put("color", it.color)
                )
            }
            prefs.edit().putString(KEY_GATES, arr.toString()).apply()
        }

    /** Своё название ворот; пустое или совпадающее с PalGate — сброс к имени из PalGate. */
    fun setGateName(gate: PalGate, name: String?) {
        val v = name?.trim().orEmpty()
        prefs.edit().apply {
            if (v.isEmpty() || v == gate.palName) remove("name_${gate.key}") else putString("name_${gate.key}", v)
        }.apply()
    }

    /** Свой тип ворот ([app.vorota.data.GateKind.key]); null — определять автоматически. */
    fun setGateKind(gate: PalGate, kind: String?) {
        prefs.edit().apply {
            if (kind == null) remove("kind_${gate.key}") else putString("kind_${gate.key}", kind)
        }.apply()
    }

    /** Какие ворота стоят на кнопке виджета (0 — левая, 1 — правая). По умолчанию — первые двое. */
    fun widgetGate(slot: Int): PalGate? {
        val all = gates
        val key = prefs.getString("widget_slot_$slot", null)
        return all.firstOrNull { it.key == key } ?: all.getOrNull(slot)
    }

    fun setWidgetGate(slot: Int, gate: PalGate) {
        prefs.edit().putString("widget_slot_$slot", gate.key).apply()
    }

    /** Какой вариант виджета ставить с кнопки в настройках: компактный 2×1 или обычный 4×1. */
    var widgetCompact: Boolean
        get() = prefs.getBoolean("widget_compact", false)
        set(v) {
            prefs.edit().putBoolean("widget_compact", v).apply()
        }

    /** Показывать кнопки поверх всех окон ([app.vorota.floating.Floating]). */
    var floatOn: Boolean
        get() = prefs.getBoolean("float_on", false)
        set(v) {
            prefs.edit().putBoolean("float_on", v).apply()
        }

    /** Куда пользователь поставил блок кнопок: левый верхний угол его окна, px экрана. null — ещё не двигал. */
    var floatPosition: Pair<Int, Int>?
        get() = if (prefs.contains("float_x")) prefs.getInt("float_x", 0) to prefs.getInt("float_y", 0) else null
        set(v) {
            if (v == null) prefs.edit().remove("float_x").remove("float_y").apply()
            else prefs.edit().putInt("float_x", v.first).putInt("float_y", v.second).apply()
        }

    fun lastOpened(gate: PalGate): Long = prefs.getLong("opened_${gate.key}", 0L)
    fun markOpened(gate: PalGate) {
        prefs.edit().putLong("opened_${gate.key}", System.currentTimeMillis()).apply()
    }

    /** Проверка Keystore до привязки: сохранить учётку будет нечем — лучше узнать заранее, а не потерять привязку. */
    fun keystoreWorks(): Boolean = runCatching { decrypt(encrypt("probe")) == "probe" }.getOrDefault(false)

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    /**
     * Идентификаторы QR-кодов привязки (uuid → когда создан), свежие первыми не обязательно. Храним их, чтобы
     * ждать ответа и после перезапуска процесса: телефон может закончить привязку через минуты после сканирования.
     */
    fun linkIds(maxAgeMs: Long): List<Pair<String, Long>> {
        val now = System.currentTimeMillis()
        return (prefs.getString(KEY_LINK_IDS, null) ?: return emptyList())
            .split(',')
            .mapNotNull { part ->
                val id = part.substringBefore('@')
                val at = part.substringAfter('@', "").toLongOrNull() ?: return@mapNotNull null
                if (id.isBlank() || now - at > maxAgeMs || at > now) null else id to at
            }
            .sortedBy { it.second }
    }

    fun addLinkId(id: String, maxAgeMs: Long) {
        val kept = linkIds(maxAgeMs).takeLast(4) + (id to System.currentTimeMillis())
        prefs.edit().putString(KEY_LINK_IDS, kept.joinToString(",") { "${it.first}@${it.second}" }).apply()
    }

    fun clearLinkIds() {
        prefs.edit().remove(KEY_LINK_IDS).apply()
    }

    // ---- шифрование ------------------------------------------------------------------------------

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        val out = ByteArray(1 + c.iv.size + ct.size)
        out[0] = c.iv.size.toByte()
        c.iv.copyInto(out, 1)
        ct.copyInto(out, 1 + c.iv.size)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): String {
        val raw = Base64.decode(blob, Base64.NO_WRAP)
        val ivLen = raw[0].toInt()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 1, ivLen))
        return String(c.doFinal(raw, 1 + ivLen, raw.size - 1 - ivLen), Charsets.UTF_8)
    }

    private companion object {
        const val KEY_ACCOUNT = "account"
        const val KEY_DELTA = "time_delta"
        const val KEY_DELTA_AT = "time_delta_at"
        const val KEY_GATES = "gates"
        const val KEY_LINK_IDS = "link_ids"
        const val KEYSTORE_ALIAS = "vorota_account"
    }
}
