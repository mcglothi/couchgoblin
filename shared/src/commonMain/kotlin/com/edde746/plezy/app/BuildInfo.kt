package com.edde746.plezy.app

/** Immutable identity embedded in a product build and shared by UI, logs, exports, and the control API. */
data class BuildInfo(
    val version: String,
    val commit: String,
    val buildDate: String,
    val flavor: BuildFlavor,
) {
    /** User-facing identity used consistently wherever a build is named. */
    val displayName: String get() = "CouchGoblin $version ($commit · $buildDate)"

    companion object {
        fun unknown(version: String, flavor: BuildFlavor) = BuildInfo(version, "unknown", "unknown", flavor)
    }
}
