package eu.decentnewsroom.bookshelf.data.reader

internal sealed interface ReaderPublicationId {
    data class Nostr(val coordinate: String) : ReaderPublicationId
    data class LocalEpub(val sha256: String) : ReaderPublicationId
}
