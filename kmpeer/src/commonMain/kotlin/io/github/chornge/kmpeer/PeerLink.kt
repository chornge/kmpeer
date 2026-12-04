package io.github.chornge.kmpeer

import kotlin.coroutines.cancellation.CancellationException

/**
 * Latest-state sync between a phone app and its watch app, in either direction.
 *
 * Each path holds one payload per device and publishing replaces it: last write wins, and the
 * other side receives the newest value even if it was unreachable when it was sent. Not a message
 * queue: two quick publishes may arrive as only the second.
 *
 * Payloads are flat maps of these values, and arrive in one shape on either platform:
 *
 * | Sent as                          | Arrives as                        |
 * |----------------------------------|-----------------------------------|
 * | `String`                         | `String`                          |
 * | `Boolean`                        | `Boolean`                         |
 * | `Byte`, `Short`, `Int`, `Long`   | `Long`                            |
 * | `Float`, `Double` (finite)       | `Double`, or `Long` when whole and within `Long`'s range |
 * | `List<String>`, `Array<String>`  | `List<String>`                    |
 * | `null`                           | key absent                        |
 *
 * Numbers arrive by value because WatchConnectivity keeps a number's value but not its type, and
 * a `null` is dropped because a property list cannot hold one.
 */
interface PeerLink {

    /**
     * Replaces what the other side holds at [path].
     *
     * Returns once the platform has accepted the payload for delivery, not once it has
     * arrived. On Apple, a payload refused only because no watch is paired or the other app is
     * not installed returns too: it is held while the sending app runs and sent once that changes.
     * Throws [PeerLinkException] if the platform refuses it otherwise, and
     * [IllegalArgumentException] if [payload] holds a value outside the table above.
     *
     * Canceling the caller before the platform has the payload drops it. Once the platform has
     * it, canceling stops the wait and the platform still delivers it.
     *
     * Every exception must be listed in `@Throws`: Swift crashes on any unlisted one.
     */
    @Throws(
        PeerLinkException::class,
        IllegalArgumentException::class,
        IllegalStateException::class,
        CancellationException::class,
    )
    suspend fun publish(path: String, payload: Map<String, Any?>)

    /**
     * Every payload the other device published at [path], for catching up on launch: on the
     * watch, the phone's; on the phone, the watch's. On Apple, at most one; on Wear OS, one per
     * device that published there. Never what the calling device published itself.
     */
    @Throws(
        PeerLinkException::class,
        IllegalArgumentException::class,
        IllegalStateException::class,
        CancellationException::class,
    )
    suspend fun received(path: String): List<Map<String, Any?>>
}

/**
 * Called when a payload the other device published arrives at a path. Never called for what the
 * receiving device published itself.
 *
 * The same payload may be delivered more than once (after a reconnect, or on Apple whenever
 * any path changes), so handling must be idempotent.
 */
typealias PeerReceiver = (path: String, payload: Map<String, Any?>) -> Unit

/** The platform refused a payload, or the link could not be activated. */
class PeerLinkException(message: String, cause: Throwable? = null) : Exception(message, cause)
