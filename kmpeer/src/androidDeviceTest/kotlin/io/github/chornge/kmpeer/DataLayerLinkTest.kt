package io.github.chornge.kmpeer

import android.content.Context
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Against the device's real Play services, so it needs a device or emulator that has them. They
 * run on one device, so they cover only the publishing side: delivery between a phone and a
 * watch is covered by the sample's pair check (`make sample-wear-check`).
 */
class DataLayerLinkTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val path = "/kmpeer-test/${System.nanoTime()}"
    private val uri = Uri.Builder().scheme("wear").path(path).build()

    private val link = DataLayerLink(context)

    @AfterTest
    fun deleteTheTestItems() {
        Tasks.await(Wearable.getDataClient(context).deleteDataItems(uri), 30, TimeUnit.SECONDS)
    }

    @Test
    fun aPublishIsStoredInTheDataLayer() {
        blocking { link.publish(path, mapOf("units" to "mi", "count" to 2)) }

        assertEquals(listOf(mapOf("units" to "mi", "count" to 2L)), storedHere())
    }

    @Test
    fun theLastWriteWins() {
        blocking { link.publish(path, mapOf("accent" to "green")) }
        blocking { link.publish(path, mapOf("accent" to "amber")) }

        assertEquals(listOf(mapOf("accent" to "amber")), storedHere())
    }

    @Test
    fun aPublishIsNotReadBackOnTheDeviceThatMadeIt() {
        blocking { link.publish(path, mapOf("units" to "mi")) }

        assertTrue(blocking { link.received(path) }.isEmpty())
    }

    @Test
    fun aPublishDoesNotReachTheReceiverOnTheDeviceThatMadeIt() {
        val arrived = CountDownLatch(1)
        Kmpeer.start { arrivedAt, _ -> if (arrivedAt == path) arrived.countDown() }

        blocking { link.publish(path, mapOf("units" to "mi")) }

        assertFalse(
            arrived.await(10, TimeUnit.SECONDS),
            "the publish reached the receiver on the device that made it",
        )
    }

    @Test
    fun aPathNobodyPublishedIsEmpty() {
        assertTrue(blocking { link.received(path) }.isEmpty())
    }

    private fun storedHere(): List<Map<String, Any?>> {
        val buffer = Tasks.await(Wearable.getDataClient(context).getDataItems(uri), 30, TimeUnit.SECONDS)
        return buffer.use { items -> items.map { DataMapItem.fromDataItem(it).dataMap.toPayload() } }
    }

    private fun <T> blocking(block: suspend () -> T): T {
        val done = CountDownLatch(1)
        var outcome: Result<T>? = null
        block.startCoroutine(Continuation(EmptyCoroutineContext) { outcome = it; done.countDown() })
        assertTrue(done.await(30, TimeUnit.SECONDS), "the Data Layer did not answer")
        return outcome!!.getOrThrow()
    }
}
