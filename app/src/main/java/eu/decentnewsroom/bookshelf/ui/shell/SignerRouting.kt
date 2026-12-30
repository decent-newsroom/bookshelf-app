package eu.decentnewsroom.bookshelf.ui.shell

internal fun BookshelfHost.signerActions() = SignerActions(
    onLogin = account::completeExternalSignerLogin,
    onSuccess = { request, event ->
        when (request.type) {
            ForegroundSignerType.AUTH -> account.completeNostrAuthSignature(request.id, event)
            ForegroundSignerType.DIRECTORY -> account.completeDirectorySignature(request.id, event)
            ForegroundSignerType.RATING -> details.completeRatingSignature(request.id, event)
            ForegroundSignerType.HIGHLIGHT -> highlights.completeHighlightSignature(request.id, event)
            ForegroundSignerType.READING -> reading.completeReadingSignature(request.id, event)
            ForegroundSignerType.LABEL -> labels.completeLabelSignature(request.id, event)
            ForegroundSignerType.LOGIN -> Unit // Parsed sessions arrive through onLogin.
        }
    },
    onFailure = { request, reason ->
        when (request.type) {
            ForegroundSignerType.AUTH -> account.failPendingNostrAuthSignature(request.id, reason)
            ForegroundSignerType.DIRECTORY -> account.failPendingDirectorySignature(reason, request.id)
            ForegroundSignerType.RATING -> details.failPendingRatingSignature(request.id, reason)
            ForegroundSignerType.HIGHLIGHT -> highlights.failPendingHighlightSignature(request.id, reason)
            ForegroundSignerType.READING -> reading.failReadingSignature(request.id, reason)
            ForegroundSignerType.LABEL -> labels.failPendingLabelSignature(request.id, reason)
            ForegroundSignerType.LOGIN -> account.reportExternalSignerFailure(reason)
        }
    },
)
