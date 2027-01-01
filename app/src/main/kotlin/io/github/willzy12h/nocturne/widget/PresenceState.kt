package io.github.willzy12h.nocturne.widget

/**
 * Only the selected widget association is eligible. Before this journal existed the only companion
 * request in Nocturne was for the selected widget. Adopt that one without starting observation.
 * Never start a new observation unless that association was explicitly granted or paused by us.
 */
internal data class PresenceState(val watching: Set<Int> = emptySet(), val paused: Set<Int> = emptySet()) {
    fun reconcile(
        owned: Set<Int>, selected: Int?, placed: Boolean, approved: Int? = null,
        change: (id: Int, enable: Boolean) -> Boolean,
    ): PresenceState {
        val active = watching.intersect(owned).toMutableSet()
        val sleeping = paused.intersect(owned).toMutableSet()
        val target = selected?.takeIf { it in owned }
        // Android can expose a new association to a placement refresh before delivering the
        // approval callback. An inferred legacy watch must not swallow that explicit grant.
        if (approved != null && approved in owned) {
            if (placed && approved == target) active.remove(approved)
            if (approved !in active) sleeping.add(approved)
        }
        if (target != null && target !in sleeping) active.add(target)
        val wanted = target.takeIf { placed }
        for (id in active.toList()) {
            if (id != wanted && change(id, false)) {
                active.remove(id)
                sleeping.add(id)
            }
        }
        if (wanted != null && wanted in sleeping && change(wanted, true)) {
            sleeping.remove(wanted)
            active.add(wanted)
        }
        return PresenceState(active, sleeping)
    }
}
