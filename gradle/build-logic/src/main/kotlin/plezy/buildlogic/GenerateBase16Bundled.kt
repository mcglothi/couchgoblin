package plezy.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.*

/** Fork: Generates small factory methods so neither constants nor methods approach JVM 64 KiB limits. */
abstract class GenerateBase16Bundled : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val index: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun generate() {
        val data = JsonSlurper().parse(index.get().asFile) as Map<*, *>
        val rows = data["schemes"] as List<*>
        val chunks = rows.chunked(20)
        fun literal(value: Any?): String = "\"" + value.toString().replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("$", "\\$").replace("\n", "\\n").replace("\r", "\\r") + "\""
        val file = output.get().asFile.resolve("com/edde746/plezy/presentation/theme/base16/Base16Bundled.kt")
        file.parentFile.mkdirs()
        file.writeText(buildString {
            appendLine("// Generated from base16-index.json. Do not edit.")
            appendLine("package com.edde746.plezy.presentation.theme.base16")
            appendLine("/** Fork: Offline Base16 catalog, including Plezy's local defaults. */")
            appendLine("object Base16Bundled {")
            appendLine("    val schemes: List<Base16Scheme> by lazy {")
            appendLine("        listOf(Base16Defaults.PLEZY_AMBER, Base16Defaults.DOCKET, Base16Defaults.DOCKET_LIGHT) +")
            appendLine(chunks.indices.joinToString(" + ") { "            chunk$it()" })
            appendLine("    }")
            chunks.forEachIndexed { i, chunk ->
                appendLine("    private fun chunk$i(): List<Base16Scheme> = listOf(")
                chunk.forEach { row ->
                    val fields = row as Map<*, *>
                    appendLine("        Base16Defaults.scheme(" + listOf("id", "name", "author", "variant", "palette").joinToString(", ") { literal(fields[it]) } + "),")
                }
                appendLine("    )")
            }
            appendLine("}")
        })
    }
}
