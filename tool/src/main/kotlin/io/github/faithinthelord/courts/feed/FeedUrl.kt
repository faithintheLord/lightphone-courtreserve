package io.github.faithinthelord.courts.feed

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

@JvmInline
value class FeedUrl private constructor(val value: String) {
    val host: String get() = URI(value).host.lowercase(Locale.ROOT)

    companion object {
        fun parse(raw: String): FeedUrlResult {
            val text = raw.trim()
            if (text.isEmpty()) return FeedUrlResult.Invalid(FeedUrlProblem.Blank)
            val uri = try {
                URI(text)
            } catch (_: URISyntaxException) {
                return FeedUrlResult.Invalid(FeedUrlProblem.NotAUrl)
            }
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host?.lowercase(Locale.ROOT)
            return when {
                scheme == null || host == null -> FeedUrlResult.Invalid(FeedUrlProblem.NotAUrl)
                scheme != "https" && scheme != "webcal" -> FeedUrlResult.Invalid(FeedUrlProblem.NotHttps)
                host != "courtreserve.com" && !host.endsWith(".courtreserve.com") ->
                    FeedUrlResult.Invalid(FeedUrlProblem.NotCourtReserve)
                else -> FeedUrlResult.Valid(FeedUrl("https:" + uri.rawSchemeSpecificPart))
            }
        }
    }
}

sealed interface FeedUrlResult {
    data class Valid(val url: FeedUrl) : FeedUrlResult
    data class Invalid(val problem: FeedUrlProblem) : FeedUrlResult
}

/** Why a calendar link was not saved. Each case carries the one line the user sees. */
sealed interface LinkProblem {
    val message: String
}

enum class FeedUrlProblem(override val message: String) : LinkProblem {
    Blank(PASTE_FULL_LINK),
    NotAUrl(PASTE_FULL_LINK),
    NotHttps(PASTE_FULL_LINK),
    NotCourtReserve("That isn't a CourtReserve link."),
}

private const val PASTE_FULL_LINK = "Paste the full link. It starts with https://."
