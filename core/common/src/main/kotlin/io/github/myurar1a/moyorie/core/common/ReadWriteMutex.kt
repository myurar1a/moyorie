package io.github.myurar1a.moyorie.core.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Coroutine-friendly read/write lock.
 *
 * - Any number of readers may hold the lock concurrently; a writer is exclusive.
 * - Writers are preferred over *new* readers so a rare writer (e.g. a DB swap)
 *   cannot be starved by a steady stream of readers. Readers that already hold
 *   the lock are never blocked by a waiting writer.
 * - Re-entrant for the *same* coroutine: nested [withReadLock] inside a read
 *   block (or inside a write block) and nested [withWriteLock] inside a write
 *   block do not self-deadlock. Ownership is tracked per [Job], so child
 *   coroutines launched inside a block acquire their own lock instead of
 *   silently inheriting the parent's.
 * - Lock upgrade (write lock inside a read block of the same coroutine) is
 *   rejected with [IllegalStateException] instead of deadlocking.
 * - Cancellation while waiting never leaks a granted slot.
 *
 * Unlike `ReentrantReadWriteLock`, the lock may be held across suspension
 * points and resumed on a different thread.
 */
class ReadWriteMutex {
    private val stateMutex = Mutex()
    private var activeReaders = 0
    private var writerActive = false
    private val readWaiters = ArrayDeque<Waiter>()
    private val writeWaiters = ArrayDeque<Waiter>()

    private class Waiter {
        val deferred = CompletableDeferred<Unit>()
        var granted = false
    }

    private class Ownership(
        var owner: Job?,
        var readDepth: Int = 0,
        var writeDepth: Int = 0,
    ) : CoroutineContext.Element {
        override val key: CoroutineContext.Key<*> get() = Key

        companion object Key : CoroutineContext.Key<Ownership>
    }

    suspend fun <T> withReadLock(block: suspend () -> T): T {
        val context = currentCoroutineContext()
        val ownership = context[Ownership.Key]
        if (ownership != null && ownership.owner == context[Job] &&
            (ownership.readDepth > 0 || ownership.writeDepth > 0)
        ) {
            ownership.readDepth++
            val previousOwner = ownership.owner
            try {
                // withContext installs a fresh Job; rebind ownership to it
                // so deeper nesting still recognizes this coroutine, while
                // child coroutines (different Job) acquire their own lock.
                return withContext(ownership) {
                    ownership.owner = currentCoroutineContext()[Job]
                    block()
                }
            } finally {
                ownership.owner = previousOwner
                ownership.readDepth--
            }
        }
        acquireRead()
        val element = Ownership(owner = null, readDepth = 1)
        try {
            return withContext(element) {
                element.owner = currentCoroutineContext()[Job]
                block()
            }
        } finally {
            releaseRead()
        }
    }

    suspend fun <T> withWriteLock(block: suspend () -> T): T {
        val context = currentCoroutineContext()
        val ownership = context[Ownership.Key]
        if (ownership != null && ownership.owner == context[Job]) {
            check(ownership.readDepth == 0) {
                "ReadWriteMutex lock upgrade (write inside read) is not supported"
            }
            if (ownership.writeDepth > 0) {
                ownership.writeDepth++
                val previousOwner = ownership.owner
                try {
                    return withContext(ownership) {
                        ownership.owner = currentCoroutineContext()[Job]
                        block()
                    }
                } finally {
                    ownership.owner = previousOwner
                    ownership.writeDepth--
                }
            }
        }
        acquireWrite()
        val element = Ownership(owner = null, writeDepth = 1)
        try {
            return withContext(element) {
                element.owner = currentCoroutineContext()[Job]
                block()
            }
        } finally {
            releaseWrite()
        }
    }

    private suspend fun acquireRead() {
        val waiter = stateMutex.withLock {
            if (!writerActive && writeWaiters.isEmpty()) {
                activeReaders++
                null
            } else {
                Waiter().also { readWaiters.addLast(it) }
            }
        } ?: return
        awaitWaiter(waiter, isWriter = false)
    }

    private suspend fun acquireWrite() {
        val waiter = stateMutex.withLock {
            if (!writerActive && activeReaders == 0 && writeWaiters.isEmpty()) {
                writerActive = true
                null
            } else {
                Waiter().also { writeWaiters.addLast(it) }
            }
        } ?: return
        awaitWaiter(waiter, isWriter = true)
    }

    private suspend fun awaitWaiter(waiter: Waiter, isWriter: Boolean) {
        try {
            waiter.deferred.await()
        } catch (e: CancellationException) {
            // If the slot was granted concurrently with cancellation, hand it
            // back so the lock is never leaked; otherwise just dequeue.
            stateMutex.withLock {
                if (waiter.granted) {
                    if (isWriter) {
                        writerActive = false
                    } else {
                        activeReaders--
                    }
                } else if (isWriter) {
                    writeWaiters.remove(waiter)
                } else {
                    readWaiters.remove(waiter)
                }
                promoteLocked()
            }
            throw e
        }
    }

    private suspend fun releaseRead() {
        stateMutex.withLock {
            check(activeReaders > 0) { "ReadWriteMutex read lock released without being held" }
            activeReaders--
            promoteLocked()
        }
    }

    private suspend fun releaseWrite() {
        stateMutex.withLock {
            check(writerActive) { "ReadWriteMutex write lock released without being held" }
            writerActive = false
            promoteLocked()
        }
    }

    /** Must be called with [stateMutex] held. Grants waiters in writer-first order. */
    private fun promoteLocked() {
        if (writerActive) return
        val nextWriter = writeWaiters.firstOrNull()
        if (nextWriter != null) {
            if (activeReaders == 0) {
                writeWaiters.removeFirst()
                writerActive = true
                nextWriter.granted = true
                nextWriter.deferred.complete(Unit)
            }
            return
        }
        while (readWaiters.isNotEmpty()) {
            val reader = readWaiters.removeFirst()
            activeReaders++
            reader.granted = true
            reader.deferred.complete(Unit)
        }
    }
}
