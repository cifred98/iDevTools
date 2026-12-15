package dev.idev.studio

import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import org.json.JSONArray

data class Release(
    val version: String,
    val sdk: String,
    val download: String,
    val checksum: String,
)

fun latestXcode(data: String): Release {
    val items = JSONArray(data)
    for (i in 0 until items.length()) {
        val entry = items.optJSONObject(i) ?: continue
        val version = entry.optJSONObject("version") ?: continue
        if (
            entry.optString("name") != "Xcode" ||
                version.optJSONObject("release")?.optBoolean("release") != true
        )
            continue
        val url =
            entry.optJSONObject("links")?.optJSONObject("download")?.optString("url") ?: continue
        if (
            !url.matches(
                Regex(
                    "https://download[.]developer[.]apple[.]com/Developer_Tools/[A-Za-z0-9._/-]+[.]xip"
                )
            ) || ".." in url
        )
            continue
        val sdk =
            entry.optJSONObject("sdks")?.optJSONArray("iOS")?.optJSONObject(0)?.optString("number")
                ?: continue
        val hash = entry.optJSONObject("checksums")?.optString("sha1").orEmpty()
        return Release(version.getString("number"), sdk, url, hash)
    }
    error("No stable release in feed")
}

suspend fun checkRelease() =
    withContext(Dispatchers.IO) {
        val c = URL("https://xcodereleases.com/data.json").openConnection() as HttpsURLConnection
        try {
            c.connectTimeout = 12000
            c.readTimeout = 16000
            c.instanceFollowRedirects = false
            check(c.responseCode == 200)
            latestXcode(c.inputStream.use { it.readNBytes(5000000).decodeToString() })
        } finally {
            c.disconnect()
        }
    }

val testedRelease =
    Release(
        "27.3",
        "27.3",
        "https://download.developer.apple.com/Developer_Tools/Xcode_27.3/Xcode_27.3.xip",
        "fcff971a9c3737d807eca5d1ee96dca1606b2544",
    )
