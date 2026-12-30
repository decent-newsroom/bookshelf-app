package eu.decentnewsroom.bookshelf.data.mercury

import eu.decentnewsroom.bookshelf.domain.BookKinds
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.domain.OutlineResolution
import eu.decentnewsroom.bookshelf.domain.PublicationChildReference

/** Explicit broadcast always retrieves original events, independent of display snapshots. */
internal class SignedPublicationSource(
    private val references: PublicationReferenceResolver,
    private val mapper: PublicationMapper,
    private val loader: PublicationLoader,
) {
    /** Original signed root first, followed by signed descendants in publisher preorder. */
    suspend fun getBookBroadcastResult(book: BookSummary): MercuryBookRepository.BookBroadcastResult {
        val rootReference = PublicationChildReference(BookKinds.PUBLICATION_INDEX, book.coordinate,
            book.pubkey, book.identifier, book.relay, book.id)
        val index = references.fetchIndex(rootReference) ?: throw MercuryApiException("The signed book index is not available.")
        val signedRoot = mapper.mapIndexEvent(index) ?: throw MercuryApiException("The signed book index is invalid.")
        val (detail, indexes) = loader.loadForBroadcast(signedRoot)
        val events = buildList {
            add(index)
            detail.outline.forEach { node ->
                if (node.isDivision) indexes[node.reference.coordinate]?.let { add(it) }
                else node.chapterIndex?.let { detail.chapters.getOrNull(it)?.sourceEvent }?.let { add(it) }
            }
        }.distinctBy { it.id }
        val failures = detail.outline.count { it.resolution != OutlineResolution.RESOLVED } +
            (detail.summary.chapterRefs.size - detail.chapters.size).coerceAtLeast(0)
        return MercuryBookRepository.BookBroadcastResult(events,
            detail.summary.sectionStreamKnown && !detail.truncated && detail.missingChapterCount == 0, failures)
    }
}
