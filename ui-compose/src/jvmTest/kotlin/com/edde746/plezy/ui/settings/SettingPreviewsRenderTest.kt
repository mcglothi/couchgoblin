package com.edde746.plezy.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.edde746.plezy.ui.theme.PlezyColors
import com.edde746.plezy.ui.theme.PlezyTheme
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/** Fork: every visual setting's miniature renders, and a sheet of them is written for review when asked. */
@OptIn(ExperimentalTestApi::class, ExperimentalLayoutApi::class)
class SettingPreviewsRenderTest {
    private val cases = listOf(
        Triple("size/home.poster", null, 125f), Triple("size/home.landscape", null, 90f),
        Triple("text_scale_descriptions", null, 140f), Triple("text_scale_headers", null, 120f), Triple("text_scale_sidebar", null, 110f),
        Triple("home_focus_info_size", null, 55f), Triple("home_focus_info_title_size", null, 150f),
        Triple("library_density", null, 1f), Triple("library_density", null, 5f),
        Triple("grid_spacing", "TIGHT", null), Triple("grid_spacing", "SPACIOUS", null),
        Triple("view_mode", "GRID", null), Triple("view_mode", "LIST", null),
        Triple("episode_poster_mode", "EPISODE_THUMBNAIL", null), Triple("episode_poster_mode", "SERIES_POSTER", null),
        Triple("home_focus_info_title_size", null, 60f), Triple("text_scale_descriptions", null, 80f), Triple("size/home.landscape", null, 150f),
        Triple("sidebar_position", "TOP", null), Triple("sidebar_position", "CENTER", null),
        Triple("subtitle_font_size", null, 60f), Triple("subtitle_position", null, 20f),
        Triple("subtitle_background_opacity", null, 70f), Triple("subtitle_text_color", "#FFE14D", null),
    )

    @Test
    fun `every visual setting has a preview`() = runComposeUiTest {
        assertTrue(cases.all { SettingPreviews.has(it.first) })
        setContent {
            PlezyTheme { androidx.compose.runtime.CompositionLocalProvider(LocalSubtitlePreview provides SubtitlePreviewContext(com.edde746.plezy.data.settings.SubtitleAppearance.DEFAULT.copy(font = "Georgia")) { null }) {
                FlowRow(Modifier.width(1000.dp).background(PlezyColors.Surface).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    (System.getenv("SETTING_PREVIEW_FROM")?.toInt()?.let { cases.drop(it) } ?: cases).forEach { (id, option, value) ->
                        Column(Modifier.width(330.dp)) {
                            Text("$id ${option ?: value}")
                            SettingPreview(id, option, value)
                        }
                    }
                }
            } }
        }
        System.getenv("SETTING_PREVIEW_PNG")?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it)) }
    }
}
