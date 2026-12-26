package com.yawave.app.notifications

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface NotificationSeenStore {
    suspend fun load(uid: String): NotificationSeenState
    suspend fun save(uid: String, state: NotificationSeenState)
    suspend fun clear(uid: String)
}

internal fun sanitizeNotificationUidKey(uid: String): String =
    uid.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }

class InMemoryNotificationSeenStore : NotificationSeenStore {
    private val mutex = Mutex()
    private val store = mutableMapOf<String, String>()

    override suspend fun load(uid: String): NotificationSeenState = mutex.withLock {
        NotificationSeenState.decodeOrDefault(store[sanitizeNotificationUidKey(uid)])
    }

    override suspend fun save(uid: String, state: NotificationSeenState) {
        mutex.withLock {
            store[sanitizeNotificationUidKey(uid)] = NotificationSeenState.encode(state)
        }
    }

    override suspend fun clear(uid: String) {
        mutex.withLock {
            store.remove(sanitizeNotificationUidKey(uid))
        }
    }
}

expect fun createNotificationSeenStore(): NotificationSeenStore
