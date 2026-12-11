package com.edde746.plezy.control

/** Kept as a resource so the UI can remain a single inspectable HTML document, not generated source. */
actual fun webConfigHtml(): String? =
    object {}.javaClass.getResourceAsStream("/web-config.html")?.bufferedReader()?.use { it.readText() }
