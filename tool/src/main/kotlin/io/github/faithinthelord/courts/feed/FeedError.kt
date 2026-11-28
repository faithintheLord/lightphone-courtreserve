package io.github.faithinthelord.courts.feed

sealed interface FeedError : LinkProblem {
    data object Unreachable : FeedError {
        override val message = "Couldn't reach CourtReserve. Check your connection."
    }

    data object NotFound : FeedError {
        override val message = "CourtReserve didn't recognize that link. Copy it again from Calendar Feed."
    }

    data class Http(val code: Int) : FeedError {
        override val message get() = "CourtReserve returned an error (HTTP $code)."
    }

    data object NotACalendar : FeedError {
        override val message = "That link didn't return a calendar. Copy it again from Calendar Feed."
    }

    data object TooLarge : FeedError {
        override val message = "That calendar is too large to load."
    }
}
