package ru.funpay.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ru.pomidorka.funpay.Account
import ru.pomidorka.funpay.ChatShortcut

/**
 * Centralized gateway for FunPay SDK calls used by the app.
 * Keeps blocking requests off the UI thread and serializes access to one session.
 */
class FunPayApiService(private val account: Account) : AutoCloseable {
    private val requestMutex = Mutex()
    @Volatile private var chatsCache: List<ChatShortcut>? = null

    suspend fun requestChats(forceRefresh: Boolean = true): List<ChatShortcut> =
        withContext(Dispatchers.IO) {
            requestMutex.withLock {
                if (!forceRefresh) chatsCache?.let { return@withLock it }
                val result = try {
                    account.requestChats()
                } catch (first: Exception) {
                    val message = first.message.orEmpty().lowercase()
                    val staleSession = "cookie" in message ||
                        ("http 400" in message && "/runner/" in message)
                    if (!staleSession) throw first
                    account.get(updatePhpSession = true)
                    account.requestChats()
                }
                chatsCache = result.toList()
                result
            }
        }

    suspend fun <T> execute(block: suspend (Account) -> T): T =
        withContext(Dispatchers.IO) {
            requestMutex.lock()
            try {
                block(account)
            } finally {
                requestMutex.unlock()
            }
        }

    fun invalidateChats() {
        chatsCache = null
    }

    override fun close() {
        account.close()
        chatsCache = null
    }
}
