package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.ArtistPhotoAttribution
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

private val ccLicense = Regex("/licenses/(by|by-sa)/(2\\.0|2\\.5|3\\.0|4\\.0)/?")
private val ccPublicDomain = Regex("/publicdomain/(zero|mark)/1\\.0/?")
private val spaces = Regex("\\s+")

private fun JSONObject.attributionText(key: String, length: Int): String? = (opt(key) as? String)
    ?.trim()?.takeIf { it.length in 1..length }?.replace(spaces, " ")
    ?.takeUnless { value -> value.any { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' } }

private fun JSONObject.attributionUrl(key: String, host: String) = (opt(key) as? String)
    ?.takeIf { it.length <= 1200 && it == it.trim() }?.toHttpUrlOrNull()
    ?.takeIf { it.isHttps && it.host == host && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() }
    ?.newBuilder()?.query(null)?.fragment(null)?.build()

internal fun JSONObject.readArtistPhotoAttribution(): ArtistPhotoAttribution? {
    val source = opt("source") as? String ?: return null
    if (source == "kugou") {
        val credit = attributionText("credit", 300) ?: "KuGou"
        val licenseName = attributionText("license", 80).orEmpty()
        val pageUrl = (opt("pageUrl") as? String)
            ?.takeIf { it.length <= 1200 && it == it.trim() }?.toHttpUrlOrNull()
            ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
            ?.toString().orEmpty()
        val licenseUrl = (opt("licenseUrl") as? String)
            ?.takeIf { it.length <= 1200 && it == it.trim() }?.toHttpUrlOrNull()
            ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
            ?.toString()
        return ArtistPhotoAttribution(credit, licenseName, licenseUrl, pageUrl)
    }
    if (source != "commons") return null
    val page = attributionUrl("pageUrl", "commons.wikimedia.org")?.takeIf {
        it.pathSegments.firstOrNull() == "wiki" && it.pathSegments.getOrNull(1)?.let { title ->
            title.startsWith("File:") && title.length > "File:".length
        } == true
    } ?: return null
    val credit = attributionText("credit", 300)
    val licenseName = attributionText("license", 80)
    if (isNull("licenseUrl")) {
        return if (licenseName == "Public domain") ArtistPhotoAttribution(credit, licenseName, null, page.toString()) else null
    }
    val licenseUrl = attributionUrl("licenseUrl", "creativecommons.org") ?: return null
    val license = ccLicense.matchEntire(licenseUrl.encodedPath)?.destructured
    val publicDomain = ccPublicDomain.matchEntire(licenseUrl.encodedPath)?.groupValues?.get(1)
    if (license != null && credit == null) return null
    val canonicalName = when {
        license != null -> "CC ${license.component1().uppercase()} ${license.component2()}"
        publicDomain == "zero" -> "CC0 1.0"
        publicDomain == "mark" -> "Public Domain Mark 1.0"
        else -> return null
    }
    return ArtistPhotoAttribution(credit, canonicalName, licenseUrl.toString(), page.toString())
}

internal fun ArtistPhotoAttribution.toJson(): JSONObject = JSONObject().put("source", "commons")
    .put("credit", credit).put("license", license).put("licenseUrl", licenseUrl).put("pageUrl", pageUrl)
