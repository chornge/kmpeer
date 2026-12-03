@file:OptIn(kotlinx.cinterop.UnsafeNumber::class)

package io.github.chornge.kmpeer

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSError
import platform.Foundation.valueForKey
import platform.WatchConnectivity.WCErrorCodeCompanionAppNotInstalled
import platform.WatchConnectivity.WCErrorCodeDeviceNotPaired
import platform.WatchConnectivity.WCErrorCodeWatchAppNotInstalled
import platform.WatchConnectivity.WCSession
import platform.WatchConnectivity.WCSessionActivationStateActivated
import platform.WatchConnectivity.WCSessionDelegateProtocol
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_SEC
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/** The app's one WatchConnectivity session, which every [SessionLink] shares. */
@OptIn(ExperimentalForeignApi::class)
internal object Session {

    val core = SessionCore(
        session = DefaultSession,
        onMain = { block -> dispatch_async(dispatch_get_main_queue(), block) },
        onMainAfter = { seconds, block ->
            val at = dispatch_time(DISPATCH_TIME_NOW, seconds * NSEC_PER_SEC.toLong())
            dispatch_after(at, dispatch_get_main_queue(), block)
        },
    )

    private val events = object : SessionEvents {
        override fun activationCompleted(session: WCSession, state: Long, error: NSError?) =
            core.activationCompleted(
                activated = state == WCSessionActivationStateActivated.convert<Long>(),
                problem = error?.localizedDescription ?: "activation state $state",
            )

        override fun contextReceived(context: Map<Any?, *>) = core.contextReceived(context)

        override fun counterpartChanged(session: WCSession) = core.counterpartChanged()

        override fun switchingWatches() = core.switchingWatches()

        override val forwardTarget: WCSessionDelegateProtocol? get() = core.forwardTo
    }

    // WCSession holds its delegate weakly; this reference keeps it alive.
    val delegate = makeSessionDelegate(events)

    suspend fun publish(path: String, payload: Map<String, Any?>) {
        // Converted before dispatching, so an unportable value throws to the caller.
        core.publish(path, payload.toPropertyList())
    }
}

/** [ContextSession] over `WCSession.defaultSession`. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private object DefaultSession : ContextSession {

    private val session: WCSession get() = WCSession.defaultSession

    override val isSupported: Boolean get() = WCSession.isSupported()

    override val isActivated: Boolean get() = session.activationState == WCSessionActivationStateActivated

    override val counterpartInstalled: Boolean get() = counterpartInstalled(session)

    override fun activate() {
        session.delegate = Session.delegate
        session.activateSession()
    }

    override fun sentContext(): Map<Any?, *> = session.context("applicationContext")

    override fun receivedContext(): Map<Any?, *> = session.context("receivedApplicationContext")

    override fun update(context: Map<Any?, *>): Refusal? = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        if (session.updateApplicationContext(context, error.ptr)) return null
        val refusal = error.value
        Refusal(
            counterpartMissing = refusal != null && refusal.code in counterpartMissing,
            description = refusal?.localizedDescription ?: "no reason given",
        )
    }

    private val counterpartMissing = setOf(
        WCErrorCodeDeviceNotPaired,
        WCErrorCodeWatchAppNotInstalled,
        WCErrorCodeCompanionAppNotInstalled,
    )
}

/**
 * [PeerLink] over WatchConnectivity's application context, for an iPhone app and its Apple Watch
 * app. Every instance shares the app's one session, which [Kmpeer.start] activates: until then,
 * [publish] and [received] throw [IllegalStateException]. While it activates they wait, and throw
 * [PeerLinkException] if it has not finished within 30 seconds. Apple keeps one context per app,
 * so each path is a key inside it and publishing one path carries the others along.
 *
 * A payload published while no watch is paired, or before the other app is installed, is held
 * while the sending app runs and sent once the other app is installed.
 */
class SessionLink : PeerLink {

    /** Whether the device the app runs on can use WatchConnectivity at all. False on an iPad. */
    val isSupported: Boolean get() = WCSession.isSupported()

    /**
     * Whether the app on the other side is installed: on the iPhone, a paired watch with the
     * watch app on it; on the watch, the iPhone app. False until the session has started.
     */
    val isCounterpartInstalled: Boolean get() = Session.core.isCounterpartInstalled

    override suspend fun publish(path: String, payload: Map<String, Any?>) = Session.publish(path, payload)

    override suspend fun received(path: String): List<Map<String, Any?>> = Session.core.received(path)
}

internal actual fun startReceiving(receiver: PeerReceiver) = Session.core.activate(receiver, forwardTo = null)

/**
 * [Kmpeer.start], for an app that also has its own WatchConnectivity delegate, for `sendMessage`
 * or transfers. WatchConnectivity allows one delegate per app, so pass it here instead of setting
 * it on `WCSession.defaultSession`, which would cut kmpeer off.
 *
 * [forwardingTo] receives every delegate call kmpeer does not implement, such as messages, user
 * info, files and reachability, and the activation and install changes kmpeer also handles. The
 * application context stays with kmpeer. Pass it on the first call, so it sees activation; a
 * later call that passes none, such as [Kmpeer.start] from shared code, keeps it.
 */
fun Kmpeer.start(receiver: PeerReceiver, forwardingTo: WCSessionDelegateProtocol?) =
    Session.core.activate(receiver, forwardingTo)

/**
 * WatchConnectivity declares both context properties non-null, but they are nil on an iPhone with
 * no paired watch. Read directly, Kotlin/Native trusts the declaration and crashes on the nil, so
 * they are read through key-value coding, which returns a nullable value.
 */
private fun WCSession.context(key: String): Map<Any?, *> {
    @Suppress("UNCHECKED_CAST")
    return valueForKey(key) as? Map<Any?, *> ?: emptyMap<Any?, Any?>()
}
