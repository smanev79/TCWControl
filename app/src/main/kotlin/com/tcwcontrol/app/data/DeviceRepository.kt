package com.tcwcontrol.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tcwcontrol.app.monitor.AlarmNotifier
import com.tcwcontrol.core.legacy.LegacyDevices
import com.tcwcontrol.core.model.DeviceStatus
import com.tcwcontrol.core.net.Endpoint
import com.tcwcontrol.core.net.RelayAction
import com.tcwcontrol.core.net.TeracomClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

private val Context.dataStore by preferencesDataStore(name = "tcw_control")

class DeviceRepository(context: Context) {
    private val appContext = context.applicationContext
    private val store = appContext.dataStore
    val traffic = TrafficCounter(context.applicationContext)
    private val client = TeracomClient(onTraffic = traffic::record)
    val alarmLog = AlarmLog(context.applicationContext)
    private val notifier = AlarmNotifier(context.applicationContext)
    private val json = Json { ignoreUnknownKeys = true }
    private val exportJson = Json { prettyPrint = true; encodeDefaults = true }
    private val compactJson = Json { explicitNulls = false }

    val devices: Flow<List<DeviceConfig>> = store.data.map { prefs ->
        prefs[DEVICES]?.let { runCatching { json.decodeFromString<List<DeviceConfig>>(it) }.getOrNull() }
            ?: emptyList()
    }

    val refreshSeconds: Flow<Int> = store.data.map { it[REFRESH_SECONDS] ?: DEFAULT_REFRESH_SECONDS }

    val monitoringEnabled: Flow<Boolean> = store.data.map { it[MONITORING] ?: false }

    suspend fun setMonitoringEnabled(enabled: Boolean) {
        store.edit { it[MONITORING] = enabled }
    }

    val alarmCheckSeconds: Flow<Int> = store.data.map { it[ALARM_CHECK_SECONDS] ?: DEFAULT_ALARM_CHECK_SECONDS }

    suspend fun setAlarmCheckSeconds(seconds: Int) {
        store.edit { it[ALARM_CHECK_SECONDS] = seconds }
    }

    val alarmLogEnabled: Flow<Boolean> = store.data.map { it[ALARM_LOG] ?: true }

    suspend fun setAlarmLogEnabled(enabled: Boolean) {
        store.edit { it[ALARM_LOG] = enabled }
    }

    /** Ask before a relay is switched or pulsed. */
    val confirmRelays: Flow<Boolean> = store.data.map { it[CONFIRM_RELAYS] ?: false }

    suspend fun setConfirmRelays(enabled: Boolean) {
        store.edit { it[CONFIRM_RELAYS] = enabled }
    }

    /** Light, dark, or following the phone; light unless the user changed it. */
    val themeMode: Flow<ThemeMode> = store.data.map { prefs ->
        prefs[THEME]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } } ?: ThemeMode.LIGHT
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        store.edit { it[THEME] = mode.name }
    }

    /** Group names in the order the user arranged them; groups not listed come after, by name. */
    val groupOrder: Flow<List<String>> = store.data.map { prefs ->
        prefs[GROUP_ORDER]?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() } ?: emptyList()
    }

    suspend fun setGroupOrder(groups: List<String>) {
        store.edit { it[GROUP_ORDER] = json.encodeToString(groups) }
    }

    /** Moves every device of [from] to the group [to] (which may already exist) and keeps its place in the order. */
    suspend fun renameGroup(from: String, to: String) {
        val target = to.trim()
        update { list -> list.map { if (it.group.trim() == from) it.copy(group = target) else it } }
        val order = groupOrder.first()
        setGroupOrder(order.map { if (it == from) target else it }.distinct())
    }

    /** Puts the devices in the order of [ids]; devices not in [ids] keep their place after them. */
    suspend fun reorderDevices(ids: List<String>) {
        val position = ids.withIndex().associate { (i, id) -> id to i }
        update { list -> list.sortedBy { position[it.id] ?: Int.MAX_VALUE } }
    }

    fun device(id: String): Flow<DeviceConfig?> = devices.map { list -> list.firstOrNull { it.id == id } }

    suspend fun setRefreshSeconds(seconds: Int) {
        store.edit { it[REFRESH_SECONDS] = seconds }
    }

    /** Inserts a new device when [DeviceConfig.id] is empty, otherwise replaces the existing one. */
    suspend fun save(device: DeviceConfig, plainPassword: String): String {
        val id = device.id.ifEmpty { UUID.randomUUID().toString() }
        val stored = device.copy(id = id, encryptedPassword = SecretBox.encrypt(plainPassword))
        update { list ->
            if (list.any { it.id == id }) list.map { if (it.id == id) stored else it } else list + stored
        }
        return id
    }

    suspend fun delete(id: String) {
        update { list -> list.filterNot { it.id == id } }
        alarmLog.forget(id)
    }

    fun password(device: DeviceConfig): String = SecretBox.decrypt(device.encryptedPassword)

    /**
     * Reads the device's status, logs alarms that started or cleared and, when alarm notifications
     * are on, notifies about the ones that started.
     */
    suspend fun fetchStatus(device: DeviceConfig): DeviceStatus {
        val status = withContext(Dispatchers.IO) { client.fetchStatus(device.endpoint()) }
        rememberModel(device.id, status.model)
        val name = displayName(device, status.model)
        val started = alarmLog.observe(device, name, status, record = alarmLogEnabled.first())
        if (started.isNotEmpty() && monitoringEnabled.first()) notifier.showAlarms(name, device.id, started)
        return status
    }

    suspend fun controlRelay(device: DeviceConfig, status: DeviceStatus, relayIndex: Int, action: RelayAction) =
        withContext(Dispatchers.IO) {
            client.controlRelay(device.endpoint(), status, relayIndex, action)
        }

    /** The device list as JSON; passwords are written in plain text only when [includePasswords] is set. */
    suspend fun exportDevices(includePasswords: Boolean, compact: Boolean = false): Pair<String, Int> {
        val list = devices.first()
        val file = DeviceListFile(
            devices = list.map {
                TransferDevice(
                    host = it.host,
                    port = it.port,
                    description = it.description,
                    group = it.group,
                    username = it.username,
                    password = if (includePasswords) password(it) else null,
                    isDemo = it.isDemo,
                )
            },
        )
        val format = if (compact) compactJson else exportJson
        return format.encodeToString(DeviceListFile.serializer(), file) to list.size
    }

    /** Adds the devices from an exported list (a file's text or a scanned QR code), skipping ones already present (same host and port). */
    suspend fun importDevices(text: String): ImportResult {
        val file = runCatching { json.decodeFromString(DeviceListFile.serializer(), QrCodec.decode(text.trim())) }
            .getOrNull()
            ?.takeIf { it.format == DeviceListFile.FORMAT }
            ?: throw InvalidDeviceFileException()
        val existing = devices.first().map { it.host.lowercase() to it.port }.toMutableSet()
        var added = 0
        file.devices.forEach { d ->
            if (d.host.isBlank() || !existing.add(d.host.lowercase() to httpPort(d.port, d.useHttps))) return@forEach
            save(
                DeviceConfig(
                    id = "",
                    host = d.host,
                    port = httpPort(d.port, d.useHttps),
                    description = d.description,
                    group = d.group,
                    username = d.username,
                    isDemo = d.isDemo,
                ),
                plainPassword = d.password.orEmpty(),
            )
            added++
        }
        return ImportResult(added = added, skipped = file.devices.size - added)
    }

    /**
     * On the first start after updating from the previous TCW Control app, takes over the devices
     * (with their passwords) and the refresh interval it had saved. Runs once; does nothing when
     * this app already has devices.
     */
    suspend fun importLegacyOnce() {
        importLegacyDevices()
        importLegacyPasswords()
        deleteLegacyOnce()
    }

    /**
     * Removes the old app's files (device list, encrypted passwords, teracom.state) once everything
     * in them is in this app: every old device is here, with its password when it had one, and
     * every encrypted password store could be opened. Otherwise they stay, so nothing is lost.
     */
    private suspend fun deleteLegacyOnce() {
        if (store.data.first()[LEGACY_DELETED] == true) return
        withContext(Dispatchers.IO) {
            val legacyImport = LegacyImport(appContext)
            val done = if (!legacyImport.hasData()) {
                true
            } else {
                val legacy = legacyImport.read()
                val ours = devices.first()
                val takenOver = legacy != null && legacy.passwordsComplete && legacy.devices.all { old ->
                    ours.any { d ->
                        d.host.trim().equals(old.address.trim(), ignoreCase = true) && d.port == old.port &&
                            (old.password.isEmpty() || d.encryptedPassword.isNotEmpty())
                    }
                }
                takenOver && legacyImport.deleteAll()
            }
            if (done) store.edit { it[LEGACY_DELETED] = true }
        }
    }

    private suspend fun importLegacyDevices() {
        if (store.data.first()[LEGACY_IMPORTED] == true) return
        withContext(Dispatchers.IO) {
            if (devices.first().isEmpty()) {
                val legacy = LegacyImport(appContext).read()
                legacy?.devices?.forEach { d ->
                    save(
                        DeviceConfig(
                            id = "",
                            host = d.address,
                            port = d.port,
                            description = d.description,
                            username = d.username,
                            isDemo = d.isDemo,
                        ),
                        plainPassword = d.password.ifEmpty { if (d.isDemo) DemoUnit.PASSWORD else "" },
                    )
                }
                legacy?.refreshIndex
                    ?.let { LegacyDevices.refreshSeconds(it, REFRESH_OPTIONS) }
                    ?.let { setRefreshSeconds(it) }
            }
            store.edit { it[LEGACY_IMPORTED] = true }
        }
    }

    /**
     * Fills in passwords that 4.0.0 could not read from the old app (it opened the old secure
     * storage with the wrong key), for imported devices that still have none. Runs once.
     */
    private suspend fun importLegacyPasswords() {
        if (store.data.first()[LEGACY_PASSWORDS_IMPORTED] == true) return
        withContext(Dispatchers.IO) {
            val legacy = LegacyImport(appContext).read()?.devices.orEmpty().filter { it.password.isNotEmpty() }
            if (legacy.isNotEmpty()) {
                val found = devices.first().mapNotNull { device ->
                    if (device.encryptedPassword.isNotEmpty()) return@mapNotNull null
                    val match = legacy.firstOrNull {
                        it.address.trim().equals(device.host.trim(), ignoreCase = true) &&
                            it.port == device.port && it.username == device.username
                    } ?: return@mapNotNull null
                    device.id to SecretBox.encrypt(match.password)
                }.toMap()
                if (found.isNotEmpty()) {
                    update { list -> list.map { d -> found[d.id]?.let { d.copy(encryptedPassword = it) } ?: d } }
                }
            }
            store.edit { it[LEGACY_PASSWORDS_IMPORTED] = true }
        }
    }

    /** The name shown for a device in notifications and the alarm log. */
    fun displayName(device: DeviceConfig, model: String = device.lastModel): String =
        device.description.ifEmpty { model.ifEmpty { device.host } }

    private fun DeviceConfig.endpoint() = Endpoint(host, port, username, password(this))

    /**
     * 4.0.x test builds had an HTTPS option; this version talks HTTP only. Moves such devices back
     * to HTTP once: port 443 becomes 80, any other port stays.
     */
    suspend fun dropHttpsOnce() {
        if (store.data.first()[HTTPS_DROPPED] == true) return
        update { list ->
            list.map { d ->
                if (d.useHttps || d.allowSelfSigned) {
                    d.copy(port = httpPort(d.port, d.useHttps), useHttps = false, allowSelfSigned = false)
                } else {
                    d
                }
            }
        }
        store.edit { it[HTTPS_DROPPED] = true }
    }

    /** Whether the Product Lifecycle Notice still has to be shown (once, after installing 4.1.0 or later). */
    val lifecycleNoticePending: Flow<Boolean> = store.data.map { it[LIFECYCLE_NOTICE_SHOWN] != true }

    suspend fun setLifecycleNoticeShown() {
        store.edit { it[LIFECYCLE_NOTICE_SHOWN] = true }
    }

    /** Whether the Security Notice still has to be shown for this install or update ([versionCode]). */
    fun securityNoticePending(versionCode: Long): Flow<Boolean> =
        store.data.map { (it[SECURITY_NOTICE_VERSION] ?: 0L) < versionCode }

    suspend fun setSecurityNoticeShown(versionCode: Long) {
        store.edit { it[SECURITY_NOTICE_VERSION] = versionCode }
    }

    private suspend fun rememberModel(id: String, model: String) {
        if (devices.first().firstOrNull { it.id == id }?.lastModel == model) return
        update { list -> list.map { if (it.id == id) it.copy(lastModel = model) else it } }
    }

    private suspend fun update(transform: (List<DeviceConfig>) -> List<DeviceConfig>) {
        store.edit { prefs ->
            val current = prefs[DEVICES]
                ?.let { runCatching { json.decodeFromString<List<DeviceConfig>>(it) }.getOrNull() }
                ?: emptyList()
            prefs[DEVICES] = json.encodeToString(transform(current))
        }
    }

    companion object {
        const val DEFAULT_REFRESH_SECONDS = 60
        val REFRESH_OPTIONS = listOf(2, 5, 10, 30, 60)
        const val DEFAULT_ALARM_CHECK_SECONDS = 60
        val ALARM_CHECK_OPTIONS = listOf(30, 60, 120, 300, 600, 900, 1800)
        private val DEVICES = stringPreferencesKey("devices")
        private val REFRESH_SECONDS = intPreferencesKey("refresh_seconds")
        private val MONITORING = booleanPreferencesKey("monitoring_enabled")
        private val ALARM_CHECK_SECONDS = intPreferencesKey("alarm_check_seconds")
        private val ALARM_LOG = booleanPreferencesKey("alarm_log_enabled")
        private val CONFIRM_RELAYS = booleanPreferencesKey("confirm_relays")
        private val THEME = stringPreferencesKey("theme_mode")
        private val GROUP_ORDER = stringPreferencesKey("group_order")
        private val LEGACY_IMPORTED = booleanPreferencesKey("legacy_imported")
        private val LEGACY_PASSWORDS_IMPORTED = booleanPreferencesKey("legacy_passwords_imported")
        private val LEGACY_DELETED = booleanPreferencesKey("legacy_deleted")
        private val HTTPS_DROPPED = booleanPreferencesKey("https_dropped")
        private val LIFECYCLE_NOTICE_SHOWN = booleanPreferencesKey("lifecycle_notice_shown")
        private val SECURITY_NOTICE_VERSION = longPreferencesKey("security_notice_version")

        /** The HTTP port for a device saved with HTTPS on the standard port (443 → 80). */
        fun httpPort(port: Int, wasHttps: Boolean) = if (wasHttps && port == 443) 80 else port
    }
}
