package io.awgroute.domain

/** No profile identifiers or credentials cross JNI. Order is stable per session. */
internal fun List<PeerStats>.probeMask(): Long = foldIndexed(0L) { i, mask, peer ->
    if (peer.handshake > 0 || peer.sent > 0 || peer.received > 0) mask or (1L shl i) else mask
}

internal fun List<PeerStats>.progressSince(previous: List<PeerStats>) =
    size == previous.size && indices.any { this[it].advancedSince(previous[it]) }

internal class TunnelHealthMonitor {
    private val peers = mutableListOf<PeerActivity>()
    var unanswered: Boolean = false
        private set

    fun observe(stats: List<PeerStats>, now: Long): Contact {
        if (stats.size != peers.size) {
            peers.clear()
            repeat(stats.size) { peers.add(PeerActivity()) }
        }
        val contacts = stats.mapIndexed { i, sample -> peers[i].observe(sample, now) }
        val healthy = peers.indices.any { contacts[it] == Contact.RECENT && !peers[it].unanswered }
        val stale = peers.any { it.unanswered }
        unanswered = stale && !healthy
        return when {
            healthy && stale -> Contact.PARTIAL
            healthy -> Contact.RECENT
            Contact.QUIET in contacts -> Contact.QUIET
            else -> Contact.WAITING
        }
    }
}

/** Quiet peers are normal on demand-driven tunnels. Silence alone must not trigger restarts. */
internal class PeerActivity {
    private var last = PeerStats(0, 0)
    private var lastContact: Long? = null
    private var sendingSince: Long? = null
    private var lastSentAt: Long? = null
    var unanswered = false
        private set

    fun observe(stats: PeerStats, now: Long): Contact {
        // Require continuing outgoing traffic. Silent, on-demand profiles may
        // legitimately go for hours without a handshake.
        unanswered = false
        if (stats.advancedSince(last)) {
            lastContact = now
            sendingSince = null
        } else if (stats.sent > last.sent) {
            val continuing = lastSentAt?.let { now - it <= 45_000L } == true
            val since = sendingSince?.takeIf { continuing } ?: now
            lastSentAt = now
            sendingSince = since
            unanswered = now - since >= 90_000L
        } else if (stats.sent < last.sent) {
            sendingSince = null
        }
        last = stats
        val receivedAt = lastContact ?: return Contact.WAITING
        return if (now - receivedAt < 180_000L) Contact.RECENT else Contact.QUIET
    }
}
