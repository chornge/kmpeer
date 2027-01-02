# kmpeer

[![Build](https://github.com/chornge/kmpeer/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/chornge/kmpeer/actions/workflows/build.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.chornge/kmpeer)](https://central.sonatype.com/artifact/io.github.chornge/kmpeer)

*Pronounced "compeer": an equal or close companion.*

Send a value from a phone app to its watch app, or back, with one Kotlin call that works on
**Wear OS and Apple Watch**. Only the newest value crosses, and it arrives even if the other app
was closed or out of range when it changed. Underneath are Google's Wearable Data Layer and
Apple's WatchConnectivity. kmpeer calls WatchConnectivity from Kotlin/Native rather than Swift,
so a KMP app shares one `PeerLink` contract in `commonMain` and creates the platform link at
startup.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/kmpeer-dark.gif">
    <img src="docs/kmpeer-light.gif" width="820" alt="A phone and a watch side by side. Units set on the phone reach the watch; of three quick accent changes only the last one crosses; the phone, then the watch, flip from Android and Wear OS to iPhone and Apple Watch while the unchanged publish call is highlighted; a sign-in token waits while the watch is away and arrives when it is back; and a workout summary travels from the watch to the phone.">
  </picture>
</p>

> Tested on simulators, emulators, paired simulators and paired emulators, and on physical
> hardware: an iPhone paired with an Apple Watch, through Halotap, and an Android phone paired
> with a Wear OS watch, through the sample and Halotap. See [Status](#status).

```kotlin
interface PeerLink {
    suspend fun publish(path: String, payload: Map<String, Any?>)   // last write wins
    suspend fun received(path: String): List<Map<String, Any?>>     // catch up on launch
}
```

## What it is for

Anything where **the newest value is the only one that matters**, and the other device should
have it even if it was closed, asleep or out of range when it changed:

- **Configure on the phone, use on the watch.** Server URLs, API keys and endpoints,
  preferences, units. Things nobody should have to type on a watch. This is how
  [Halotap](https://github.com/chornge/halotap), a personal-safety app, uses kmpeer: an iPhone
  sets the alert channel an Apple Watch uses when its wearer does not enter the right PIN in
  time.
- **Sign in on the phone, not the watch.** Hand a session or refresh token to the watch, which
  stores it in its own Keystore or Keychain on arrival.
- **Glanceable watch screens.** The phone fetches; the watch shows the latest. Next departure,
  order status, a game score, a smart-home device list.
- **Plans pushed to the wrist.** A workout plan, a medication schedule, a packing list. Data,
  not live sensors.
- **Watch -> phone summaries.** A tally, a check-in, a finished workout. The same API works
  in both directions.
- **KMP teams shipping both watches.** One sync contract in `commonMain` instead of two
  native pipelines that drift apart.

## What it is not

- **Not messaging or streaming.** Two quick publishes may arrive as only the second. For
  request/response or live data, use `MessageClient` or `sendMessage` alongside kmpeer; on
  Apple, pass your own `WCSession` delegate to `start` (see [Using it](#using-it)).
- **Not file transfer.**
- **No delete.** A value stays with the other side until you publish over it, which matters for
  a token: at sign-out, publish a payload without it.
- **Not cross-ecosystem.** A Wear OS watch cannot talk to an iPhone, nor an Apple Watch to an
  Android phone.

## Using it

**Android** (phone and Wear OS watch; both apps must share an applicationId and signing key):

```kotlin
// In Application.onCreate: a payload that wakes a closed app arrives just after onCreate.
Kmpeer.start { path, payload -> /* idempotent; may block */ }

val link: PeerLink = DataLayerLink(context)
lifecycleScope.launch {
    link.publish("/myapp/settings", mapOf("server" to url, "units" to "metric", "version" to 3))
}
```

No manifest entry is needed: kmpeer's own listener service merges into the app. It receives
every path, including ones the app writes with `DataClient` directly, so check `path` in the
receiver. The receiver and `received` return only what the other device published: on the
watch, what the phone published, and on the phone, what the watch published. Neither returns
what the device running the app published itself, on Android or Apple.

**Apple** (iPhone and its Apple Watch app), from Kotlin or Swift:

```swift
Kmpeer.shared.start { path, payload in /* idempotent; on the main queue */ }   // at launch
try await SessionLink().publish(path: "/myapp/settings", payload: ["server": url])
```

An app with its own WatchConnectivity delegate, for `sendMessage` or transfers, passes it to
`start` instead of setting it on `WCSession.default`, which would cut kmpeer off:

```swift
Kmpeer.shared.start(receiver: { path, payload in /* ... */ }, forwardingTo: self)
```

Your delegate then gets every call kmpeer does not implement (messages, user info, files,
reachability) and the activation and install changes kmpeer also handles. The application
context stays with kmpeer.

Call `start` before using a `SessionLink`; until then publishing throws. Every `SessionLink`
shares the app's one WatchConnectivity session, so make as many as is convenient, and depend on
`PeerLink` so tests can swap in a fake. Build payloads in Kotlin where you can: Halotap and the
sample do, and payloads built in Swift are not covered by tests.

[`sample/`](sample) is the animation above as four real apps, Android and Apple, phone and
watch, with one sync contract between them. `make sample-check` runs the Apple pair on
paired simulators, in CI, and `make sample-wear-check` the Android pair on paired emulators,
locally.

## Adding it

kmpeer is on Maven Central:

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("io.github.chornge:kmpeer:1.0.0")
        }
    }
}
```

It expects:

- Kotlin 2.4 or newer, and on Android a minSdk of 24 or higher. The sample's Apple apps target
  iOS 17 and watchOS 11.
- On Apple, one Kotlin framework that depends on kmpeer with `api` and lists it in `export`, so
  Swift sees `Kmpeer` and `SessionLink`. Two Kotlin frameworks in one app carry two runtimes.
- The watch app embedded in the iPhone app, with `WKCompanionAppBundleIdentifier` set.

## What it carries

| Sent as                          | Arrives as                        |
|----------------------------------|-----------------------------------|
| `String`                         | `String`                          |
| `Boolean`                        | `Boolean`                         |
| `Byte`, `Short`, `Int`, `Long`   | `Long`                            |
| `Float`, `Double` (finite)       | `Double`, or `Long` when whole and within `Long`'s range |
| `List<String>`, `Array<String>`  | `List<String>`                    |
| `null`                           | key absent                        |

Anything else is refused **on the sending side**, naming the key, rather than lost on the wire.
Read a floating-point value as `Number`, since `2.0` arrives as `2L`. A `Float` is widened, so
`0.1f` arrives as `0.10000000149011612`.

Publishing exactly what the other side already holds may deliver nothing: the Data Layer drops
an identical item, and WatchConnectivity is reported to skip an identical context too, though
Apple does not document it. For latest state that is the point. If every publish must arrive, as
with a "sync now" button, put something in the payload that changes, such as a timestamp. On
Apple the reverse can also happen: publishing any path redelivers every path, so receivers may
see values that did not change.

## The traps it handles

Each of these is a silent failure, and most only show up between two real devices:

- **WatchConnectivity keeps a number's value but not its type.** It hands each number back in
  the smallest type that holds it exactly: 32 with the same type code as a Boolean, 2.0 as an
  integer and 5,000,000,000 as a float. A receiver reading `as? Int` or `as? Double` refuses
  some values and not others. kmpeer delivers every whole number as `Long` and any other as
  `Double`, on both platforms, and a Boolean only when one was sent.
- **A property list cannot hold `null`.** kmpeer drops nulls on send, on both platforms, so
  "absent" means the same thing everywhere.
- **Kotlin/Native's bridged `Map`/`List` serialize to a binary property list nothing can read
  back**, while XML serialization of the same object looks perfect.
- **Every `NSNumber` that passes through Kotlin becomes Kotlin's own subclass**, even
  `kCFBooleanTrue`, and the property-list writer then stores `true` as the integer `1`.
  kmpeer has Foundation build the dictionary from JSON text, so Kotlin never holds the values
  and `true` arrives as `true`.
- **Apple keeps one application context per app.** Publishing one path must carry the others
  along, or it silently erases them.
- **WCSession fails every call before activation completes.** kmpeer queues until it has, for
  up to 30 seconds, then throws `PeerLinkException` rather than wait forever.
- **The Data Layer reports every publish back to the device that made it**, which
  WatchConnectivity never does. kmpeer drops those, so a receiver behaves the same on both
  platforms.
- **WCSession refuses a context while the other app is not installed**, which is exactly when a
  user who has just installed both is setting things up. kmpeer holds the latest one and sends
  it once the app is there. Unlike the Data Layer, the hold is in memory, so it is lost if the
  sending app is closed first.
- **iOS requires delegate methods watchOS does not have**, so one delegate cannot serve both.
- **WCSession holds its delegate weakly.** Lose the reference and delivery stops, silently.
- **WCSession takes one delegate per app**, so a library that sets its own silently takes
  messages away from the app's. kmpeer's passes everything it does not handle to yours.
- **Swift cannot catch an undeclared Kotlin exception** from a `suspend` function; it crashes.
  Every call that can throw is annotated with `@Throws`.

The property-list traps are pinned by tests that round-trip payloads through a binary property
list, and the number types WatchConnectivity hands back by tests that build them directly
(`kmpeer/src/appleTest`), so a Kotlin/Native change that alters either behavior fails a build rather
than a delivery.

## Dependencies

`kotlinx-coroutines-core`, and the platforms' own transports (`play-services-wearable` on
Android). Every call is cancellable. A publish canceled while it waits for WatchConnectivity to
activate is dropped and never sent. One canceled after the platform has taken it stops waiting
for the answer, but the platform still delivers it.

## Status

Tested in CI on the iOS and watchOS simulators and a Wear OS emulator, and between a paired
iPhone and Apple Watch simulator by both the [sample](sample) and
[Halotap](https://github.com/chornge/halotap); the portable-value rules also run as Android host
tests. A phone and Wear OS emulator paired over the real Data Layer are checked locally, by
Halotap and by the sample.

Halotap also runs it on a physical iPhone 13 Pro Max (iOS 27.2.1) paired with a physical Apple
Watch Series 12 (watchOS 27). There, a publish made at launch waited about 12 seconds for
WatchConnectivity to activate and then went out. A publish to a watch app that was not open
arrived when the app came to the foreground, about 9 seconds later. The watch's reply reached the
iPhone.

The [sample](sample) ran on a physical Galaxy S20+ (Android 13) paired with a physical Pixel
Watch 5 (Wear OS 7), where `make sample-wear-check` passed: settings woke the closed watch app
within about 5 seconds, and a workout woke the closed phone app in about 4. Of 39 quick changes
made on the phone while the watch was connected, 38 arrived, in order, each within a fraction of
a second; the one that did not repeated the value before it. With the watch cut off, nothing
arrived, and once it reconnected only the newest value did, 7 seconds after the watch left
airplane mode. Halotap's settings sync behaved the same way on that pair.

Delivery to an app that stays closed for hours has not been tested on hardware yet, on either
platform.

The animation at the top is drawn by `docs/demo/demo.html` and rendered with
`node docs/demo/render.mjs`, which needs Node 22 or newer, Chrome and ffmpeg.

Apache-2.0.
