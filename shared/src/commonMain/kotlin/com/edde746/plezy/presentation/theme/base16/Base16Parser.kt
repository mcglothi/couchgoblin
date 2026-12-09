package com.edde746.plezy.presentation.theme.base16

/** Fork: Strict scalar-only Base16 YAML reader. Unsupported YAML constructs fail instead of being interpreted. */
object Base16Parser {
    const val MAX_BYTES = 16 * 1024

    /** Reads a scheme with a caller supplied filename id; throws [IllegalArgumentException] for invalid input. */
    fun parse(input: String, id: String): Base16Scheme {
        require(input.encodeToByteArray().size <= MAX_BYTES) { "Scheme exceeds 16 KiB" }
        val values = mutableMapOf<String, String>()
        var nested = false
        var paletteSeen = false
        for (raw in input.replace("\r\n", "\n").split('\n')) {
            require('\t' !in raw && '\r' !in raw)
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            val colon = line.indexOf(':')
            require(colon > 0) { "Expected a key" }
            val key = line.substring(0, colon)
            val indented = raw.startsWith(' ')
            if (key == "palette") {
                require(!indented && !paletteSeen && scalar(line.substring(colon + 1)).isEmpty())
                nested = true
                paletteSeen = true
                continue
            }
            val color = key.matches(Regex("base0[0-9A-F]"))
            require(if (color) indented == nested else !indented)
            if (!indented) nested = false
            require(color || key in listOf("system", "name", "scheme", "author", "variant")) { "Unknown key: $key" }
            require(values.put(key, scalar(line.substring(colon + 1))) == null) { "Duplicate key: $key" }
        }
        val modern = "name" in values
        require(("scheme" in values) != modern)
        if (modern) require(paletteSeen && values["system"] == "base16" && values["variant"] in listOf("dark", "light"))
        else require(!paletteSeen && "system" !in values && "variant" !in values)
        val colors = (0..15).map {
            val hex = values["base0" + it.toString(16).uppercase()]?.removePrefix("#") ?: errorMissing()
            require(hex.matches(Regex("[0-9a-fA-F]{6}")))
            0xFF000000 or hex.toLong(16)
        }
        val variant = values["variant"] ?: if (com.edde746.plezy.presentation.theme.Palette.contrastRatio(colors[0], 0xFFFFFFFF) >
            com.edde746.plezy.presentation.theme.Palette.contrastRatio(colors[0], 0xFF000000)) "dark" else "light"
        return Base16Scheme(id, values[if (modern) "name" else "scheme"] ?: errorMissing(), values["author"] ?: errorMissing(), variant, colors)
    }

    private fun errorMissing(): Nothing = throw IllegalArgumentException("Missing scheme key")

    private fun scalar(raw: String): String {
        val value = raw.trim()
        if (value.startsWith('\"') || value.startsWith('\'')) {
            val quote = value.first()
            val result = StringBuilder()
            var i = 1
            while (i < value.length) {
                val c = value[i++]
                if (c == quote) {
                    if (quote == '\'' && i < value.length && value[i] == '\'') {
                        result.append(quote)
                        i++
                        continue
                    }
                    val rest = value.substring(i).trim()
                    require(rest.isEmpty() || rest.startsWith('#'))
                    return result.toString()
                }
                if (c == '\\' && quote == '"') {
                    require(i < value.length)
                    result.append(when (val escaped = value[i++]) {
                        '\\', '"' -> escaped
                        'n' -> '\n'
                        't' -> '\t'
                        else -> throw IllegalArgumentException("Unsupported escape")
                    })
                } else result.append(c)
            }
            throw IllegalArgumentException("Unclosed quote")
        }
        if (value.startsWith('#')) return ""
        val result = value.substringBefore(" #").trim()
        require(result.none { it in "{}[]&*!|>\"'" })
        return result
    }
}
