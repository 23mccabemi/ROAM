package com.michael.roam.update

// What to do about a release. No Android types, covered by UpdateRulesTest.

internal const val REPO = "23mccabemi/ROAM"
internal const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
private const val DOWNLOADS = "https://github.com/$REPO/releases/download/"

internal class Asset(val name: String, val url: String, val size: Long)

internal class Release(val code: Long, val version: String, val notes: String, val apk: Asset, val sha: Asset)

/** "v2.0.57" is build 57. Null for any other kind of tag. */
internal fun codeOf(tag: String): Long? = Regex("v2\\.0\\.(\\d{1,9})").matchEntire(tag.trim())?.groupValues?.get(1)?.toLong()?.takeIf { it > 0 }

/** Null when the release isn't one this app can install. */
internal fun releaseOf(tag: String, body: String, assets: List<Asset>): Release? {
    val code = codeOf(tag) ?: return null
    // Only the repo's own downloads, so an edited release can't point the app somewhere else.
    fun find(name: String) = assets.find { it.name == name && it.url.startsWith(DOWNLOADS) }
    return Release(code, tag.trim().removePrefix("v"), tidyNotes(body), find("roam.apk") ?: return null, find("roam.apk.sha256") ?: return null)
}

private val Trailer = Regex("(?i)^(co-authored-by|signed-off-by|claude-session|generated with|🤖).*")

/** Release notes are commit messages: drop the machine lines and keep it short. */
internal fun tidyNotes(body: String): String {
    val text = body.lines().map { it.trim() }.filterNot { Trailer.matches(it) }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    if (text.length <= 700) return text
    return text.take(700).substringBeforeLast(' ').trimEnd() + "…"
}

/** The first word of a "sha256sum" file, or null when it isn't a hash. */
internal fun hashOf(file: String): String? = file.trim().split(Regex("\\s+")).first().lowercase().takeIf { it.matches(Regex("[0-9a-f]{64}")) }

internal enum class Step { UP_TO_DATE, READY, DOWNLOAD, OFFER }

/** [free]: a download costs nothing on this network. Without that, only a tap starts one. */
internal fun nextStep(latest: Long, installed: Long, ready: Long?, byHand: Boolean, free: Boolean): Step = when {
    latest <= installed -> Step.UP_TO_DATE
    ready != null && ready >= latest -> Step.READY
    byHand || free -> Step.DOWNLOAD
    else -> Step.OFFER
}

private const val HOUR = 3_600_000L

/** Worth checking without being asked. A clock that was set back counts as long ago. */
internal fun due(lastCheck: Long, now: Long, quietUntil: Long): Boolean =
    (now >= quietUntil || quietUntil - now > 24 * HOUR) && (now - lastCheck > 6 * HOUR || lastCheck > now)

internal fun problemFor(code: Int, resetSec: Long?, nowMs: Long): String = when {
    code == 404 -> "No version has been released yet."
    code == 403 || code == 429 -> {
        val min = resetSec?.let { (it * 1000 - nowMs + 59_999) / 60_000 }?.takeIf { it in 1..180 }
        "GitHub is busy. Try again " + (if (min == null) "in an hour." else if (min == 1L) "in a minute." else "in $min minutes.")
    }
    code >= 500 -> "GitHub isn't answering properly. Try again later."
    else -> "GitHub gave an answer ROAM doesn't understand ($code)."
}

/** Why a downloaded file must not be installed, or null when it's fine. */
internal fun rejectReason(
    hashOk: Boolean, name: String?, expectedName: String, code: Long, tagCode: Long, installed: Long, signers: Set<String>, mySigners: Set<String>,
): String? = when {
    !hashOk -> "The download was damaged, so it was deleted. Try again."
    name != expectedName || code != tagCode -> "The download isn't the version it claims to be, so it was deleted."
    code <= installed -> "The download isn't newer than this version, so it was deleted."
    signers.isEmpty() || signers != mySigners -> "The download wasn't signed with ROAM's key, so it was deleted."
    else -> null
}
