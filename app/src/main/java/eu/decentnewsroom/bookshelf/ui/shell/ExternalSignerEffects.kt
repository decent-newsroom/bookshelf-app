package eu.decentnewsroom.bookshelf.ui.shell

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import eu.decentnewsroom.bookshelf.data.nostr.AndroidExternalSigner
import eu.decentnewsroom.bookshelf.data.nostr.AndroidSignerResult
import eu.decentnewsroom.bookshelf.data.nostr.NostrSignerSession
import eu.decentnewsroom.bookshelf.data.nostr.PendingNostrAuthSignRequest
import eu.decentnewsroom.bookshelf.data.reading.ReadingEvents
import eu.decentnewsroom.bookshelf.data.reading.ReadingSignRequest
import eu.decentnewsroom.bookshelf.ui.PendingDirectorySignRequest
import eu.decentnewsroom.bookshelf.ui.PendingHighlightSignRequest
import eu.decentnewsroom.bookshelf.ui.PendingLabelSignRequest
import eu.decentnewsroom.bookshelf.ui.PendingRatingSignRequest

data class ExternalSignerActions(
    val signerAvailable: Boolean,
    val startLogin: () -> Unit,
)

internal data class SignerUiState(
    val signerSession: NostrSignerSession?,
    val error: String? = null,
    val pendingNostrAuthSignRequest: PendingNostrAuthSignRequest? = null,
    val pendingDirectorySignRequest: PendingDirectorySignRequest? = null,
    val pendingRatingSignRequest: PendingRatingSignRequest? = null,
    val pendingHighlightSignRequest: PendingHighlightSignRequest? = null,
    val pendingReadingSignRequest: ReadingSignRequest? = null,
    val pendingLabelSignRequest: PendingLabelSignRequest? = null,
    val canPublishLabels: Boolean = false,
)

internal data class SignerActions(
    val onLogin: (NostrSignerSession) -> Unit,
    val onSuccess: (ForegroundSignerRequest, String) -> Unit,
    val onFailure: (ForegroundSignerRequest, String) -> Unit,
)

internal enum class ForegroundSignerType { AUTH, DIRECTORY, RATING, HIGHLIGHT, READING, LABEL, LOGIN }

internal data class ForegroundSignerRequest(val type: ForegroundSignerType, val id: String) {
    val key: String get() = "${type.name}:$id"
}

private val loginRequest = ForegroundSignerRequest(ForegroundSignerType.LOGIN, "login")

/** Only the typed key is saveable. The owning feature retains the draft and verifies the response. */
internal class PendingSignature(
    val request: ForegroundSignerRequest,
    val session: NostrSignerSession,
    val unsignedEventJson: () -> String,
)

/** Foreground priority is fixed across features. Serialize reading drafts only when actually launched. */
internal fun SignerUiState.pendingSignatures(): List<PendingSignature> = buildList {
    fun enqueue(type: ForegroundSignerType, id: String, session: NostrSignerSession, payload: () -> String) {
        if (session == signerSession) add(PendingSignature(ForegroundSignerRequest(type, id), session, payload))
    }
    pendingNostrAuthSignRequest?.let { enqueue(ForegroundSignerType.AUTH, it.id, it.session) { it.unsignedEventJson } }
    pendingDirectorySignRequest?.let { enqueue(ForegroundSignerType.DIRECTORY, it.id, it.session) { it.unsignedEventJson } }
    pendingRatingSignRequest?.let { enqueue(ForegroundSignerType.RATING, it.id, it.session) { it.unsignedEventJson } }
    pendingHighlightSignRequest?.let { enqueue(ForegroundSignerType.HIGHLIGHT, it.id, it.session) { it.unsignedEventJson } }
    pendingReadingSignRequest?.let { enqueue(ForegroundSignerType.READING, it.id, it.session) { ReadingEvents.unsignedJson(it.draft) } }
    if (canPublishLabels) {
        pendingLabelSignRequest?.let { enqueue(ForegroundSignerType.LABEL, it.id, it.session) { it.unsignedEventJson } }
    }
}

/** An already returned request stays consumed until its asynchronous state handler clears it. */
internal fun nextForegroundSignerRequest(
    pending: List<ForegroundSignerRequest>,
    consumed: Set<String>,
    busyKey: String?,
): ForegroundSignerRequest? =
    if (busyKey != null) null else pending.firstOrNull { it.key !in consumed }

/** A late result must not fail or complete a replacement request, even after activity recreation. */
internal fun returnedSignerRequest(
    activeKey: String?,
    pending: List<PendingSignature>,
): ForegroundSignerRequest? =
    if (activeKey == loginRequest.key) loginRequest else pending.firstOrNull { it.request.key == activeKey }?.request

/** One activity-owned launcher serializes login and every foreground signing permission request. */
@Composable
internal fun rememberExternalSignerActions(
    state: SignerUiState,
    actions: SignerActions,
): ExternalSignerActions {
    val context = LocalContext.current
    val signerAvailable = remember(context) { AndroidExternalSigner.isInstalled(context) }
    val signatures = remember(state) { state.pendingSignatures() }
    val latestSignatures by rememberUpdatedState(signatures)
    val latestActions by rememberUpdatedState(actions)
    val latestError by rememberUpdatedState(state.error)
    var activeRequestKey by rememberSaveable { mutableStateOf<String?>(null) }
    var consumedRequestKeys by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var loginRequested by rememberSaveable { mutableStateOf(false) }
    var loginAwaitingPubkey by rememberSaveable { mutableStateOf<String?>(null) }
    var loginAwaitingPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var loginAwaitingError by rememberSaveable { mutableStateOf<String?>(null) }

    val signerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val request = returnedSignerRequest(activeRequestKey, latestSignatures)
        if (request == loginRequest) {
            when (val parsed = AndroidExternalSigner.parseLoginResult(result.resultCode, result.data)) {
                is AndroidSignerResult.Success -> {
                    // Wait for the new account before considering any queued requests from the old account.
                    loginAwaitingPubkey = parsed.value.pubkey
                    loginAwaitingPackage = parsed.value.packageName
                    loginAwaitingError = latestError
                    latestActions.onLogin(parsed.value)
                }
                is AndroidSignerResult.Failed -> latestActions.onFailure(loginRequest, parsed.message)
            }
        } else if (request != null) {
            val returnedId = result.data?.getStringExtra("id")
            if (returnedId != null && returnedId != request.id) {
                latestActions.onFailure(request, "Signer returned a different request ID.")
            } else when (val parsed = AndroidExternalSigner.parseSignEventResult(result.resultCode, result.data)) {
                is AndroidSignerResult.Success -> latestActions.onSuccess(request, parsed.value)
                is AndroidSignerResult.Failed -> latestActions.onFailure(request, parsed.message)
            }
        }
        activeRequestKey = null
    }

    val pending = signatures.map { it.request }
    LaunchedEffect(pending, activeRequestKey, loginRequested, loginAwaitingPubkey, loginAwaitingPackage, state.signerSession, state.error) {
        val pendingKeys = pending.map { it.key }.toSet()
        consumedRequestKeys = ArrayList(consumedRequestKeys.filter { it in pendingKeys || it == activeRequestKey })
        if (activeRequestKey != null) return@LaunchedEffect
        if (loginAwaitingPubkey != null) {
            val sessionChanged = state.signerSession?.pubkey == loginAwaitingPubkey && state.signerSession?.packageName == loginAwaitingPackage
            if (!sessionChanged && state.error == loginAwaitingError) return@LaunchedEffect
            loginAwaitingPubkey = null
            loginAwaitingPackage = null
            loginAwaitingError = null
        }
        val request = if (loginRequested) loginRequest
            else nextForegroundSignerRequest(pending, consumedRequestKeys.toSet(), activeRequestKey)
        if (request == null) return@LaunchedEffect
        activeRequestKey = request.key
        if (request == loginRequest) loginRequested = false
        else consumedRequestKeys = ArrayList(consumedRequestKeys + request.key)
        runCatching {
            val intent = if (request == loginRequest) AndroidExternalSigner.loginIntent() else {
                val signature = signatures.first { it.request == request }
                AndroidExternalSigner.signEventIntent(signature.session, signature.unsignedEventJson(), request.id)
            }
            signerLauncher.launch(intent)
        }.onFailure { failure ->
            latestActions.onFailure(request, failure.message ?: "Could not open Android signer.")
            activeRequestKey = null
        }
    }

    return ExternalSignerActions(
        signerAvailable = signerAvailable,
        startLogin = {
            if (!signerAvailable) latestActions.onFailure(loginRequest, "No Android Nostr signer found.")
            else if (activeRequestKey != loginRequest.key) {
                loginAwaitingPubkey = null
                loginAwaitingPackage = null
                loginAwaitingError = null
                loginRequested = true
            }
        },
    )
}
