package io.github.myurar1a.moyorie.core.common

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ReadWriteMutexTest {
    @Test
    fun readersRunConcurrentlyAndWriterWaitsForThem() = runBlocking {
        val lock = ReadWriteMutex()
        val inside = AtomicInteger(0)
        val maxInside = AtomicInteger(0)
        val release = CompletableDeferred<Unit>()
        val readers = (0 until 4).map {
            async {
                lock.withReadLock {
                    val now = inside.incrementAndGet()
                    maxInside.updateAndGet { prev -> maxOf(prev, now) }
                    release.await()
                    inside.decrementAndGet()
                }
            }
        }
        // Wait until all readers are inside simultaneously.
        withTimeout(5_000) { while (inside.get() < 4) delay(5) }
        assertEquals(4, maxInside.get())

        val writerRan = CompletableDeferred<Unit>()
        val writer = async {
            lock.withWriteLock { writerRan.complete(Unit) }
        }
        delay(100)
        assertTrue(!writerRan.isCompleted)
        release.complete(Unit)
        readers.forEach { it.await() }
        withTimeout(5_000) { writer.await() }
        assertTrue(writerRan.isCompleted)
    }

    @Test
    fun nestedReadAndReadInsideWriteDoNotDeadlock() = runBlocking {
        val lock = ReadWriteMutex()
        val value = withTimeout(5_000) {
            lock.withReadLock {
                lock.withReadLock { 1 } + lock.withReadLock { 2 }
            }
        }
        assertEquals(3, value)
        val written = withTimeout(5_000) {
            lock.withWriteLock {
                lock.withReadLock { 10 } + lock.withWriteLock { 20 }
            }
        }
        assertEquals(30, written)
    }

    @Test
    fun writeInsideReadIsRejectedInsteadOfDeadlocking() = runBlocking {
        val lock = ReadWriteMutex()
        // Same coroutine: the upgrade must be rejected, not deadlock.
        // (A nested runBlocking would be a different Job and would wait
        // for the outer read lock forever.)
        var rejected = false
        try {
            lock.withReadLock {
                lock.withWriteLock { }
            }
        } catch (e: IllegalStateException) {
            rejected = true
        }
        assertTrue(rejected)
        // Lock is still usable afterwards.
        withTimeout(5_000) { lock.withWriteLock { } }
    }

    @Test
    fun cancelledWaitersDoNotLeakTheLock() = runBlocking {
        val lock = ReadWriteMutex()
        val holdWriter = CompletableDeferred<Unit>()
        val writer = async {
            lock.withWriteLock { holdWriter.await() }
        }
        delay(50)
        val waitingReader = launch { lock.withReadLock { } }
        val waitingWriter = launch { lock.withWriteLock { } }
        delay(50)
        waitingReader.cancel()
        waitingWriter.cancel()
        holdWriter.complete(Unit)
        withTimeout(5_000) {
            writer.await()
            waitingReader.join()
            waitingWriter.join()
            // Both modes must still be acquirable.
            lock.withReadLock { }
            lock.withWriteLock { }
        }
    }

    @Test
    fun waitingWriterIsPreferredOverNewReaders() = runBlocking {
        val lock = ReadWriteMutex()
        val order = mutableListOf<String>()
        val firstReaderInside = CompletableDeferred<Unit>()
        val releaseFirstReader = CompletableDeferred<Unit>()
        val firstReader = async {
            lock.withReadLock {
                firstReaderInside.complete(Unit)
                releaseFirstReader.await()
            }
        }
        firstReaderInside.await()
        val writer = async {
            lock.withWriteLock { synchronized(order) { order.add("writer") } }
        }
        delay(50) // writer is queued
        val lateReader = async {
            lock.withReadLock { synchronized(order) { order.add("reader") } }
        }
        delay(50)
        releaseFirstReader.complete(Unit)
        withTimeout(5_000) {
            firstReader.await()
            writer.await()
            lateReader.await()
        }
        assertEquals(listOf("writer", "reader"), order)
    }
}
