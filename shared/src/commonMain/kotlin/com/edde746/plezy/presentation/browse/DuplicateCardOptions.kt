package com.edde746.plezy.presentation.browse

import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.duplicateCopyGroups

/** Fork: collapse only catalog matches and retain the observed copies for the playback picker. */
fun CardOptions.mergeCopies(items: List<MediaItem>): List<MediaItem> =
    duplicateCopies?.merge(items, mergeDuplicateCopies)
        ?: if (mergeDuplicateCopies) duplicateCopyGroups(items).map { it.first() } else items
