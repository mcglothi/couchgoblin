package com.edde746.plezy.playback

import dev.edde746.mpv.engine.AudioChannels
import dev.edde746.mpv.engine.Downmix
import kotlinx.serialization.Serializable

/*
 * Fork: CouchGoblin's audio preferences on top of upstream's mpv-engine (dev.edde746.mpv.engine), which owns mpv's `af`
 * and `audio-swresample-o` since 3.0.0-beta.6 and takes no filter or swresample options of an app's. The engine does
 * yield a property to a line of the user's mpv.conf (MpvUserConfig.appWrites), so the fork's two extras ride there as
 * lines ahead of the user's own ([forkMpvConfig]), read as each player starts:
 * - Night mode: `af` is [NIGHT_MODE_FILTER], and the player asks for normalization so the audio is decoded.
 * - Surround-encoded with the stereo limit: `audio-swresample-o` builds the Dolby Pro Logic II matrix.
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

/** Fork: speech-friendly linked compression with modest makeup and a ceiling, cheap enough for Shield hardware. */
const val NIGHT_MODE_FILTER =
    "acompressor=threshold=-30dB:ratio=8:knee=6dB:attack=5:release=250:makeup=8dB:link=maximum," +
        "alimiter=limit=-6dB:attack=1:release=80:level=false"

/** Fork: swresample's Dolby Pro Logic II matrix for a stereo fold (it replaces the dialogue boost, never adds to it). */
const val SURROUND_ENCODED_SWRESAMPLE = "matrix_encoding=dplii"

/**
 * Fork: the mpv.conf lines for the fork's audio extras, to go ahead of the user's own (whose lines win): night mode's
 * `af`, and with [channels] at stereo and the Surround-encoded [style], the Pro Logic II `audio-swresample-o`.
 */
fun forkMpvConfig(nightMode: Boolean, style: DownmixStyle?, channels: AudioChannels): String = buildList {
    if (nightMode) add("af=$NIGHT_MODE_FILTER")
    if (style == DownmixStyle.SURROUND_ENCODED && channels == AudioChannels.STEREO) add("audio-swresample-o=$SURROUND_ENCODED_SWRESAMPLE")
}.joinToString("\n")
