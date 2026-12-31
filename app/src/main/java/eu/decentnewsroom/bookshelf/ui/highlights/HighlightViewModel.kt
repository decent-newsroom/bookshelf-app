package eu.decentnewsroom.bookshelf.ui.highlights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.epub.EpubPrivateHighlight
import eu.decentnewsroom.bookshelf.data.epub.EpubReadingStore
import eu.decentnewsroom.bookshelf.data.highlights.HighlightAnchors
import eu.decentnewsroom.bookshelf.data.highlights.HighlightEventFactory
import eu.decentnewsroom.bookshelf.data.highlights.HighlightOutbox
import eu.decentnewsroom.bookshelf.data.highlights.HighlightOutboxDispatcher
import eu.decentnewsroom.bookshelf.data.highlights.HighlightStore
import eu.decentnewsroom.bookshelf.data.highlights.ReaderHighlight
import eu.decentnewsroom.bookshelf.data.nostr.NostrEventVerifier
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.rendering.isReaderTextBoundary
import eu.decentnewsroom.bookshelf.domain.BookChapter
import eu.decentnewsroom.bookshelf.domain.BookDetail
import eu.decentnewsroom.bookshelf.ui.HighlightComposerState
import eu.decentnewsroom.bookshelf.ui.PendingHighlightSignRequest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class HighlightUiState(
    val highlights: List<ReaderHighlight> = emptyList(),
    val epubRevision: Long = 0,
    val highlightComposer: HighlightComposerState? = null,
    val pendingHighlightSignRequest: PendingHighlightSignRequest? = null,
    val highlightDelivery: Map<String, String> = emptyMap(),
    val signerSession: NostrSignerSession? = null,
)

internal class HighlightViewModel(
    private val highlightStore: HighlightStore,
    private val epubStore: EpubReadingStore,
    private val highlightOutbox: HighlightOutbox,
    private val highlightDispatcher: HighlightOutboxDispatcher,
    private val signer: StateFlow<NostrSignerSession?>,
    private val online: StateFlow<Boolean>,
    private val onMessage: (String) -> Unit,
) : ViewModel() {
    private val _uiState = MutableStateFlow(HighlightUiState(signerSession = signer.value))
    val uiState: StateFlow<HighlightUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            signer.collect { session ->
                _uiState.update {
                    it.copy(
                        signerSession = session,
                        pendingHighlightSignRequest = it.pendingHighlightSignRequest?.takeIf { request -> request.session == session },
                        highlightComposer = it.highlightComposer?.let { composer ->
                            if (composer.isPublishing && it.signerSession != session)
                                composer.copy(isPublishing = false, requiresSignIn = session == null, error = "Account changed. Publish again with the selected account.")
                            else composer.copy(requiresSignIn = session == null)
                        },
                    )
                }
            }
        }
        viewModelScope.launch { online.collect { deliverPendingHighlights(force = true) } }
        viewModelScope.launch { highlightOutbox.changes.collect { refreshHighlights() } }
        viewModelScope.launch {
            refreshHighlights()
            while (isActive) {
                deliverPendingHighlights(force = false)
                delay(30_000)
            }
        }
    }

    fun saveHighlight(book: BookDetail, chapter: BookChapter, text: String, start: Int, end: Int) {
        if (book.chapters.none { it.reference.coordinate == chapter.reference.coordinate && it.id == chapter.id }) return
        viewModelScope.launch {
            try {
                require(end > start && text.isReaderTextBoundary(start) && text.isReaderTextBoundary(end)) { "Select text within this chapter." }
                val quote = text.substring(start, end)
                require(quote.isNotBlank() && quote.length <= 16_384) { "Select a passage of up to 16,384 characters." }
                val chapterEvent = chapter.sourceEvent?.takeIf { event ->
                    runCatching { NostrEventVerifier.requireVerified(event) }.isSuccess
                }
                val existing = highlightStore.all().firstOrNull {
                    it.bookCoordinate == book.summary.coordinate && it.chapterCoordinate == chapter.reference.coordinate &&
                        it.chapterEvent?.id == chapterEvent?.id &&
                        it.startOffset == start && it.endOffset == end && it.quote == quote
                }
                if (existing == null) {
                    highlightStore.save(ReaderHighlight(
                        id = UUID.randomUUID().toString(),
                        bookCoordinate = book.summary.coordinate,
                        chapterCoordinate = chapter.reference.coordinate,
                        chapterTitle = chapter.title,
                        chapterEvent = chapterEvent,
                        quote = quote,
                        context = HighlightAnchors.context(text, start, end),
                        startOffset = start,
                        endOffset = end,
                        prefix = HighlightAnchors.prefix(text, start),
                        suffix = HighlightAnchors.suffix(text, end),
                        createdAtMillis = System.currentTimeMillis(),
                        displayedTextHash = HighlightAnchors.textHash(text),
                    ))
                }
                refreshHighlights()
                onMessage(if (existing == null) "Highlight saved privately." else "This passage is already highlighted.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                onMessage(failure.message ?: "Could not save highlight.")
            }
        }
    }

    fun showHighlightComposer(highlight: ReaderHighlight) {
        val state = _uiState.value
        if (state.pendingHighlightSignRequest != null || state.highlightComposer?.isPublishing == true ||
            highlight.publishedEventId != null || highlight.id in state.highlightDelivery ||
            (highlight.chapterEvent == null && highlight.epubSource == null)
        ) return
        _uiState.update { it.copy(highlightComposer = HighlightComposerState(
            highlight = highlight, comment = highlight.comment, requiresSignIn = it.signerSession == null,
        )) }
    }

    /** Recheck the original local record, including its import generation, after every signer round trip. */
    private suspend fun privateRecord(highlight: ReaderHighlight): ReaderHighlight {
        require(highlightOutbox.entries().none { it.localHighlightId == highlight.id }) {
            "This highlight is already published or queued. Use Retry for pending delivery."
        }
        val source = highlight.epubSource
        val stored = if (source != null) {
            val record = epubStore.highlights(source.bookId, source.generation).requireRecord(highlight)
            highlight.copy(comment = record.comment, publishedEventId = record.publishedEventId)
        } else {
            highlightStore.all().firstOrNull { it.id == highlight.id }
                ?: error("This highlight is no longer available.")
        }
        require(stored.publishedEventId == null) { "This highlight was already published." }
        return stored
    }

    private suspend fun editEpub(
        highlight: ReaderHighlight,
        edit: (EpubPrivateHighlight) -> EpubPrivateHighlight?,
    ) {
        val source = requireNotNull(highlight.epubSource)
        epubStore.updateHighlights(source.bookId, source.generation) { saved ->
            val record = saved.requireRecord(highlight)
            check(record.publishedEventId == null) { "This highlight was already published." }
            saved.mapNotNull { if (it.id == record.id) edit(it) else it }
        } ?: error("This EPUB is no longer in My Books.")
        _uiState.update { it.copy(epubRevision = it.epubRevision + 1) }
    }

    fun deletePrivateHighlight(highlight: ReaderHighlight) {
        if (_uiState.value.highlightComposer?.highlight?.id == highlight.id) return
        viewModelScope.launch {
            try {
                val stored = privateRecord(highlight)
                if (stored.epubSource != null) {
                    editEpub(stored) { null }
                } else {
                    if (!highlightStore.remove(stored.id)) return@launch
                    refreshHighlights()
                }
                onMessage("Private highlight deleted.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                onMessage(failure.message ?: "Could not delete highlight.")
            }
        }
    }

    fun updateHighlightComment(comment: String) {
        _uiState.update { state -> state.copy(highlightComposer = state.highlightComposer?.let {
            if (it.isPublishing) it else it.copy(comment = comment.take(4_096), error = null)
        }) }
    }

    fun dismissHighlightComposer() {
        if (_uiState.value.highlightComposer?.isPublishing == true) return
        _uiState.update { it.copy(highlightComposer = null) }
    }

    fun submitHighlight() {
        val state = _uiState.value
        val composer = state.highlightComposer ?: return
        if (composer.isPublishing || state.pendingHighlightSignRequest != null) return
        val session = state.signerSession
        if (session == null) {
            _uiState.update { it.copy(highlightComposer = composer.copy(requiresSignIn = true, error = "Log in with an Android signer before publishing.")) }
            return
        }
        val submitting = composer.copy(isPublishing = true, error = null)
        _uiState.update { it.copy(highlightComposer = submitting) }
        viewModelScope.launch {
            try {
                require(composer.comment.toByteArray(Charsets.UTF_8).size <= NostrEventVerifier.MAX_TAG_ELEMENT_LENGTH) {
                    "The comment is too long. Use at most 4,096 UTF-8 bytes."
                }
                val stored = privateRecord(composer.highlight)
                if (signer.value != session || _uiState.value.highlightComposer !== submitting) return@launch
                val context = stored.context.takeIf { it.toByteArray(Charsets.UTF_8).size <= NostrEventVerifier.MAX_TAG_ELEMENT_LENGTH }
                val draft = if (stored.epubSource != null) {
                    HighlightEventFactory.createEpub(session.pubkey, stored.epubSource, stored.quote, context, composer.comment)
                } else {
                    HighlightEventFactory.create(
                        pubkey = session.pubkey,
                        bookCoordinate = stored.bookCoordinate,
                        chapter = requireNotNull(stored.chapterEvent) { "The original signed chapter is unavailable." },
                        quote = stored.quote, context = context, comment = composer.comment,
                    )
                }
                val unsigned = HighlightEventFactory.unsignedJson(draft)
                // Keep comments private in the original store, including when signing is cancelled.
                if (stored.epubSource != null) editEpub(stored) { it.copy(comment = composer.comment) }
                else highlightStore.save(stored.copy(comment = composer.comment))
                if (signer.value != session || _uiState.value.highlightComposer !== submitting) return@launch
                _uiState.update { it.copy(
                    pendingHighlightSignRequest = PendingHighlightSignRequest(
                        id = UUID.randomUUID().toString(), session = session,
                        unsignedEventJson = unsigned,
                        draft = draft, highlightId = stored.id,
                    ),
                ) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (_uiState.value.highlightComposer === submitting) {
                    _uiState.update { it.copy(highlightComposer = submitting.copy(isPublishing = false, error = failure.message ?: "Could not prepare highlight.")) }
                }
            }
        }
    }

    fun completeHighlightSignature(requestId: String?, signedEventJson: String) {
        val request = _uiState.value.pendingHighlightSignRequest ?: return
        if (request.id != requestId || signer.value != request.session) return
        val submitting = _uiState.value.highlightComposer?.takeIf {
            it.isPublishing && it.highlight.id == request.highlightId
        } ?: return
        // Consume this result synchronously: duplicate Activity callbacks cannot enqueue another operation.
        _uiState.update { it.copy(pendingHighlightSignRequest = null) }
        viewModelScope.launch {
            try {
                val event = HighlightEventFactory.decodeSigned(signedEventJson, request.draft)
                val stored = privateRecord(submitting.highlight)
                if (signer.value != request.session || _uiState.value.highlightComposer !== submitting) return@launch
                if (stored.epubSource != null) {
                    highlightOutbox.enqueueEpub(event, stored.id)
                    // Once queued, delivery survives removing the import or failing to write the local marker.
                    try {
                        editEpub(stored) { it.copy(publishedEventId = event.id) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // The outbox link also protects this record after a crash between writes.
                    }
                } else {
                    val chapter = requireNotNull(stored.chapterEvent) { "The original signed chapter is unavailable." }
                    highlightOutbox.enqueue(event, chapter, stored.id)
                }
                refreshHighlights()
                if (signer.value == request.session && _uiState.value.highlightComposer === submitting) {
                    _uiState.update { it.copy(highlightComposer = null) }
                    onMessage("Highlight queued for publishing.")
                }
                deliverPendingHighlights(force = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (_uiState.value.highlightComposer === submitting) {
                    _uiState.update { it.copy(highlightComposer = submitting.copy(isPublishing = false, error = failure.message ?: "Could not save signed highlight.")) }
                }
            }
        }
    }

    fun failPendingHighlightSignature(requestId: String, message: String) {
        _uiState.update {
            if (it.pendingHighlightSignRequest?.id != requestId) it else it.copy(
                pendingHighlightSignRequest = null,
                highlightComposer = it.highlightComposer?.copy(isPublishing = false, error = message),
            )
        }
    }

    private suspend fun deliverPendingHighlights(force: Boolean) {
        try {
            highlightDispatcher.syncPending(force)
            refreshHighlights()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onMessage(failure.message ?: "Could not sync pending highlights.")
        }
    }

    private suspend fun refreshHighlights() {
        try {
            val entries = highlightOutbox.entries()
            // Delivery is keyed by local UUID, independent of the two private stores.
            _uiState.update { state ->
                state.copy(highlightDelivery = entries.associate { it.localHighlightId to it.deliveryLabel })
            }
            val saved = highlightStore.all()
            for (entry in entries) {
                if (entry.chapterEvent == null) continue
                val local = saved.firstOrNull { it.id == entry.localHighlightId } ?: continue
                if (local.publishedEventId != entry.event.id) {
                    val comment = entry.event.tags.firstOrNull { it.firstOrNull() == "comment" }?.getOrNull(1).orEmpty()
                    highlightStore.markPublished(local.id, entry.event.id, comment)
                }
            }
            val refreshed = highlightStore.all()
            _uiState.update { it.copy(highlights = refreshed) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onMessage(failure.message ?: "Could not load highlights.")
        }
    }

}

internal fun List<EpubPrivateHighlight>.requireRecord(highlight: ReaderHighlight): EpubPrivateHighlight =
    singleOrNull {
        it.id == highlight.id && it.quote == highlight.quote && it.context == highlight.context &&
            it.anchor.occurrenceKey == highlight.chapterCoordinate && it.anchor.textOffset == highlight.startOffset
    } ?: error("This EPUB highlight is no longer available.")
