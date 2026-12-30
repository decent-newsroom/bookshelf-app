package eu.decentnewsroom.bookshelf.ui.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.bookshelf.PersonalLabelStore
import eu.decentnewsroom.bookshelf.data.connectivity.ValidatedInternetConnectivity
import eu.decentnewsroom.bookshelf.data.labels.LabelEventDraft
import eu.decentnewsroom.bookshelf.data.labels.LabelEventFactory
import eu.decentnewsroom.bookshelf.data.labels.LabelOutbox
import eu.decentnewsroom.bookshelf.data.labels.LabelOutboxDispatcher
import eu.decentnewsroom.bookshelf.data.labels.LabelPublicationCoordinator
import eu.decentnewsroom.bookshelf.data.labels.LabelPublicationWaitException
import eu.decentnewsroom.bookshelf.data.labels.importedLabelAssignment
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.nostr.PersonalLabelHistory
import eu.decentnewsroom.bookshelf.data.reading.ReadingOwner
import eu.decentnewsroom.bookshelf.data.reading.ReadingStateRepository
import eu.decentnewsroom.bookshelf.domain.BookSummary
import eu.decentnewsroom.bookshelf.ui.PendingLabelSignRequest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Account changes and import recovery precede publication, even without an open library screen. */
internal class LabelViewModel(
    private val signer: StateFlow<NostrSignerSession?>,
    private val readyOwner: StateFlow<ReadingOwner>,
    private val personalLabels: PersonalLabelStore,
    private val labelOutbox: LabelOutbox,
    private val labelDispatcher: LabelOutboxDispatcher,
    private val fetchHistory: suspend (String) -> PersonalLabelHistory,
    private val readingState: ReadingStateRepository,
    private val connectivity: ValidatedInternetConnectivity,
    private val onMessage: (String) -> Unit,
) : ViewModel() {
    val labels = personalLabels.state
    private val pending = MutableStateFlow<PendingLabelSignRequest?>(null)
    val signRequest = pending.asStateFlow()
    private val coordinator = LabelPublicationCoordinator(labelOutbox)
    private var labelPreparationJob: Job? = null
    private var labelDeliveryJob: Job? = null
    private var labelForeground = false
    private var labelImportJob: Job? = null
    private var labelImporting = false
    private var labelImportGeneration = 0L
    private var labelRecoveryOwner: String? = null

    init {
        viewModelScope.launch {
            combine(signer, readyOwner, connectivity.online) { session, owner, online ->
                Triple(session, owner, online)
            }.collect { (session, owner, online) ->
                labelImportGeneration++
                labelImportJob?.cancel()
                labelImportJob = null
                labelImporting = false
                labelRecoveryOwner = null
                labelDeliveryJob?.cancel()
                labelPreparationJob?.cancel()
                labelPreparationJob = null
                if (pending.value?.session != session || !owner.matches(session)) pending.value = null
                if (session != null && owner.matches(session) && session == signer.value && online == connectivity.isOnline) {
                    refreshPersonalLabels()
                }
            }
        }
        viewModelScope.launch {
            combine(labels, readingState.state.map { it.preferences.publishLabels }.distinctUntilChanged()) { state, enabled ->
                state to enabled
            }.collect { (state, enabled) ->
                if (!enabled) {
                    labelDeliveryJob?.cancel()
                    labelPreparationJob?.cancel()
                    pending.value = null
                } else if (state.owner == signer.value?.pubkey?.lowercase()) {
                    onPersonalLabelsChanged()
                }
            }
        }
        viewModelScope.launch {
            labelOutbox.changes.collect { requestLabelPublication() }
        }
        viewModelScope.launch {
            while (isActive) {
                retryLabelDelivery()
                delay(30_000)
            }
        }
    }

    fun setForeground(active: Boolean) {
        labelForeground = active
        if (active) requestLabelPublication()
    }

    suspend fun saveLabels(book: BookSummary, labels: Collection<String>, owner: String) {
        check((signer.value?.pubkey?.lowercase() ?: "guest") == owner) { "Account changed while editing labels." }
        personalLabels.setLabels(book.coordinate, labels, owner)
    }

    fun refreshPersonalLabels() {
        val session = signer.value ?: return
        val owner = session.pubkey.lowercase()
        val labels = personalLabels.state.value
        if (!readyOwner.value.matches(session) || labels.owner != owner || labels.error != null || labelImportJob?.isActive == true) return
        val startedRevision = labels.revision
        val generation = ++labelImportGeneration
        labelImporting = true
        labelDeliveryJob?.cancel()
        labelDeliveryJob = null
        labelPreparationJob?.cancel()
        labelPreparationJob = null
        pending.value = null
        labelImportJob = viewModelScope.launch {
            try {
                val stored = labelOutbox.entries().filter { it.event.pubkey == owner }
                val cached = stored.filter { it.imported }.map { it.event }
                if (cached.isNotEmpty() || personalLabels.state.value.importPending) {
                    personalLabels.mergeRemoteEvents(owner, cached, startedRevision, stored.filterNot { it.imported }.map { it.event })
                }
                if (!connectivity.isOnline || signer.value != session || personalLabels.state.value.owner != owner) return@launch
                val history = fetchHistory(owner)
                if (!connectivity.isOnline || signer.value != session || personalLabels.state.value.owner != owner) return@launch
                readingState.importReadEvents(owner, history.events.map { it.event }.distinctBy { it.id })
                if (!connectivity.isOnline || signer.value != session || personalLabels.state.value.owner != owner) return@launch
                val supported = history.events.filter { item ->
                    val event = item.event
                    if (event.kind == 1985) importedLabelAssignment(event) != null
                    else event.kind == 5 && event.tags.any { tag -> tag.firstOrNull() == "e" && tag.getOrNull(1)?.matches(Regex("^[a-f0-9]{64}$")) == true }
                }
                val grouped = supported.groupBy { it.event.id }.values.map { group ->
                    group.first().event to group.map { it.relayUrl }.toSet()
                }
                val localEvents = labelOutbox.entries().filterNot { it.imported }.map { it.event }
                personalLabels.beginRemoteImport(owner)
                labelOutbox.recordImported(owner, grouped)
                if (signer.value != session || personalLabels.state.value.owner != owner) return@launch
                personalLabels.mergeRemoteEvents(owner, grouped.map { it.first }, startedRevision, localEvents)
                if (history.failedRelays.isNotEmpty()) onMessage("Some relays could not refresh personal labels; saved labels were kept.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onMessage("Could not refresh personal labels. Saved labels were kept.")
            } finally {
                if (generation == labelImportGeneration) {
                    labelImporting = false
                    labelRecoveryOwner = owner
                }
                if (generation == labelImportGeneration && signer.value == session) {
                    retryLabelDelivery()
                    requestLabelPublication()
                }
            }
        }
    }

    private fun retryLabelDelivery(force: Boolean = false) {
        val session = signer.value ?: return
        if (!canPublishLabels(session) || labelDeliveryJob?.isActive == true) return
        labelDeliveryJob = viewModelScope.launch {
            try {
                labelDispatcher.syncPending(session.pubkey.lowercase(), force)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Durable entries remain queued for retry.
            }
        }
    }

    private fun canPublishLabels(session: NostrSignerSession): Boolean =
        readyOwner.value.matches(session) && signer.value == session &&
            !labelImporting && labelRecoveryOwner == session.pubkey.lowercase() &&
            personalLabels.state.value.allowsPublication(
                session.pubkey, readingState.activeAccountPubkey, readingState.state.value.preferences.publishLabels,
            )

    fun onPersonalLabelsChanged() {
        labelDeliveryJob?.cancel()
        labelDeliveryJob = null
        retryLabelDelivery(force = true)
        requestLabelPublication()
    }

    fun requestLabelPublication() {
        if (!labelForeground) return
        if (labelPreparationJob?.isActive == true || pending.value != null) return
        val session = signer.value ?: return
        if (!canPublishLabels(session)) return
        labelPreparationJob = viewModelScope.launch {
            try {
                var draft: LabelEventDraft? = null
                var draftRevision = 0L
                while (draft == null) {
                    val labels = personalLabels.state.value
                    if (labels.error != null || !canPublishLabels(session)) return@launch
                    try {
                        draft = coordinator.nextDraft(session.pubkey, true, labels.labelsByBook, removedRemoteIds = labels.removedRemoteIds) ?: return@launch
                        draftRevision = labels.revision
                    } catch (wait: LabelPublicationWaitException) {
                        delay((wait.retryAtSeconds * 1_000L - System.currentTimeMillis()).coerceAtLeast(1L))
                    }
                }
                if (!labelForeground || !canPublishLabels(session)) return@launch
                val readyDraft = requireNotNull(draft)
                pending.value = PendingLabelSignRequest(
                    UUID.randomUUID().toString(), session,
                    LabelEventFactory.unsignedJson(readyDraft), readyDraft, draftRevision,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                onMessage(failure.message ?: "Could not prepare label publication.")
            }
        }
    }

    fun completeLabelSignature(requestId: String?, signedEventJson: String) {
        val request = pending.value ?: return
        if (request.id != requestId) return
        pending.value = null
        viewModelScope.launch {
            try {
                if (!canPublishLabels(request.session)) return@launch
                val event = LabelEventFactory.decodeSigned(signedEventJson, request.draft)
                if (!canPublishLabels(request.session)) return@launch
                val latestLabels = personalLabels.state.value
                val latest = coordinator
                    .nextDraft(request.session.pubkey, true, latestLabels.labelsByBook, request.draft.createdAt, latestLabels.removedRemoteIds)
                if (!canPublishLabels(request.session)) return@launch
                if (latest == null || latest.kind != request.draft.kind || latest.tags != request.draft.tags) {
                    requestLabelPublication()
                    return@launch
                }
                labelOutbox.enqueue(event)
                personalLabels.markPublished(event, request.session.pubkey.lowercase(), request.labelRevision)
                retryLabelDelivery(force = true)
                requestLabelPublication()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                onMessage(failure.message ?: "Could not queue label publication.")
            }
        }
    }

    fun failPendingLabelSignature(requestId: String?, message: String) {
        if (pending.value?.id != requestId) return
        pending.value = null
        onMessage(message)
    }

}
