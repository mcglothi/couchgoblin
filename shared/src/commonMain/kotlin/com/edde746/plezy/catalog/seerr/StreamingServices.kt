package com.edde746.plezy.catalog.seerr

/**
 * Fork: the streaming services Explore can browse through Seerr's TMDB catalog. Ids are TMDB watch-provider ids;
 * browsing needs no subscription: TMDB lists every title a service carries, and a title can be requested from Seerr.
 */
object StreamingServices {
    data class Service(val id: Int, val name: String)

    val ALL = listOf(
        Service(8, "Netflix"), Service(9, "Prime Video"), Service(337, "Disney+"), Service(1899, "Max"),
        Service(15, "Hulu"), Service(350, "Apple TV+"), Service(531, "Paramount+"), Service(386, "Peacock"),
        Service(283, "Crunchyroll"), Service(43, "Starz"), Service(37, "Showtime"), Service(526, "AMC+"),
    )

    val DEFAULT: List<String> = listOf(8, 9, 337, 1899, 15, 350).map { it.toString() }

    /** TMDB's catalogs differ by country; Seerr's discover takes the region per request. */
    const val REGION = "US"

    fun named(id: Int): String = ALL.firstOrNull { it.id == id }?.name ?: "#$id"

    /** The hub id of one service's movies or shows. */
    fun hubId(id: Int, movie: Boolean) = "provider:$id:${if (movie) "movie" else "tv"}"

    /** (service id, movie) of a [hubId]; null for anything else. */
    fun parseHub(hub: String): Pair<Int, Boolean>? {
        val parts = hub.split(':').takeIf { it.size == 3 && it[0] == "provider" } ?: return null
        val id = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return when (parts[2]) { "movie" -> id to true; "tv" -> id to false; else -> null }
    }
}
