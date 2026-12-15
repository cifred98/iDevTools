package dev.idev.studio

import java.io.File

internal fun String.codeExtension() = substringAfterLast('.', "").lowercase()

internal fun String.isCode() = codeExtension() in setOf("swift", "c", "m", "h")

internal fun String.hasEntry(text: String) =
    when (codeExtension()) {
        "swift" -> Regex("""(?m)^\s*@main\b""").containsMatchIn(text)
        "m",
        "c" -> Regex("""(?m)^\s*int\s+main\s*\(""").containsMatchIn(text)
        else -> false
    }

internal class NativeSources(
    dir: File,
    val sources: Map<String, String>,
    sys: String,
    extra: String,
) {
    private val root = File(dir, "Sources")
    val units = sources.keys.filter { it.codeExtension() in setOf("c", "m") }
    val frameworks = linkedSetOf("Foundation", "UIKit")
    val search = linkedSetOf(root.path)
    val bridge: File?

    init {
        val headers = mutableListOf<File>()
        val framework =
            Regex(
                """(?m)^\s*(?:#\s*(?:import|include)\s*<|@import\s+)([A-Za-z][A-Za-z0-9_]*)(?:/|;|[.])"""
            )
        fun available(name: String) =
            File(sys, "System/Library/Frameworks/$name.framework").isDirectory
        for (name in extra.split(Regex("[,\\s]+")).filter { it.isNotBlank() }) {
            require(name.matches(Regex("[A-Za-z][A-Za-z0-9_]*")) && available(name)) {
                "Unknown SDK framework $name"
            }
            frameworks += name
        }
        for ((path, text) in sources) {
            require(
                path.split('/').none { it.isBlank() || it == "." || it == ".." } && '\\' !in path
            ) {
                "Invalid source path"
            }
            val file = File(root, path)
            file.parentFile!!.mkdirs()
            file.writeText(text)
            if (path.codeExtension() == "h") {
                search += file.parent!!
                if (file.name.endsWith("-Bridging-Header.h") || file.name == "BridgingHeader.h")
                    headers += file
            }
            framework
                .findAll(text)
                .map { it.groupValues[1] }
                .filter(::available)
                .forEach { frameworks += it }
        }
        require(headers.size <= 1) { "Choose one Swift bridging header" }
        bridge = headers.singleOrNull()
    }

    fun flags(path: String, sys: String, resources: String): List<String> {
        val objc = path.codeExtension() == "m"
        return listOf(
            "-fintegrated-cc1",
            "-target",
            "arm64-apple-ios17.0",
            "-isysroot",
            sys,
            "-resource-dir",
            "$resources/clang",
            "-nostdinc",
            "-isystem",
            "$resources/clang/include",
            "-isystem",
            "$sys/usr/include",
            "-F$sys/System/Library/Frameworks",
            "-std=gnu17",
            "-fblocks",
            "-x",
            if (objc) "objective-c" else "c",
        ) +
            (if (objc)
                listOf("-fobjc-arc", "-fmodules", "-fmodules-cache-path=${root.parent}/modules")
            else emptyList()) +
            search.map { "-I$it" } +
            listOf("-c", File(root, path).path)
    }
}
