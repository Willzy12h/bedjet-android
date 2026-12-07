package io.github.willzy12h.nocturne.core.store

/** The filename sets understood by both the transaction writer and restart recovery. */
object RestoreJournalFiles {
    const val PROFILES = "profiles.json"
    const val SETTINGS = "settings.json"
    const val HISTORY = "history.json"
    const val SLOT_BACKUPS = "slot-backups.json"
    const val ACTIVE_NIGHT = "active-night.json"
    const val RUNTIME = "runtime.json"

    private val supported = setOf(
        setOf(PROFILES, SETTINGS, HISTORY, SLOT_BACKUPS),
        setOf(PROFILES, HISTORY),
        setOf(SETTINGS, ACTIVE_NIGHT, RUNTIME),
        setOf(PROFILES),
        setOf(PROFILES, SETTINGS),
    )

    fun supports(names: List<String>): Boolean {
        val unique = names.toSet()
        return names.size == unique.size && unique in supported
    }
}
