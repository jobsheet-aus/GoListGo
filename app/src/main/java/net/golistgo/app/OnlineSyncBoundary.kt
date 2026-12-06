package net.golistgo.app

import kotlinx.coroutines.sync.Mutex

/**
 * Serialises remote snapshot retrieval and durable mutation
 * acknowledgement across repository and Activity instances.
 *
 * Callers must not acquire this mutex recursively.
 * Local Room mutations remain independently transactional.
 */
internal object OnlineSyncBoundary {
    val mutex = Mutex()
}
