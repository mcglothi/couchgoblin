package com.edde746.plezy.presentation.seerr

import com.edde746.plezy.backend.localizedErrorReason
import com.edde746.plezy.catalog.CatalogItem
import com.edde746.plezy.log.Log
import com.edde746.plezy.seerr.SeerrDownload
import com.edde746.plezy.seerr.SeerrMediaStatus
import com.edde746.plezy.seerr.SeerrProduct
import com.edde746.plezy.seerr.SeerrRequestEntry
import com.edde746.plezy.seerr.SeerrRequestStatus
import com.edde746.plezy.servers.childScope
import com.edde746.plezy.strings.T
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Fork: where a request stands, for its badge's colour. */
enum class SeerrRequestStage { WAITING, DECLINED, FAILED, SEARCHING, DOWNLOADING, PARTLY_AVAILABLE, AVAILABLE }

/**
 * Fork: one row of the Requests screen.
 *
 * @param caption the year, kind and, for others' requests, who asked ("2024 · Movie · Jess").
 * @param status what the request is doing ("Downloading · 42% · 12 min left").
 * @param progress the downloads' combined progress, 0..1, while something downloads; else null.
 * @param item the title's Seerr page; null when its details didn't load.
 */
data class SeerrRequestRowUi(
    val key: String,
    val title: String,
    val caption: String?,
    val posterUrl: String?,
    val status: String,
    val stage: SeerrRequestStage,
    val progress: Float?,
    val item: CatalogItem?,
    /** Seerr's id of the request, for [SeerrRequestsStore.decide]. */
    val requestId: Int = 0,
)

/** Fork: the Requests screen's state. */
sealed interface SeerrRequestsUiState {
    data object Loading : SeerrRequestsUiState

    data class Failed(val text: String) : SeerrRequestsUiState

    data object Empty : SeerrRequestsUiState

    /** [refreshing]: a reload is running over the rows shown. */
    data class Rows(
        val rows: List<SeerrRequestRowUi>,
        val refreshing: Boolean = false,
        /** The user may approve and decline: waiting rows offer it. */
        val canManage: Boolean = false,
        /** The row a decision is being sent for. */
        val deciding: String? = null,
        /** A decision that failed, until shown. */
        val message: String? = null,
    ) : SeerrRequestsUiState
}

/**
 * Fork: the Requests screen: Seerr's newest requests with their titles, approval and download progress. Loads when
 * shown ([ensureFresh]); while something downloads it reloads every [pollEvery] until [stopPolling].
 */
class SeerrRequestsStore(
    private val load: suspend () -> List<Pair<SeerrRequestEntry, CatalogItem?>>,
    private val product: () -> SeerrProduct,
    parentScope: CoroutineScope,
    private val pollEvery: Duration = 30.seconds,
    /** Whether the signed-in user may manage requests. */
    private val canManage: () -> Boolean = { false },
    /** Approves (true) or declines a request by id. */
    private val decideRequest: suspend (id: Int, approve: Boolean) -> Unit = { _, _ -> },
    /** Fork: the app lock's say on approving and declining ([com.edde746.plezy.servers.LockGate.SEERR_MANAGE]). */
    private val authorize: suspend () -> Boolean = { true },
) {
    private val scope = parentScope.childScope()
    private val mutableState = MutableStateFlow<SeerrRequestsUiState>(SeerrRequestsUiState.Loading)
    val state: StateFlow<SeerrRequestsUiState> = mutableState.asStateFlow()
    private var job: Job? = null
    private var poll: Job? = null

    /** Loads now, and keeps reloading while a download runs. */
    fun ensureFresh() {
        refresh()
        if (poll?.isActive == true) return
        poll = scope.launch {
            while (true) {
                delay(pollEvery)
                val shown = mutableState.value as? SeerrRequestsUiState.Rows ?: continue
                // Only a running download changes by the minute; an approved title can wait weeks for a release.
                if (shown.rows.any { it.stage == SeerrRequestStage.DOWNLOADING }) refresh()
            }
        }
    }

    /** Stops the background reloads (the screen went away). */
    fun stopPolling() {
        poll?.cancel()
        poll = null
    }

    fun refresh() {
        if (job?.isActive == true) return
        val shown = mutableState.value
        if (shown is SeerrRequestsUiState.Rows) mutableState.value = shown.copy(refreshing = true)
        job = scope.launch {
            val loaded = try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, e) { "Loading Seerr requests failed" }
                val now = mutableState.value
                mutableState.value = if (now is SeerrRequestsUiState.Rows) now.copy(refreshing = false) else SeerrRequestsUiState.Failed(localizedErrorReason(e))
                return@launch
            }
            val product = product()
            val rows = loaded.map { (entry, item) -> row(entry, item, product) }
            mutableState.value = if (rows.isEmpty()) SeerrRequestsUiState.Empty else SeerrRequestsUiState.Rows(rows, canManage = canManage())
        }
    }

    /** Approves ([approve]) or declines the waiting row [key], then reloads. */
    fun decide(key: String, approve: Boolean) {
        val shown = mutableState.value as? SeerrRequestsUiState.Rows ?: return
        if (!shown.canManage || shown.deciding != null) return
        val row = shown.rows.firstOrNull { it.key == key && it.stage == SeerrRequestStage.WAITING } ?: return
        mutableState.value = shown.copy(deciding = key)
        scope.launch {
            if (!authorize()) {
                (mutableState.value as? SeerrRequestsUiState.Rows)?.let { mutableState.value = it.copy(deciding = null) }
                return@launch
            }
            try {
                decideRequest(row.requestId, approve)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, e) { "Deciding a Seerr request failed" }
                (mutableState.value as? SeerrRequestsUiState.Rows)?.let { mutableState.value = it.copy(deciding = null, message = localizedErrorReason(e)) }
                return@launch
            }
            job?.cancel()
            job = null
            (mutableState.value as? SeerrRequestsUiState.Rows)?.let { mutableState.value = it.copy(deciding = null) }
            refresh()
        }
    }

    fun messageShown() {
        (mutableState.value as? SeerrRequestsUiState.Rows)?.let { mutableState.value = it.copy(message = null) }
    }

    fun close() = scope.cancel()

    private companion object {
        const val TAG = "SeerrRequests"
    }
}

/** Fork: [entry]'s row: its title from [item], its stage and its status line. */
internal fun row(entry: SeerrRequestEntry, item: CatalogItem?, product: SeerrProduct): SeerrRequestRowUi {
    val media = SeerrMediaStatus.resolve(entry.mediaStatusCode, product)
    val progress = downloadProgress(entry.downloads)
    val stage = when {
        entry.status == SeerrRequestStatus.DECLINED -> SeerrRequestStage.DECLINED
        entry.status == SeerrRequestStatus.FAILED -> SeerrRequestStage.FAILED
        media == SeerrMediaStatus.AVAILABLE || entry.status == SeerrRequestStatus.COMPLETED -> SeerrRequestStage.AVAILABLE
        entry.downloads.isNotEmpty() -> SeerrRequestStage.DOWNLOADING
        media == SeerrMediaStatus.PARTIALLY_AVAILABLE -> SeerrRequestStage.PARTLY_AVAILABLE
        entry.status == SeerrRequestStatus.PENDING -> SeerrRequestStage.WAITING
        else -> SeerrRequestStage.SEARCHING
    }
    val status = when (stage) {
        SeerrRequestStage.WAITING -> T.seerr.requestWaiting
        SeerrRequestStage.DECLINED -> T.seerr.requestDeclined
        SeerrRequestStage.FAILED -> T.seerr.requestFailedStage
        SeerrRequestStage.SEARCHING -> T.seerr.requestSearching
        SeerrRequestStage.PARTLY_AVAILABLE -> T.seerr.requestPartlyAvailable
        SeerrRequestStage.AVAILABLE -> T.seerr.requestAvailable
        SeerrRequestStage.DOWNLOADING -> listOfNotNull(
            T.seerr.requestDownloading,
            progress?.let { "${(it * 100).toInt()}%" },
            entry.downloads.mapNotNull { timeLeftMinutes(it.timeLeft) }.maxOrNull()?.let { T.seerr.requestTimeLeft(minutesText(it)) },
        ).joinToString(" · ")
    }
    val kind = if (entry.mediaType == "movie") T.seerr.requestKindMovie else T.seerr.requestKindShow
    val seasons = entry.seasons.takeIf { it.isNotEmpty() && entry.mediaType != "movie" }?.let { T.seerr.requestSeasons(it.sorted().joinToString(", ")) }
    return SeerrRequestRowUi(
        key = "request/${entry.id}",
        requestId = entry.id,
        title = item?.title ?: T.seerr.requestUnknownTitle,
        caption = listOfNotNull(item?.year?.toString(), kind, seasons, entry.requestedBy).joinToString(" · ").ifEmpty { null },
        posterUrl = item?.posterUrl,
        status = status,
        stage = stage,
        progress = progress.takeIf { stage == SeerrRequestStage.DOWNLOADING },
        item = item,
    )
}

/** Fork: the share of [downloads]' bytes already down, or null when none reports its size. */
internal fun downloadProgress(downloads: List<SeerrDownload>): Float? {
    val sized = downloads.filter { (it.size ?: 0) > 0 && it.sizeLeft != null }
    if (sized.isEmpty()) return null
    val total = sized.sumOf { it.size!! }
    val left = sized.sumOf { it.sizeLeft!!.coerceIn(0, it.size!!) }
    return ((total - left).toDouble() / total).toFloat().coerceIn(0f, 1f)
}

/** Fork: an arr's `timeLeft` (`hh:mm:ss`, `d.hh:mm:ss`) in whole minutes; null when unreadable. */
internal fun timeLeftMinutes(timeLeft: String?): Int? {
    val text = timeLeft?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val dotted = '.' in text.substringBefore(':')
    val days = if (dotted) text.substringBefore('.').toIntOrNull() ?: return null else 0
    val clock = (if (dotted) text.substringAfter('.') else text).split(':').map { it.toIntOrNull() ?: return null }
    if (clock.size != 3) return null
    return days * 24 * 60 + clock[0] * 60 + clock[1]
}

/** Fork: [minutes] as "2 h 5 min" / "12 min" / "< 1 min" / "1 d 3 h". */
internal fun minutesText(minutes: Int): String {
    return when {
        minutes < 1 -> "< 1 min"
        minutes < 60 -> "$minutes min"
        minutes < 24 * 60 -> "${minutes / 60} h ${minutes % 60} min"
        else -> "${minutes / (24 * 60)} d ${(minutes / 60) % 24} h"
    }
}

/** Fork: a show can be watchable as soon as an episode arrives; approval alone never makes a title ready. */
internal fun readyToWatch(entry: SeerrRequestEntry, product: SeerrProduct, since: kotlin.time.Instant): Boolean {
    if (entry.status == SeerrRequestStatus.DECLINED || entry.status == SeerrRequestStatus.FAILED) return false
    val available = SeerrMediaStatus.resolve(entry.mediaStatusCode, product) in setOf(SeerrMediaStatus.AVAILABLE, SeerrMediaStatus.PARTIALLY_AVAILABLE) || entry.status == SeerrRequestStatus.COMPLETED
    val added = entry.availableAt?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() } ?: return false
    return available && added >= since
}
