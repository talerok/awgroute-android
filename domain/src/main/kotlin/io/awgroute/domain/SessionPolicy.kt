package io.awgroute.domain

/** A sticky restart must never silently connect a different profile. */
enum class Launch { USER, RESTORE, ALWAYS_ON, STOP, REVOKED }

fun Launch.shouldConnect(selectedId: String?, savedId: String?): Boolean = when (this) {
    Launch.USER, Launch.ALWAYS_ON -> selectedId != null
    Launch.RESTORE -> selectedId != null && selectedId == savedId
    Launch.STOP, Launch.REVOKED -> false
}

/** Android lockdown applies to applications. Enforce it inside the router too. */
fun Routing.lockedDown(): Routing {
    fun Decision.strict() = if (this == Decision.DIRECT) Decision.REJECT else this
    return copy(rules = rules.map { it.copy(decision = it.decision.strict()) }, fallback = fallback.strict())
}
