package com.companion.cc.domain.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

internal const val RELEASES = "https://github.com/thelxy535/sylora/releases"
internal const val CHECK_INTERVAL = 24 * 60 * 60 * 1000L
internal fun shouldCheck(enabled: Boolean, last: Long, now: Long) =
    enabled && (last <= 0L || now < last || now - last >= CHECK_INTERVAL)

internal data class AppRelease(
    val tag: String,
    val notes: String,
    val size: Long,
    val sha256: String
) {
    val apkUrl get() = "$RELEASES/download/$tag/sylora-$tag-android-release.apk"
}

private val tagPattern = Regex("v(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})(?:-(alpha|beta|rc)\\.([0-9]{1,9}))?")
private val digestPattern = Regex("sha256:([0-9a-f]{64})")

private data class Version(val major: Int, val minor: Int, val patch: Int, val stage: Int, val build: Int) : Comparable<Version> {
    override fun compareTo(other: Version) = compareValuesBy(this, other,
        Version::major, Version::minor, Version::patch, Version::stage, Version::build)
}

private fun version(tag: String): Version? {
    val (a, b, c, suffix, build) = tagPattern.matchEntire(tag)?.destructured ?: return null
    val stage = when (suffix) { "alpha" -> 0; "beta" -> 1; "rc" -> 2; else -> 3 }
    return Version(a.toInt(), b.toInt(), c.toInt(), stage, build.toIntOrNull() ?: 0)
}

private fun JsonObject.field(key: String) = this[key] as? JsonPrimitive

/** Only consider signed universal release artifacts; older debug APKs are not upgrade candidates. */
internal fun selectRelease(json: String, installed: String, previews: Boolean): AppRelease? {
    var newest = requireNotNull(version("v$installed"))
    var selected: AppRelease? = null
    val items = requireNotNull(Json.parseToJsonElement(json) as? JsonArray)
    for (item in items) {
        val entry = item as? JsonObject ?: continue
        if (entry.field("draft")?.booleanOrNull != false) continue
        val tag = entry.field("tag_name")?.contentOrNull ?: continue
        val candidate = version(tag) ?: continue
        if (candidate <= newest) continue
        if (!previews && (candidate.stage != 3 || entry.field("prerelease")?.booleanOrNull != false)) continue
        val filename = "sylora-$tag-android-release.apk"
        val assets = entry["assets"] as? JsonArray ?: continue
        val apk = assets.singleOrNull { (it as? JsonObject)?.field("name")?.contentOrNull == filename } as? JsonObject ?: continue
        val size = apk.field("size")?.longOrNull ?: continue
        if (size !in 1L..256L * 1024 * 1024) continue
        val hash = digestPattern.matchEntire(apk.field("digest")?.contentOrNull.orEmpty())?.groupValues?.get(1) ?: continue
        selected = AppRelease(tag, entry.field("body")?.contentOrNull.orEmpty().trim().take(3000), size, hash)
        newest = candidate
    }
    return selected
}

internal data class ApkIdentity(
    val packageName: String,
    val versionName: String?,
    val code: Long,
    val signers: Set<String>,
    val minSdk: Int,
    val debuggable: Boolean
)

internal fun compatibleUpdate(current: ApkIdentity, next: ApkIdentity, tag: String, sdk: Int): Boolean =
    next.packageName == current.packageName && next.packageName == "com.companion.cc" &&
        !next.debuggable && next.minSdk <= sdk && tag == "v${next.versionName}" && next.code > current.code &&
        current.signers.isNotEmpty() && next.signers == current.signers
