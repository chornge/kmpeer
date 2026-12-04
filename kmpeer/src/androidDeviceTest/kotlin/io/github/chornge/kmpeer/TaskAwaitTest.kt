package io.github.chornge.kmpeer

import com.google.android.gms.tasks.TaskCompletionSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertTrue

class TaskAwaitTest {

    @Test
    fun aCanceledWaitEndsWithoutWaitingForTheTask() {
        val task = TaskCompletionSource<String>().task
        val waiting = CoroutineScope(Dispatchers.Unconfined).launch { task.await("read") }

        waiting.cancel()

        assertTrue(waiting.isCompleted)
        assertTrue(waiting.isCancelled)
    }

    @Test
    fun aBufferThatArrivesAfterTheWaitWasCanceledIsClosed() {
        val source = TaskCompletionSource<Closeable>()
        val closed = CountDownLatch(1)
        val waiting = CoroutineScope(Dispatchers.Unconfined).launch { source.task.await("read") }

        waiting.cancel()
        source.setResult(Closeable { closed.countDown() })

        assertTrue(closed.await(10, TimeUnit.SECONDS), "the buffer was never closed")
    }
}
