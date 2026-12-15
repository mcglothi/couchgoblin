package com.edde746.plezy

import android.content.Intent
import android.net.Uri
import com.edde746.plezy.youtube.YouTubeClient

/**
 * Fork: Hands off YouTube video playback to an installed app via Android intents:
 * prefers SmartTube if installed, otherwise YouTube TV / mobile via https://www.youtube.com/watch?v=ID.
 * Never embeds or downloads YouTube streams.
 */
internal object YouTubeLauncher {
    /** Real SmartTube release packages: current signed releases first, then legacy stable/beta IDs. */
    val SMARTTUBE_PACKAGES = listOf(
        "org.smarttube.stable",
        "org.smarttube.beta",
        "com.teamsmart.videomanager.tv",
        "com.liskovsoft.smarttubetv.beta",
    )

    const val YOUTUBE_TV_PACKAGE = "com.google.android.youtube.tv"
    const val YOUTUBE_MOBILE_PACKAGE = "com.google.android.youtube"

    /**
     * Tries candidate intents in preference order using [start]; returns true on the first app that accepts the handoff,
     * or false if the video ID is invalid or no compatible app is installed.
     */
    fun launch(videoId: String, isTv: Boolean, start: (Intent) -> Boolean): Boolean {
        val watchUrl = YouTubeClient.watchUrl(videoId) ?: return false
        val watchUri = Uri.parse(watchUrl)
        val candidates = buildList {
            for (pkg in SMARTTUBE_PACKAGES) {
                add(Intent(Intent.ACTION_VIEW, watchUri).setPackage(pkg))
            }
            if (isTv) {
                add(Intent(Intent.ACTION_VIEW, watchUri).setPackage(YOUTUBE_TV_PACKAGE))
                add(Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$videoId")).setPackage(YOUTUBE_TV_PACKAGE))
                add(Intent(Intent.ACTION_VIEW, watchUri).setPackage(YOUTUBE_MOBILE_PACKAGE))
            } else {
                add(Intent(Intent.ACTION_VIEW, watchUri).setPackage(YOUTUBE_MOBILE_PACKAGE))
                add(Intent(Intent.ACTION_VIEW, watchUri).setPackage(YOUTUBE_TV_PACKAGE))
                add(Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$videoId")).setPackage(YOUTUBE_TV_PACKAGE))
            }
        }
        return candidates.any(start)
    }
}
