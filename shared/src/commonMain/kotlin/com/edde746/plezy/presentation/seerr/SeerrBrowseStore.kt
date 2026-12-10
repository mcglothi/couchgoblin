package com.edde746.plezy.presentation.seerr

import com.edde746.plezy.catalog.CatalogItem
import com.edde746.plezy.catalog.CatalogPage
import com.edde746.plezy.servers.childScope
import com.edde746.plezy.backend.localizedErrorReason
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Fork: a selected discovery feed; filter ids are TMDB genre, studio or network ids. */
data class SeerrBrowseChoice(val key: String, val title: String, val movie: Boolean = true, val filter: String? = null, val id: Int = 0)

/** Fork: a bounded page of discovery, with explicit load more and a recoverable inline failure. */
data class SeerrBrowseState(
    val choice: SeerrBrowseChoice,
    val items: List<CatalogItem> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val hasMore: Boolean = false,
)

/** Fork: loads only the selected feed, cancels on a rapid chip change, and never polls. */
class SeerrBrowseStore(
    initial: SeerrBrowseChoice,
    private val load: suspend (SeerrBrowseChoice, Int) -> CatalogPage,
    parentScope: CoroutineScope,
) {
    private val scope = parentScope.childScope()
    private val mutableState = MutableStateFlow(SeerrBrowseState(initial))
    val state: StateFlow<SeerrBrowseState> = mutableState.asStateFlow()
    private var job: Job? = null
    private var page = 0
    private var generation = 0

    fun select(choice: SeerrBrowseChoice) {
        if (choice == state.value.choice && (job?.isActive == true || page > 0)) return
        job?.cancel()
        generation++
        page = 0
        mutableState.value = SeerrBrowseState(choice)
        more()
    }

    fun more() {
        if (job?.isActive == true || page > 0 && !state.value.hasMore) return
        val choice = state.value.choice
        val run = generation
        mutableState.value = state.value.copy(loading = true, error = null)
        job = scope.launch {
            try {
                val answer = load(choice, page + 1)
                if (run != generation) return@launch
                page++
                mutableState.value = state.value.copy(items = (state.value.items + answer.items).distinctBy { it.kind to it.ids }, loading = false, hasMore = answer.hasMore)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (run == generation) mutableState.value = state.value.copy(loading = false, error = localizedErrorReason(e))
            }
        }
    }

    fun close() = scope.cancel()
}
