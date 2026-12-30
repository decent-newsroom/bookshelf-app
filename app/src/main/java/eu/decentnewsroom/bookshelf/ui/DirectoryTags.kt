package eu.decentnewsroom.bookshelf.ui

import eu.decentnewsroom.bookshelf.data.bookshelf.BookshelfDirectoryRules

/** Compares user-editable tags while allowing required publish-only metadata. */
internal fun hasExpectedEditableDirectoryTags(
    signedTags: List<List<String>>,
    expectedPublishedTags: List<List<String>>,
): Boolean =
    BookshelfDirectoryRules.normalizeEditableTags(signedTags) ==
        BookshelfDirectoryRules.normalizeEditableTags(expectedPublishedTags)
