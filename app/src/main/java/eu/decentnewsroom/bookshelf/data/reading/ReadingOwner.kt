package eu.decentnewsroom.bookshelf.data.reading

import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow

/** A ready guest is distinct from an account change still in progress. */
internal sealed interface ReadingOwner {
    data object Switching : ReadingOwner
    data class Ready(val session: NostrSignerSession?) : ReadingOwner

    val pubkey: String? get() = (this as? Ready)?.session?.pubkey

    fun matches(signer: NostrSignerSession?): Boolean = this is Ready && session == signer

    fun visibleState(signer: NostrSignerSession?, reading: ReadingState): ReadingState =
        if (matches(signer)) reading else ReadingState()
}

/** Serialize store changes. A superseded signer must never become ready after a slow disk read. */
internal fun readingOwners(
    sessions: StateFlow<NostrSignerSession?>,
    switchReading: suspend (NostrSignerSession?) -> Unit,
    switchLabels: suspend (String?) -> Unit,
): Flow<ReadingOwner> = flow {
    sessions.collect { session ->
        emit(ReadingOwner.Switching)
        switchReading(session)
        if (sessions.value != session) return@collect
        switchLabels(session?.pubkey)
        if (sessions.value == session) emit(ReadingOwner.Ready(session))
    }
}
