package dev.idev.studio

fun main() {
    val expected = "https://apps.apple.com/us/app/id640199958"
    for (link in listOf(
        expected,
        " https://APPs.apple.com/us/app/apple-developer/id640199958?itsct=example#ratings ",
    )) check(appStoreListing(link) == expected)
    for (link in listOf(
        "",
        "http://apps.apple.com/us/app/id1",
        "https://apps.apple.com.example/us/app/id1",
        "https://apps.apple.com@evil.example/us/app/id1",
        "https://evil@apps.apple.com/us/app/id1",
        "https://apps.apple.com:443/us/app/id1",
        "https://apps.apple.com/us/app/../id1",
        "https://apps.apple.com./us/app/id1",
        "https://apps.apple.com/us/app/no-id",
        "https://apps.apple.com/us/iphone/apps",
        "https://apps.apple.com/us/app/id1/extra",
    )) check(appStoreListing(link) == null) { link }
    println("Verified official App Store link handling.")
}
