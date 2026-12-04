package io.github.chornge.kmpeer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Stands in for `WCSession.defaultSession`, accepting or refusing as told. */
private class FakeSession(var supported: Boolean = true) : ContextSession {
    var activations = 0
    var activated = false
    var installed = true
    var sent: Map<Any?, *> = emptyMap<Any?, Any?>()
    var received: Map<Any?, *> = emptyMap<Any?, Any?>()
    var refusal: Refusal? = null

    override val isSupported: Boolean get() = supported
    override val isActivated: Boolean get() = activated
    override val counterpartInstalled: Boolean get() = installed

    override fun activate() {
        activations++
    }

    override fun sentContext(): Map<Any?, *> = sent

    override fun receivedContext(): Map<Any?, *> = received

    override fun update(context: Map<Any?, *>): Refusal? = refusal ?: null.also { sent = context }
}

/** Starts [block] at once. With the main queue run inline, it finishes now unless it waits. */
private class Started<T>(block: suspend () -> T) {
    var result: Result<T>? = null
        private set

    init {
        block.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
    }
}

class SessionCoreTest {

    private val session = FakeSession()
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val core = SessionCore(
        session = session,
        onMain = { block -> block() },
        onMainAfter = { seconds, block -> timers += seconds to block },
    )
    private val arrived = mutableListOf<Pair<String, Map<String, Any?>>>()

    private fun start() = core.activate({ path, payload -> arrived += path to payload }, forwardTo = null)

    private fun active() {
        start()
        core.activationCompleted(activated = true, problem = "")
    }

    private fun publish(path: String, vararg values: Pair<String, Any>) =
        Started { core.publish(path, mapOf<Any?, Any?>(*values)) }

    private fun sentAt(path: String): Map<String, Any?>? {
        @Suppress("UNCHECKED_CAST")
        return (session.sent[path] as? Map<Any?, *>)?.toPayload()
    }

    @Test
    fun aPublishBeforeStartIsRefused() {
        val result = publish("/settings", "units" to "mi").result

        assertIs<IllegalStateException>(result?.exceptionOrNull())
    }

    @Test
    fun startingTwiceActivatesTheSessionOnce() {
        start()
        start()

        assertEquals(1, session.activations)
    }

    @Test
    fun aPublishWaitsForActivationThenGoesOut() {
        start()
        val publishing = publish("/settings", "units" to "mi")
        assertNull(publishing.result, "it must wait for activation")

        core.activationCompleted(activated = true, problem = "")

        assertTrue(publishing.result!!.isSuccess)
        assertEquals(mapOf("units" to "mi"), sentAt("/settings"))
    }

    @Test
    fun aFailedActivationFailsWhatWaitedAndWhatComesLater() {
        start()
        val waiting = publish("/settings", "units" to "mi")

        core.activationCompleted(activated = false, problem = "denied")

        val failure = waiting.result?.exceptionOrNull()
        assertIs<PeerLinkException>(failure)
        assertTrue("denied" in failure.message.orEmpty())
        assertIs<PeerLinkException>(publish("/settings", "units" to "km").result?.exceptionOrNull())
    }

    @Test
    fun aDeviceWithoutWatchConnectivityFailsWithoutActivating() {
        session.supported = false
        start()

        assertEquals(0, session.activations)
        assertIs<PeerLinkException>(publish("/settings", "units" to "mi").result?.exceptionOrNull())
    }

    @Test
    fun publishingOnePathKeepsTheOthers() {
        active()

        publish("/settings", "units" to "mi")
        publish("/steps", "count" to 8412L)

        assertEquals(mapOf("units" to "mi"), sentAt("/settings"))
        assertEquals(mapOf("count" to 8412L), sentAt("/steps"))
    }

    @Test
    fun aMissingCounterpartHoldsThePublishAndSendsItWhenTheAppArrives() {
        active()
        session.refusal = Refusal(counterpartMissing = true, description = "watch app not installed")

        val publishing = publish("/settings", "units" to "mi")
        assertTrue(publishing.result!!.isSuccess)
        assertNull(sentAt("/settings"))

        session.refusal = null
        core.counterpartChanged()

        assertEquals(mapOf("units" to "mi"), sentAt("/settings"))
    }

    @Test
    fun publishesWhileHeldBuildOnTheHeldContext() {
        active()
        session.refusal = Refusal(counterpartMissing = true, description = "not paired")
        publish("/settings", "units" to "mi")
        publish("/steps", "count" to 8412L)

        session.refusal = null
        core.counterpartChanged()

        assertEquals(mapOf("units" to "mi"), sentAt("/settings"))
        assertEquals(mapOf("count" to 8412L), sentAt("/steps"))
    }

    @Test
    fun nothingIsResentOnceTheHeldContextWentOut() {
        active()
        session.refusal = Refusal(counterpartMissing = true, description = "not paired")
        publish("/settings", "units" to "mi")
        session.refusal = null
        core.counterpartChanged()
        session.sent = emptyMap<Any?, Any?>()

        core.counterpartChanged()

        assertNull(sentAt("/settings"))
    }

    @Test
    fun anyOtherRefusalFailsThePublish() {
        active()
        session.refusal = Refusal(counterpartMissing = false, description = "payload too large")

        val failure = publish("/settings", "units" to "mi").result?.exceptionOrNull()

        assertIs<PeerLinkException>(failure)
        assertTrue("payload too large" in failure.message.orEmpty())
    }

    @Test
    fun receivedReadsOnlyThatPathFromTheOtherSide() {
        active()
        session.received = mapOf<Any?, Any?>("/steps" to mapOf<Any?, Any?>("count" to 8412L))

        val steps = Started { core.received("/steps") }.result?.getOrThrow()
        val settings = Started { core.received("/settings") }.result?.getOrThrow()

        assertEquals(listOf(mapOf<String, Any?>("count" to 8412L)), steps)
        assertEquals(emptyList(), settings)
    }

    @Test
    fun anArrivingContextReachesTheReceiverPathByPath() {
        active()

        core.contextReceived(
            mapOf<Any?, Any?>(
                "/steps" to mapOf<Any?, Any?>("count" to 8412L),
                7 to mapOf<Any?, Any?>("ignored" to true),
                "/settings" to "not a payload",
            ),
        )

        assertEquals(listOf("/steps" to mapOf<String, Any?>("count" to 8412L)), arrived)
    }

    @Test
    fun aLaterStartWithoutADelegateKeepsTheOneGivenFirst() {
        val app = recordingAppDelegate(Counts())
        core.activate({ _, _ -> }, forwardTo = app)

        start()

        assertSame(app, core.forwardTo)
    }

    @Test
    fun publishesDuringAWatchSwitchWaitForTheSessionToReactivate() {
        active()
        core.switchingWatches()

        val publishing = publish("/settings", "units" to "mi")
        assertNull(publishing.result, "it must wait for the new watch")

        core.activationCompleted(activated = true, problem = "")

        assertTrue(publishing.result!!.isSuccess)
        assertEquals(mapOf("units" to "mi"), sentAt("/settings"))
    }

    private fun timersFire() = timers.toList().also { timers.clear() }.forEach { (_, block) -> block() }

    @Test
    fun aPublishGivesUpWhenActivationNeverFinishes() {
        start()
        val publishing = publish("/settings", "units" to "mi")

        assertEquals(listOf(SessionCore.ACTIVATION_TIMEOUT_SECONDS), timers.map { it.first })
        timersFire()

        val failure = publishing.result?.exceptionOrNull()
        assertIs<PeerLinkException>(failure)
        assertTrue("did not activate" in failure.message.orEmpty())
        assertNull(sentAt("/settings"))
    }

    @Test
    fun aLateActivationStillServesTheNextPublish() {
        start()
        publish("/settings", "units" to "mi")
        timersFire()

        core.activationCompleted(activated = true, problem = "")

        assertTrue(publish("/settings", "units" to "km").result!!.isSuccess)
        assertEquals(mapOf("units" to "km"), sentAt("/settings"))
    }

    @Test
    fun theTimeoutChangesNothingOnceActivationFinished() {
        start()
        val publishing = publish("/settings", "units" to "mi")
        core.activationCompleted(activated = true, problem = "")

        timersFire()

        assertTrue(publishing.result!!.isSuccess)
        assertEquals(mapOf("units" to "mi"), sentAt("/settings"))
    }

    @Test
    fun aSessionTheAppAlreadyActivatedIsUsedAtOnce() {
        session.activated = true
        start()

        assertTrue(publish("/settings", "units" to "mi").result!!.isSuccess)
        assertTrue(timers.isEmpty())
    }

    @Test
    fun aPublishDuringAWatchSwitchGivesUpIfTheSessionNeverReturns() {
        active()
        core.switchingWatches()
        val publishing = publish("/settings", "units" to "mi")

        timersFire()

        assertIs<PeerLinkException>(publishing.result?.exceptionOrNull())
    }

    private fun launched(block: suspend () -> Unit): Job =
        CoroutineScope(Dispatchers.Unconfined).launch { block() }

    @Test
    fun aPublishCanceledWhileWaitingForActivationIsNeverSent() {
        start()
        val publishing = launched { core.publish("/settings", mapOf<Any?, Any?>("units" to "mi")) }

        publishing.cancel()
        core.activationCompleted(activated = true, problem = "")

        assertTrue(publishing.isCancelled)
        assertNull(sentAt("/settings"))
    }

    private val mainQueue = mutableListOf<() -> Unit>()
    private val queuedCore = SessionCore(
        session = session,
        onMain = { block -> mainQueue += block },
        onMainAfter = { _, _ -> },
    )

    private fun runMainQueue() {
        while (mainQueue.isNotEmpty()) mainQueue.removeAt(0)()
    }

    @Test
    fun aPublishCanceledBeforeItsTurnOnTheMainQueueIsNeverSent() {
        queuedCore.activate({ _, _ -> }, forwardTo = null)
        queuedCore.activationCompleted(activated = true, problem = "")
        runMainQueue()
        val publishing = launched { queuedCore.publish("/settings", mapOf<Any?, Any?>("units" to "mi")) }

        publishing.cancel()
        runMainQueue()

        assertNull(sentAt("/settings"))
    }

    @Test
    fun aPublishCanceledAfterActivationWasQueuedIsNeverSent() {
        queuedCore.activate({ _, _ -> }, forwardTo = null)
        runMainQueue()
        val publishing = launched { queuedCore.publish("/settings", mapOf<Any?, Any?>("units" to "mi")) }
        runMainQueue()

        queuedCore.activationCompleted(activated = true, problem = "")
        publishing.cancel()
        runMainQueue()

        assertNull(sentAt("/settings"))
    }

    @Test
    fun theCounterpartCountsAsInstalledOnlyOnceTheSessionIsActive() {
        start()
        assertFalse(core.isCounterpartInstalled)

        core.activationCompleted(activated = true, problem = "")

        assertTrue(core.isCounterpartInstalled)
    }
}
