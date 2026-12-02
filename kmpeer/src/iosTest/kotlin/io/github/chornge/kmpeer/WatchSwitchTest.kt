package io.github.chornge.kmpeer

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSError
import platform.WatchConnectivity.WCSession
import platform.WatchConnectivity.WCSessionDelegateProtocol
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalForeignApi::class)
class WatchSwitchTest {

    private class Events : SessionEvents {
        var switches = 0

        override fun activationCompleted(session: WCSession, state: Long, error: NSError?) = Unit

        override fun contextReceived(context: Map<Any?, *>) = Unit

        override fun counterpartChanged(session: WCSession) = Unit

        override fun switchingWatches() {
            switches++
        }

        override val forwardTarget: WCSessionDelegateProtocol? = null
    }

    @Test
    fun aSessionGoingInactiveTellsKmpeerTheWatchIsSwitching() {
        val events = Events()

        makeSessionDelegate(events).sessionDidBecomeInactive(WCSession.defaultSession)

        assertEquals(1, events.switches)
    }
}
