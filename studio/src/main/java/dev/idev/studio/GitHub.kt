package dev.idev.studio

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

const val calculatorRepo = "c12n/swiftui-calculator"
const val calculatorCommit = "eb6097733c9d5191437508ce61f7f1af408e4cab"

data class SwiftProject(
    val repo: String,
    val revision: String,
    val sources: Map<String, String>,
    val license: String,
    val icons: Map<String, ByteArray>,
)

fun fetchProject(cache: File, address: String, revision: String, folder: String): SwiftProject {
    val repo = address.trim().removePrefix("https://github.com/").trimEnd('/').removeSuffix(".git")
    require(
        repo.matches(Regex("[A-Za-z0-9-]{1,39}/[A-Za-z0-9_.-]{1,100}")) &&
            repo.substringAfter('/') !in listOf(".", "..")
    ) {
        "Enter a public GitHub owner/repository"
    }
    val ref = revision.trim().ifEmpty { "HEAD" }
    require(
        ref.matches(Regex("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*")) &&
            ".." !in ref &&
            "." !in ref.split('/') &&
            ref.length <= 200
    ) {
        "Invalid branch, tag or commit"
    }
    val root = folder.trim().trim('/').let { if (it.isEmpty()) "" else "$it/" }
    val archive = File.createTempFile("github", ".zip", cache)
    val conn =
        URL("https://codeload.github.com/$repo/zip/$ref").openConnection() as HttpURLConnection
    try {
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        check(conn.responseCode == 200) {
            "GitHub returned ${conn.responseCode}. Check the public repository and revision."
        }
        conn.inputStream.use { input ->
            archive.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var total = 0
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= 32 * 1024 * 1024) {
                        "Choose a repository under 32 MiB compressed"
                    }
                    out.write(buffer, 0, n)
                }
            }
        }
        return readProject(archive, repo, ref, root)
    } finally {
        conn.disconnect()
        archive.delete()
    }
}

fun readProject(archive: File, repo: String, ref: String, root: String): SwiftProject =
    ZipFile(archive).use { zip ->
        val sources = linkedMapOf<String, String>()
        var license = ""
        val icons = linkedMapOf<String, ByteArray>()
        var iconBudget = 3000000
        val catalog = Regex("""(?:.*/)?(AppIcon[A-Za-z0-9_-]{0,40})[.]appiconset/Contents[.]json""")
        var remaining = 2000000
        require(zip.size() <= 15000) { "Too many entries in repository" }
        for (entry in zip.entries()) {
            val path = entry.name.substringAfter('/', "")
            if (entry.isDirectory || path.isEmpty()) continue
            require(
                path.split('/').none { it == ".." || it.isEmpty() } &&
                    '\\' !in path &&
                    path.none { it.isISOControl() }
            ) {
                "Invalid repository path"
            }
            fun read(limit: Int) =
                zip.getInputStream(entry).use {
                    it.readNBytes(limit + 1).also { bytes ->
                        require(bytes.size <= limit) { "Project too large at ${path.take(80)}" }
                    }
                }
            if (path.lowercase() in listOf("license", "license.md", "license.txt", "copying"))
                if (license.isEmpty()) license = read(256000).decodeToString()
            if (!path.startsWith(root)) continue
            val set = catalog.matchEntire(path)?.groupValues?.get(1)
            if (set != null && set !in icons && icons.size < 10) {
                val json = read(64000).decodeToString()
                val images =
                    runCatching { org.json.JSONObject(json).getJSONArray("images") }.getOrNull()
                        ?: continue
                val name =
                    (0 until images.length())
                        .mapNotNull { images.optJSONObject(it) }
                        .firstOrNull {
                            it.optString("size") == "1024x1024" && !it.has("appearances")
                        }
                        ?.optString("filename") ?: continue
                if ('/' in name || !name.endsWith(".png", true)) continue
                val image =
                    zip.getEntry(entry.name.substringBeforeLast('/') + "/" + name) ?: continue
                if (image.size !in 1..iconBudget.toLong()) continue
                val bytes = zip.getInputStream(image).use { it.readNBytes(iconBudget + 1) }
                require(bytes.size <= iconBudget)
                iconBudget -= bytes.size
                icons[set] = bytes
            }
            if (!path.isCode() || path.substringAfterLast('/') == "Package.swift") continue
            if (
                path.removePrefix(root).split('/').any {
                    it.startsWith('.') || it.endsWith("Tests") || it == "Pods"
                }
            )
                continue
            require(sources.size < 128 && path.length <= 512 && path !in sources) {
                "Select a smaller app folder"
            }
            val bytes = read(remaining)
            remaining -= bytes.size
            sources[path] = bytes.decodeToString(throwOnInvalidSequence = true)
        }
        val entry =
            sources.filter { (path, text) -> path.hasEntry(text) }.keys.singleOrNull()
                ?: error("Select a folder containing one @main or int main entry point")
        val commit = zip.comment?.takeIf { it.matches(Regex("[0-9a-f]{40}")) } ?: ref
        return SwiftProject(
            repo,
            commit,
            mapOf(entry to sources.getValue(entry)) + sources,
            license,
            icons,
        )
    }
