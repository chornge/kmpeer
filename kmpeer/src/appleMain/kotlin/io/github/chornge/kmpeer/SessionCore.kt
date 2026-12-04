package io.github.chornge.kmpeer

import kotlinx.coroutines.suspendCancellableCoroutine
import platform.WatchConnectivity.WCSessionDelegateProtocol
import kotlin.coroutines.resumeWithException

/** What [SessionCore] needs from WatchConnectivity, so it can run without a real session. */
internal interface ContextSession {
    val isSupported: Boolean
    val isActivated: Boolean
    val counterpartInstalled: Boolean
    fun activate()

    /** What this app last gave WatchConnectivity. */
    fun sentContext(): Map<Any?, *>

    /** What the other app last gave it. */
    fun receivedContext(): Map<Any?, *>

    /** Null once WatchConnectivity has taken [context]. */
    fun update(context: Map<Any?, *>): Refusal?
}

internal class Refusal(val counterpartMissing: Boolean, val description: String)

/**
 * The session's state: activation, publishes waiting on it, and a context held while the other
 * side is missing. Every change happens in a block handed to [onMain] or [onMainAfter], one at a
 * time.
 */
internal class SessionCore(
    private val session: ContextSession,
    private val onMain: (() -> Unit) -> Unit,
    private val onMainAfter: (seconds: Long, () -> Unit) -> Unit,
) {
    private sealed interface State {
        data object Idle : State
        data object Activating : State
        data object Active : State
        data class Failed(val reason: String) : State
    }

    private var state: State = State.Idle
    private var receiver: PeerReceiver? = null
    private val waitingForActivation = mutableListOf<(Result<Unit>) -> Unit>()

    // Refused only because the other side is missing; sent once it is there, as the Data Layer would.
    private var held: Map<Any?, *>? = null

    var forwardTo: WCSessionDelegateProtocol? = null
        private set

    val isCounterpartInstalled: Boolean
        get() = state == State.Active && session.counterpartInstalled

    /** A later call without [forwardTo] keeps the delegate an earlier one gave. */
    fun activate(receiver: PeerReceiver, forwardTo: WCSessionDelegateProtocol?) = onMain {
        this.receiver = receiver
        if (forwardTo != null) this.forwardTo = forwardTo
        if (state == State.Activating || state == State.Active) return@onMain
        if (!session.isSupported) {
            state = State.Failed("WatchConnectivity is not supported on this device")
            return@onMain
        }
        state = State.Activating
        session.activate()
        // Already active when another part of the app activated it first.
        if (session.isActivated) state = State.Active
    }

    fun activationCompleted(activated: Boolean, problem: String) = onMain {
        val outcome = if (activated) {
            Result.success(Unit)
        } else {
            Result.failure(PeerLinkException("WatchConnectivity did not activate: $problem"))
        }
        state = if (activated) State.Active else State.Failed(outcome.exceptionOrNull()?.message.orEmpty())
        val waiting = waitingForActivation.toList()
        waitingForActivation.clear()
        waiting.forEach { it(outcome) }
    }

    /** The iPhone is switching watches; publishes wait until the session reactivates. */
    fun switchingWatches() = onMain {
        if (state == State.Active) state = State.Activating
    }

    fun contextReceived(context: Map<Any?, *>) = onMain {
        val target = receiver ?: return@onMain
        context.forEach { (path, value) ->
            if (path !is String || value !is Map<*, *>) return@forEach
            @Suppress("UNCHECKED_CAST")
            target(path, (value as Map<Any?, *>).toPayload())
        }
    }

    fun counterpartChanged() = onMain {
        val context = held ?: return@onMain
        if (session.update(context) == null) held = null
    }

    suspend fun publish(path: String, values: Map<Any?, *>): Unit = whenActive {
        // From the held context when there is one: WatchConnectivity has not seen it.
        val context = contextWith(held ?: session.sentContext(), path, values)
        val refusal = session.update(context)
        when {
            refusal == null -> Result.success(Unit).also { held = null }
            refusal.counterpartMissing -> Result.success(Unit).also { held = context }
            else -> Result.failure(
                PeerLinkException("WatchConnectivity refused $path: ${refusal.description}"),
            )
        }
    }

    suspend fun received(path: String): List<Map<String, Any?>> = whenActive {
        val entry = session.receivedContext()[path] as? Map<*, *>
        @Suppress("UNCHECKED_CAST")
        Result.success(listOfNotNull((entry as Map<Any?, *>?)?.toPayload()))
    }

    /**
     * Runs [work] on the main queue once the session is active, in the same block that checks.
     * Gives up after [ACTIVATION_TIMEOUT_SECONDS]: WatchConnectivity may never report activation.
     * A caller canceled before its turn never runs [work].
     */
    private suspend fun <T> whenActive(work: () -> Result<T>): T =
        suspendCancellableCoroutine { continuation ->
            onMain {
                if (!continuation.isActive) return@onMain
                when (val current = state) {
                    State.Active -> continuation.resumeWith(work())
                    State.Activating -> {
                        val waiter: (Result<Unit>) -> Unit = { activation ->
                            if (continuation.isActive) {
                                continuation.resumeWith(activation.mapCatching { work().getOrThrow() })
                            }
                        }
                        waitingForActivation += waiter
                        continuation.invokeOnCancellation { onMain { waitingForActivation.remove(waiter) } }
                        onMainAfter(ACTIVATION_TIMEOUT_SECONDS) {
                            if (waitingForActivation.remove(waiter)) {
                                continuation.resumeWithException(timedOut())
                            }
                        }
                    }
                    State.Idle -> continuation.resumeWithException(
                        IllegalStateException("call Kmpeer.start() before using the link"),
                    )
                    is State.Failed -> continuation.resumeWithException(PeerLinkException(current.reason))
                }
            }
        }

    private fun timedOut() =
        PeerLinkException("WatchConnectivity did not activate within $ACTIVATION_TIMEOUT_SECONDS seconds")

    companion object {
        const val ACTIVATION_TIMEOUT_SECONDS = 30L
    }
}
