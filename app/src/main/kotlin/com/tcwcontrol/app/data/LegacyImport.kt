package com.tcwcontrol.app.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import cc.teracom.app.android.model.TController
import cc.teracom.app.android.model.TSensor
import com.tcwcontrol.core.legacy.LegacyDevice
import com.tcwcontrol.core.legacy.LegacyDevices
import com.google.crypto.tink.Aead
import com.google.crypto.tink.DeterministicAead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.daead.DeterministicAeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import java.io.File
import java.io.InputStream
import java.io.InvalidClassException
import java.io.ObjectInputStream
import java.io.ObjectStreamClass
import java.nio.ByteBuffer
import java.security.KeyStore

/**
 * What the previous TCW Control app had saved on this phone. [passwordsComplete] is false when an
 * encrypted password store was there but could not be opened, so some passwords may be missing.
 */
data class LegacyState(
    val devices: List<LegacyDevice>,
    val refreshIndex: Int?,
    val passwordsComplete: Boolean = true,
)

/**
 * Reads the device list of the TCW Control app this one replaces (same package, so its files are
 * still in our data folder after the update). Two generations are supported:
 *
 * - the .NET MAUI app (3.x): MAUI Preferences key "devices" holds an XmlSerializer list, the
 *   passwords are in MAUI SecureStorage (EncryptedSharedPreferences) as "device_password_<Id>";
 * - the original Java app: a serialized TController[] in files/teracom.state.
 *
 * After everything has been taken over, [deleteAll] removes these files (and the old app's
 * keystore key), so no old copy of the passwords stays on the phone.
 */
class LegacyImport(private val context: Context) {
    private val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")

    fun read(): LegacyState? = runCatching { readMaui() }.getOrNull() ?: runCatching { readJava() }.getOrNull()

    private fun readMaui(): LegacyState? {
        val names = prefsDir.listFiles { f: File -> f.name.endsWith(".xml") }.orEmpty().map { it.name.removeSuffix(".xml") }
        // Look in every preferences file: MAUI's default file name depends on its version.
        for (name in names) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            if (prefs.contains(KEYSET_KEY)) continue // the encrypted SecureStorage file
            val xml = prefs.all[LegacyDevices.DEVICES_KEY] as? String ?: continue
            val devices = LegacyDevices.parseMauiXml(xml)
            if (devices.isEmpty()) continue
            val encrypted = encryptedFiles(names)
            val secure = encrypted.mapNotNull { openSecureStore(it) }
            val withPasswords = devices.map { d ->
                val stored = if (d.id.isEmpty()) null else secure.firstNotNullOfOrNull { store ->
                    runCatching { store.getString(LegacyDevices.PASSWORD_KEY_PREFIX + d.id) }.getOrNull()
                }
                d.copy(password = stored ?: d.password)
            }
            return LegacyState(
                devices = withPasswords,
                refreshIndex = prefs.all[LegacyDevices.REFRESH_KEY] as? Int,
                passwordsComplete = secure.size == encrypted.size,
            )
        }
        return null
    }

    /** MAUI SecureStorage files; the expected name first, then any other encrypted preferences file. */
    private fun encryptedFiles(names: List<String>): List<String> {
        val expected = "${context.packageName}.microsoft.maui.essentials.preferences"
        return names.filter {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).contains(KEYSET_KEY)
        }.sortedByDescending { it == expected }
    }

    /**
     * Opens one androidx EncryptedSharedPreferences file read-only with Tink (the library it is
     * built on), so the deprecated androidx.security:security-crypto is not needed. MAUI creates
     * its master key with the file name as the Android Keystore alias; plain androidx uses a
     * default alias, tried second. Returns null when no key opens the file's keysets.
     */
    private fun openSecureStore(name: String): SecureStore? {
        DeterministicAeadConfig.register()
        AeadConfig.register()
        return sequenceOf(name, DEFAULT_MASTER_KEY_ALIAS).firstNotNullOfOrNull { alias ->
            runCatching {
                val keyAead = keyset(name, KEYSET_KEY, "AES256_SIV", alias)
                    .getPrimitive(RegistryConfiguration.get(), DeterministicAead::class.java)
                val valueAead = keyset(name, VALUE_KEYSET_KEY, "AES256_GCM", alias)
                    .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
                SecureStore(name, context.getSharedPreferences(name, Context.MODE_PRIVATE), keyAead, valueAead)
            }.getOrNull()
        }
    }

    private fun keyset(file: String, prefKey: String, template: String, alias: String) =
        AndroidKeysetManager.Builder()
            .withSharedPref(context, prefKey, file)
            .withKeyTemplate(KeyTemplates.get(template)) // only used to create a keyset; ours already exist
            .withMasterKeyUri(KEYSTORE_URI_PREFIX + alias)
            .build()
            .keysetHandle

    /** Reads strings the way androidx EncryptedSharedPreferences wrote them. */
    private class SecureStore(
        private val fileName: String,
        private val prefs: SharedPreferences,
        private val keyAead: DeterministicAead,
        private val valueAead: Aead,
    ) {
        fun getString(key: String): String? {
            // Key: deterministic AES-SIV of the name, with the file name as associated data, in Base64.
            val encryptedKey = Base64.encodeToString(
                keyAead.encryptDeterministically(key.toByteArray(Charsets.UTF_8), fileName.toByteArray(Charsets.UTF_8)),
                Base64.NO_WRAP,
            )
            val stored = prefs.getString(encryptedKey, null) ?: return null
            // Value: AES-GCM with the encrypted key as associated data; plain text = type id, length, UTF-8 bytes.
            val plain = ByteBuffer.wrap(valueAead.decrypt(Base64.decode(stored, Base64.DEFAULT), encryptedKey.toByteArray(Charsets.UTF_8)))
            if (plain.int != TYPE_STRING) return null
            val length = plain.int
            if (length < 0 || length > plain.remaining()) return null
            val bytes = ByteArray(length).also { plain.get(it) }
            return String(bytes, Charsets.UTF_8)
        }
    }

    /** Whether any of the old app's files are still on the phone. */
    fun hasData(): Boolean = File(context.filesDir, JAVA_STATE_FILE).exists() || legacyPrefsFiles().isNotEmpty()

    /**
     * Deletes the old app's device list, its encrypted password store with the keystore key that
     * protects it, and the original Java app's teracom.state (which kept passwords as plain text).
     * Returns true when nothing is left.
     */
    fun deleteAll(): Boolean {
        val keyStore = runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }.getOrNull()
        legacyPrefsFiles().forEach { (name, encrypted) ->
            context.deleteSharedPreferences(name)
            if (encrypted) runCatching { if (keyStore?.containsAlias(name) == true) keyStore.deleteEntry(name) }
        }
        File(context.filesDir, JAVA_STATE_FILE).delete()
        return !hasData()
    }

    /** Preferences files written by the MAUI app: its device list, and encrypted (SecureStorage) files. */
    private fun legacyPrefsFiles(): List<Pair<String, Boolean>> =
        prefsDir.listFiles { f: File -> f.name.endsWith(".xml") }.orEmpty().mapNotNull { file ->
            val name = file.name.removeSuffix(".xml")
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            when {
                prefs.contains(KEYSET_KEY) -> name to true
                prefs.contains(LegacyDevices.DEVICES_KEY) -> name to false
                else -> null
            }
        }

    private fun readJava(): LegacyState? {
        val file = File(context.filesDir, JAVA_STATE_FILE)
        if (!file.isFile) return null
        val controllers = file.inputStream().use { input ->
            JavaStateInput(input).readObject() as? Array<*>
        } ?: return null
        val devices = controllers.filterIsInstance<TController>().mapNotNull { c ->
            val address = c.deviceIp?.trim().orEmpty()
            if (address.isEmpty()) return@mapNotNull null
            LegacyDevice(
                id = "",
                address = address,
                port = c.devicePort?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 80,
                description = c.location.orEmpty(),
                username = c.username.orEmpty(),
                password = c.password.orEmpty(),
                isDemo = false,
            )
        }
        return if (devices.isEmpty()) null else LegacyState(devices, refreshIndex = null)
    }

    /** Reads only the classes the old app wrote, nothing else. */
    private class JavaStateInput(input: InputStream) : ObjectInputStream(input) {
        override fun resolveClass(desc: ObjectStreamClass): Class<*> {
            if (desc.name !in ALLOWED) throw InvalidClassException(desc.name, "not part of the old app's state")
            return super.resolveClass(desc)
        }
    }

    companion object {
        private const val JAVA_STATE_FILE = "teracom.state"
        private const val KEYSET_KEY = "__androidx_security_crypto_encrypted_prefs_key_keyset__"
        private const val VALUE_KEYSET_KEY = "__androidx_security_crypto_encrypted_prefs_value_keyset__"
        private const val DEFAULT_MASTER_KEY_ALIAS = "_androidx_security_master_key_"
        private const val KEYSTORE_URI_PREFIX = "android-keystore://"
        private const val TYPE_STRING = 0
        private val ALLOWED = setOf(
            "[L${TController::class.java.name};",
            TController::class.java.name,
            TSensor::class.java.name,
            "java.util.Vector",
            "[Ljava.lang.Object;",
            "java.lang.String",
        )
    }
}
