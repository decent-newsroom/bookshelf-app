package eu.decentnewsroom.bookshelf.ui

import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight

data class HighlightComposerState(
    val highlight: ReaderHighlight,
    val comment: String = "",
    val isPublishing: Boolean = false,
    val error: String? = null,
    val requiresSignIn: Boolean = false,
)
