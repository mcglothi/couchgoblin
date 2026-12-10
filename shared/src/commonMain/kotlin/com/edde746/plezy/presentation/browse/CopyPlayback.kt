package com.edde746.plezy.presentation.browse

import com.edde746.plezy.format.formatByteSize
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaVersion
import com.edde746.plezy.model.copyIdentityKeys
import com.edde746.plezy.playback.session.PlayRequest
import com.edde746.plezy.model.ServerId

/** Fork: a version retains its own server/item coordinates, never an index in a merged Media list. */
data class CopyPlaybackOption(val item: MediaItem, val version: MediaVersion, val mediaIndex: Int) {
    val key: String get() = "${item.globalKey}/${version.id}"
    val label: String get() = listOfNotNull(
        item.editionTitle, version.displayLabel,
        when { version.parts.any { it.streams.any { stream -> stream.dolbyVision } } -> "Dolby Vision"
            version.parts.any { it.streams.any { stream -> stream.hdr } } -> "HDR"
            else -> null },
        version.sizeBytes?.let(::formatByteSize), item.serverName ?: item.serverId,
    ).joinToString(" · ")
    fun request(original: PlayRequest.Item): PlayRequest.Item = original.copy(
        serverId = requireNotNull(ServerId.tryParse(item.serverId)), itemId = item.id, item = item,
        mediaIndex = mediaIndex, mediaSourceId = version.id.takeIf { item.backend != com.edde746.plezy.model.BackendKind.PLEX },
        strictMediaSelection = true, preferredVersionSignature = null,
    )
}

/** Fork: search results may have matched titles; only proven identities may enter the picker. */
fun copyPlaybackOptions(target: MediaItem, candidates: List<MediaItem>): List<CopyPlaybackOption> {
    val keys = target.copyIdentityKeys()
    return (listOf(target) + candidates).distinctBy { it.globalKey }
        .filter { it.globalKey == target.globalKey || it.copyIdentityKeys().any(keys::contains) }
        .flatMap { item -> item.mediaVersions.orEmpty().mapIndexedNotNull { index, version ->
            if (version.isPlayable && ServerId.tryParse(item.serverId) != null) CopyPlaybackOption(item, version, index) else null
        } }
}
