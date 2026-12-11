package com.edde746.plezy.settings.sync

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.secrets.SecretStore
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.export.SettingsBackup
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock
import kotlin.time.Instant

/** Synchronizes eligible device settings with a private Git repository. */
class SettingsSync(
    private val backup: SettingsBackup,
    private val settings: DeviceSettingsRepository,
    private val secrets: SecretStore,
    private val gates: SyncLockGates,
    private val providerFactory: (SyncConfig, String) -> GitContents,
    private val clock: Clock = Clock.System,
    private val deviceClass: SyncDeviceClass,
    private val stamper: SettingsChangeStamper = SettingsChangeStamper(settings, backup, clock),
) {
    private var attachedScope: CoroutineScope? = null

    /**
     * Saves [config] and turns Sync on. A null or blank [token] keeps the one already saved (the page never shows it back);
     * with none saved that's [SyncError.Auth].
     */
    suspend fun configure(config: SyncConfig, token: String?) {
        if (token.isNullOrBlank()) {
            if (!hasToken()) throw SyncError.Auth()
        } else {
            secrets.put(TOKEN, token.trim().encodeToByteArray())
        }
        settings.set(AppSettings.settingsSyncConfig, config.json())
        settings.set(AppSettings.settingsSyncEnabled, true)
        attachedScope?.let(stamper::start)
    }

    /** Fork: replaces the write-only access token without exposing it to callers. */
    suspend fun setToken(token: String) {
        if (token.isBlank()) throw SyncError.Invalid("A token is required")
        secrets.put(TOKEN, token.trim().encodeToByteArray())
    }

    /** Disables sync and removes its local configuration, history, and token. */
    suspend fun disable() {
        stamper.stop()
        stamper.clear()
        secrets.delete(TOKEN)
        settings.reset(AppSettings.settingsSyncEnabled)
        settings.reset(AppSettings.settingsSyncConfig)
        settings.reset(AppSettings.settingsSyncLedger)
        settings.reset(AppSettings.settingsSyncStamps)
    }

    /** Whether sync has been enabled locally. */
    suspend fun isEnabled(): Boolean = settings.value(AppSettings.settingsSyncEnabled)

    /** Stored configuration without the secret token. */
    suspend fun config(): SyncConfig? = settings.value(AppSettings.settingsSyncConfig)?.config()

    /** Whether a token has been stored separately in the secret store. */
    suspend fun hasToken(): Boolean = secrets.get(TOKEN) != null

    /**
     * Ties change stamping to [scope]: it runs while Sync is on, starting now if it already is and on [configure], and
     * stops on [disable]. One read at attach; nothing observes the settings while Sync is off.
     */
    fun attach(scope: CoroutineScope) {
        attachedScope = scope
        scope.launch {
            if (isEnabled()) stamper.start(scope)
        }
    }

    /** Starts change stamping in [scope]. */
    fun start(scope: CoroutineScope) = stamper.start(scope)

    /** Stops change stamping. */
    fun stop() = stamper.stop()

    /** Checks that the configured Git provider can be reached. */
    suspend fun testConnection() {
        val git = provider()
        git.checkAccess()
        // The settings file may not exist yet; one that does must be one this build reads.
        git.get(sharedPath())?.let { RemoteDoc.decode(it.bytes) }
    }

    /** Fetches and merges settings without applying the resulting plan. */
    suspend fun preview(): MergePlan = merged(fetch())

    /** Applies a previously prepared pull [plan]. */
    suspend fun pull(plan: MergePlan): PullResult {
        val writes = linkedMapOf<String, JsonObject>()
        val removes = linkedSetOf<String>()
        val blocked = mutableListOf<Change.Blocked>()
        for (change in plan.applies) {
            if (change.key == SyncKeys.PIN_LOCK_GATES) {
                val values = change.to?.get("value") as? JsonArray ?: JsonArray(emptyList())
                val gateValues = values.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                val applied = stamper.pulling({ gates.apply(syncableGates(gateValues)) }) { ok ->
                    if (ok) setOf(SettingsChangeStamper.GATES_ROW) else emptySet()
                }
                if (!applied) {
                    blocked += Change.Blocked(change.key, "unlock PIN Lock to apply")
                }
            } else if (change.to == null) {
                removes += change.key
            } else {
                writes[change.key] = change.to
            }
        }

        val imported = stamper.pulling({ backup.applyEntriesAccepted(writes, removes) }) { it.keys }
        for (change in plan.applies) {
            if (change.key in imported.keys) stamper.record(change.key, change.modifiedAt)
        }
        val gatesApplied = plan.applies
            .filter { it.key == SyncKeys.PIN_LOCK_GATES && blocked.none { blockedChange -> blockedChange.key == it.key } }
            .map { it.key }
        gatesApplied.forEach { key -> plan.applies.first { it.key == key }.let { stamper.record(key, it.modifiedAt) } }
        saveLedger(
            ledgerAfterPull(
                plan,
                readLedger(),
                plan.remote,
                imported.keys + gatesApplied,
                blocked.map { it.key }.toSet(),
            ),
        )
        return PullResult(imported.result.keysImported + gatesApplied.size, blocked)
    }

    /** Pushes local settings, retrying a remote content conflict up to three times. */
    suspend fun push(): PushResult {
        repeat(3) { attempt ->
            val fetched = fetch()
            val plan = merged(fetched)
            try {
                putDocs(fetched, plan)
                saveLedger(ledgerAfterPush(plan, readLedger()))
                return PushResult(plan.pushes.size, plan.conflicts)
            } catch (_: SyncConflictException) {
                if (attempt == 2) throw SyncError.Conflict()
            }
        }
        error("unreachable")
    }

    private suspend fun putDocs(fetched: Fetched, plan: MergePlan) {
        val docs = split(plan.merged)
        val git = provider()
        docs.forEach { (path, document) ->
            val previous = fetched.docs[path]
            if (previous == null || previous.prefs != document.prefs) {
                git.put(path, document.encode(deviceClass), fetched.files[path]?.sha, "Sync CouchGoblin settings")
            }
        }
    }

    private suspend fun merged(fetched: Fetched): MergePlan {
        val entries = backup.deviceEntries()
            .filter { SyncKeys.allowed(it.key, backup) }
            .toMutableMap()
        val stamps = stamper.merged(readStamps())
        val local = entries
            .mapValues { (key, value) -> LocalEntry(value, stamps[key]) }
            .toMutableMap()
        val base = readLedger()
        val gateValues = syncableGates(gates.current())
        // An unconfigured device has no local gate edit to compete with the remote choices.
        if (gateValues.isNotEmpty() || SyncKeys.PIN_LOCK_GATES in base.entries) {
            local[SyncKeys.PIN_LOCK_GATES] = LocalEntry(gateEntry(gateValues), stamps[SyncKeys.PIN_LOCK_GATES])
        }
        val remote = mergeRemote(fetched.docs)
        return SyncMerge.merge(base, local, remote, clock.now())
    }

    private suspend fun fetch(): Fetched {
        val git = provider()
        val paths = listOf(sharedPath(), devicePath())
        val files = linkedMapOf<String, RemoteFile?>()
        for (path in paths) {
            files[path] = git.get(path)
        }
        return Fetched(
            files.mapNotNull { (path, file) -> file?.let { path to it } }.toMap(),
            files.mapNotNull { (path, file) -> file?.let { path to RemoteDoc.decode(it.bytes) } }.toMap(),
        )
    }

    private suspend fun mergeRemote(docs: Map<String, RemoteDoc>): RemoteDoc? {
        val combined = linkedMapOf<String, RemoteEntry>()
        docs[sharedPath()]?.prefs
            ?.filterKeys { it !in SyncKeys.DEVICE_CLASS_KEYS && SyncKeys.allowed(it, backup) }
            ?.let(combined::putAll)
        docs[devicePath()]?.prefs
            ?.filterKeys { it in SyncKeys.DEVICE_CLASS_KEYS && SyncKeys.allowed(it, backup) }
            ?.let(combined::putAll)
        return if (combined.isEmpty()) null else RemoteDoc(clock.now(), deviceClass.id, combined)
    }

    private suspend fun split(doc: RemoteDoc): Map<String, RemoteDoc> {
        val shared = doc.prefs.filterKeys { it !in SyncKeys.DEVICE_CLASS_KEYS }
        val device = doc.prefs.filterKeys { it in SyncKeys.DEVICE_CLASS_KEYS }
        return linkedMapOf(
            sharedPath() to doc.copy(prefs = shared),
            devicePath() to doc.copy(prefs = device),
        )
    }

    private suspend fun provider(): GitContents {
        val config = settings.value(AppSettings.settingsSyncConfig)?.config()
            ?: throw SyncError.Invalid("Settings sync is not configured")
        val token = secrets.get(TOKEN)?.decodeToString() ?: throw SyncError.Auth()
        return providerFactory(config, token)
    }

    private suspend fun readLedger(): Ledger = settings.value(AppSettings.settingsSyncLedger)?.let(::ledger) ?: Ledger()

    private suspend fun readStamps(): Map<String, Instant> = settings.value(AppSettings.settingsSyncStamps)
        ?.mapNotNull { (key, value) ->
            value.jsonPrimitive.contentOrNull
                ?.let { text -> runCatching { Instant.parse(text) }.getOrNull()?.let { key to it } }
        }
        ?.toMap()
        .orEmpty()

    private suspend fun saveLedger(ledger: Ledger) {
        settings.set(AppSettings.settingsSyncLedger, ledger.json())
        val stamps = stamper.merged(readStamps())
        settings.set(AppSettings.settingsSyncStamps, JsonObject(stamps.mapValues { JsonPrimitive(it.value.toString()) }))
    }

    private suspend fun sharedPath() = syncPath("settings.json")

    private suspend fun devicePath() = syncPath("devices/${deviceClass.id}.json")

    /** [file] under the configured prefix; an empty or "/" prefix means the repository's root. */
    private suspend fun syncPath(file: String): String {
        val prefix = settings.value(AppSettings.settingsSyncConfig)?.config()?.pathPrefix?.trim('/') ?: "couchgoblin"
        return if (prefix.isEmpty()) file else "$prefix/$file"
    }

    private data class Fetched(
        val files: Map<String, RemoteFile>,
        val docs: Map<String, RemoteDoc>,
    )

    companion object {
        private const val TOKEN = "settings_sync.token"

        /** Creates the appropriate Contents API client, accepting GitHub Enterprise URLs and Forgejo bases. */
        fun defaultProvider(http: HttpClient): (SyncConfig, String) -> GitContents = { config, token ->
            when (config.provider.lowercase()) {
                "github" -> GitHubContents(
                    http,
                    config.owner,
                    config.repo,
                    config.branch,
                    token,
                    config.baseUrl ?: "https://api.github.com",
                )
                "forgejo" -> ForgejoContents(
                    http,
                    config.baseUrl ?: throw SyncError.Invalid("Forgejo requires a base URL"),
                    config.owner,
                    config.repo,
                    config.branch,
                    token,
                )
                else -> throw SyncError.Invalid("Unknown sync provider: ${config.provider}")
            }
        }
    }
}
