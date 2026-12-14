package com.edde746.plezy.playback

import dev.edde746.mpv.engine.Downmix
import kotlinx.serialization.Serializable

/*
 * Fork: CouchGoblin's audio preferences on top of upstream's mpv-engine (dev.edde746.mpv.engine), which owns mpv's `af`
 * and `audio-swresample-o` since 3.0.0-beta.6. Its 0.1.0 takes no filter or swresample options of an app's, so:
 * - Night mode plays through the engine's own loudness compressor ([PlayerChoices.nightMode] turns normalization on),
 *   not the fork's stronger NIGHT_MODE_FILTER preset.
 * - Surround-encoded (Dolby Pro Logic II matrix) can't be applied; the setting offers it no more, and a saved choice
 *   plays as a standard fold.
 * Restoring both needs an mpv-engine hook for an app's filter and swresample options.
 */

/** Fork: how a stereo limit folds the channels. Null (never chosen) follows the historic center-boost setting. */
@Serializable
enum class DownmixStyle { STANDARD, DIALOGUE_BOOST, SURROUND_ENCODED }

/** Fork: the style in effect: the chosen one, else dialogue boost where a center boost was set before styles existed. */
fun effectiveDownmixStyle(style: DownmixStyle?, centerBoostDb: Int): DownmixStyle =
    style ?: if (centerBoostDb > 0) DownmixStyle.DIALOGUE_BOOST else DownmixStyle.STANDARD

/** Fork: the default lift of the dialogue boost style where no center boost was set. */
const val DIALOGUE_BOOST_DEFAULT_DB = 6

/**
 * Fork: the engine's [Downmix] for the Center Boost, Normalize Downmix and Downmix Style settings: dialogue boost lifts
 * the center by the boost (by [DIALOGUE_BOOST_DEFAULT_DB] while it is 0); standard, and surround-encoded (which the
 * engine can't apply), fold without a lift.
 */
fun forkDownmix(centerBoostDb: Int, normalize: Boolean, style: DownmixStyle?): Downmix = when (effectiveDownmixStyle(style, centerBoostDb)) {
    DownmixStyle.DIALOGUE_BOOST -> Downmix((centerBoostDb.takeIf { it > 0 } ?: DIALOGUE_BOOST_DEFAULT_DB).coerceAtMost(Downmix.MAX_CENTER_BOOST_DB), normalize)
    DownmixStyle.STANDARD, DownmixStyle.SURROUND_ENCODED -> Downmix(0, normalize)
}
