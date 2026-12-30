package eu.decentnewsroom.bookshelf.ui.reading

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.reading.ReadingOwner
import eu.decentnewsroom.bookshelf.data.reading.ReadingStateRepository
import eu.decentnewsroom.bookshelf.domain.BookSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Explicit account actions. Physical observations and advances belong to the reader. */
internal class ReadingActionsViewModel(
    private val repository: ReadingStateRepository,
    private val signer: StateFlow<NostrSignerSession?>,
    val owner: StateFlow<ReadingOwner>,
    private val onMessage: (String) -> Unit,
) : ViewModel() {
    val state = repository.state
    val signRequest = repository.signRequest

    fun isCurrent(session: NostrSignerSession?): Boolean =
        signer.value == session && owner.value.matches(session) && repository.activeAccountPubkey == session?.pubkey

    suspend fun resolveBook(coordinate: String): BookSummary? = repository.resolveBook(coordinate)

    fun setForeground(active: Boolean) = repository.setForeground(active)
    fun syncReading() = readingAction { repository.sync(manual = true) }
    fun completeReadingSignature(id: String, event: String) = readingAction { repository.completeSignature(id, event) }
    fun failReadingSignature(id: String, message: String) = readingAction { repository.failSignature(id, message) }

    private fun readingAction(action: suspend () -> Unit) {
        val session = signer.value
        viewModelScope.launch {
            try {
                check(isCurrent(session)) {
                    "Reading account is changing. Try again."
                }
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                onMessage(failure.message ?: "Could not save reading changes.")
            }
        }
    }
}
