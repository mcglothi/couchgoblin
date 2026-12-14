package com.edde746.plezy.presentation.browse

import com.edde746.plezy.model.MediaItem

/** Fork: snapshots survive paging eviction; identity includes the server. Empty selection stays in selection mode. */
data class BulkSelection(val active: Boolean = false, val items: Map<String, MediaItem> = emptyMap()) {
    fun toggle(item: MediaItem): BulkSelection = copy(active = true, items = items.toMutableMap().apply {
        if (remove(item.globalKey) == null) put(item.globalKey, item)
    })
    fun selectLoaded(loaded: List<MediaItem>): BulkSelection = copy(active = true, items = items + loaded.associateBy { it.globalKey })
}

enum class BulkMediaAction { WATCHED, UNWATCHED, DELETE }
