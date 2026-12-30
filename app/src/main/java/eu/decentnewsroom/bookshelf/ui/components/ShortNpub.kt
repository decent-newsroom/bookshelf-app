package eu.decentnewsroom.bookshelf.ui.components

import com.vitorpamplona.quartz.nip19Bech32.bech32.Bech32

internal fun shortNpub(pubkey: String): String {
    val npub = runCatching {
        require(pubkey.matches(Regex("[0-9a-fA-F]{64}")))
        val bytes = pubkey.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        Bech32.encodeBytes("npub", bytes, Bech32.Encoding.Bech32)
    }.getOrNull()
    return npub?.let { "${it.take(12)}…${it.takeLast(4)}" } ?: "${pubkey.take(12)}…"
}
