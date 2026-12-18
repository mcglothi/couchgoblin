package com.edde746.plezy.data.settings

import com.edde746.plezy.data.Tx
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.ThemeMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One coherent read for a web draft, checked again inside the write transaction. */
@Serializable
internal data class HomeStudioSnapshot(val layout: HomeLayout, val designs: List<HomeDesign>, val mode: ThemeMode?) {
    fun revision(): String = Json.encodeToString(serializer(), this)
        .fold(17L) { hash, ch -> hash * 31 + ch.code }.toString()
}

internal fun Tx.readStudio(): HomeStudioSnapshot {
    val sizes = readSetting(AppSettings.surfaceCardSizes)
    val studio = readSetting(AppSettings.homeStudio)
    val mode = readSetting(AppSettings.themeMode)
    return HomeStudioSnapshot(
        HomeLayout(
            sizes["home.poster"] ?: 100, sizes["home.landscape"] ?: 100,
            readSetting(AppSettings.homeFocusInfo), readSetting(AppSettings.homeFocusInfoSize),
            readSetting(AppSettings.homeShortcuts), studio.rows,
            if (mode == ThemeMode.BASE16) readSetting(AppSettings.base16Scheme) else null,
        ), studio.designs, mode,
    )
}

class StudioConflict : IllegalStateException()
