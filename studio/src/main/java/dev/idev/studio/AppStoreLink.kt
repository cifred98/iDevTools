package dev.idev.studio

import java.net.URI

internal const val IPHONE_APP_CATALOG = "https://apps.apple.com/us/iphone/apps"

private val listingPath = Regex("/(?:[a-z]{2}/)?app/(?:[A-Za-z0-9][A-Za-z0-9._~%-]*/)?id[0-9]+")

/** Returns only a direct Apple listing, dropping tracking and storefront query parameters. */
internal fun appStoreListing(value: String): String? {
    if (value.length > 2048) return null
    val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
    if (uri.scheme != "https" || !uri.rawAuthority.equals("apps.apple.com", ignoreCase = true))
        return null
    val path = uri.rawPath ?: return null
    if (!listingPath.matches(path)) return null
    // Retain the country and listing ID, not the untrusted display slug.
    val storefront = path.substringBefore("/app/")
    val id = path.substringAfterLast('/')
    return "https://apps.apple.com$storefront/app/$id"
}
