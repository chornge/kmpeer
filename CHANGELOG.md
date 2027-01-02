# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

The version is declared once, as `kmpeer` in `gradle/libs.versions.toml`. Releasing means
bumping it, adding a section here, and pushing a matching `v`-prefixed tag; the release workflow
refuses a tag that disagrees with the catalog.

## [Unreleased]

## [1.0.0] - 2027-01-02

The first stable release, with the same API as 0.1.3. kmpeer has now been tested between a
physical Android phone and a physical Wear OS watch, as well as between a physical iPhone and a
physical Apple Watch. From this release on, a change that breaks the API needs a new major
version.

## [0.1.3] - 2026-12-03

Every call is cancellable. A publish canceled while it waits for WatchConnectivity to activate is
dropped instead of going out later, and a canceled call on Android ends at once instead of
waiting for Play services to answer. kmpeer now depends on `kotlinx-coroutines-core`. Worth
upgrading if a publish or `received` can be canceled, such as one launched from a screen's
scope. Still tested on simulators, emulators and paired simulators only, not yet on a physical
phone paired with a physical watch.

### Fixed

- **A canceled publish is no longer sent later.** On Apple, a publish waiting for
  WatchConnectivity to activate kept waiting after its caller was canceled, and went out once
  the session activated. It is now dropped. On Android, a canceled `publish` or `received`
  waited for Play services to answer before the caller could finish canceling. It now ends at
  once, and a buffer of data items that arrives afterwards is released

### Changed

- **kmpeer depends on `kotlinx-coroutines-core` 1.11.0**, which cancellation needs. Without it,
  a `suspend` function cannot tell that its caller was canceled

## [0.1.2] - 2026-12-03

Fixes two bugs: one made Android and Apple behave differently, the other could leave a call
waiting forever. Worth upgrading on Android if an app's receiver handles a path the same app
publishes, or if it calls `received`, and on Apple if a publish or `received` can run before
WatchConnectivity has activated. Still tested on simulators, emulators and paired simulators
only, not yet on a physical phone paired with a physical watch.

### Fixed

- **On Android, the receiver and `received` no longer return a device's own publishes.** The
  Data Layer reports every publish back to the device that made it. So the phone's receiver
  heard each payload the phone itself published, and `received` on the phone returned the
  phone's own payload along with the watch's, in no set order; the same went for the watch. Both
  now return only what the other device published, as they always did on Apple
- **On Apple, a publish or `received` waiting for activation gives up after 30 seconds.** If
  WatchConnectivity never reported activation, every call waited forever. They now throw
  `PeerLinkException`, and a session the app had already activated is used at once instead of
  waiting for a report that may not come

### Changed

- **The API docs say which device each call concerns.** `PeerLink`, `PeerReceiver`,
  `Kmpeer.start` and `SessionLink` name the phone, the watch or the device that published a
  payload, and `PeerLink`'s value table says a whole `Double` arrives as `Long` only within
  `Long`'s range

## [0.1.1] - 2026-12-02

Fixes a packaging bug and two bugs in the Apple session, and corrects the docs. Worth upgrading if
you call `toDataMap()` or `DataMap.toPayload()`, use the iPhone app while switching watches, or
pass your own WatchConnectivity delegate. Still tested on simulators, emulators and paired
simulators only, not yet on real paired hardware.

### Fixed

- **`toDataMap()` and `DataMap.toPayload()` compile without declaring Play services.** They take
  and return the Data Layer's `DataMap`, but `play-services-wearable` was published as a runtime
  dependency only, so calling them failed to compile unless the app declared it too. It is now
  an API dependency
- **A publish during a watch switch waits instead of failing.** An iPhone switching watches
  takes the session inactive and reactivates it, and a publish in between was refused. It now
  waits for the session to come back, as a publish made before activation does
- **A later `Kmpeer.start` keeps the app's own delegate.** Calling `Kmpeer.start(receiver)` from
  shared code after `Kmpeer.start(receiver, forwardingTo = delegate)` from Swift dropped the
  delegate, which then stopped receiving messages. A call without one now keeps it

### Changed

- **The Apple session logic is unit-tested.** Activation, publishes waiting on it, the context
  held while the other side is missing and its resend, refusals, delivery and a watch switch run
  against a stand-in session on the iOS and watchOS simulators, apart from WatchConnectivity

## [0.1.0] - 2026-12-01

The first release on its own, moved out of [Halotap](https://github.com/chornge/halotap) with
its history. Tested on simulators, emulators and paired simulators; not yet verified on real
paired hardware.

### Added

- **`PeerLink`, one Kotlin API for latest-state sync.** `DataLayerLink` on Android and
  `SessionLink` on Apple. `publish` replaces what the other side holds at a path, even if its
  app is closed, and `received` catches up on launch
- **`Kmpeer.start`, the one receiving call on both platforms.** On Apple, an overload passes
  every WatchConnectivity call kmpeer does not handle to the app's own delegate
- **One value contract on both platforms.** Whole numbers arrive as `Long` and other numbers as
  `Double`, nulls are dropped, and anything else is refused on the sending side, naming the key
- **A sample of four real apps**, Android and Apple, phone and watch, with pair checks for
  iPhone and Apple Watch simulators and for Wear OS emulators
- **Published to Maven Central** as `io.github.chornge:kmpeer`, for Android, iOS (`iosArm64`,
  `iosSimulatorArm64`, `iosX64`) and watchOS (`watchosArm64`, `watchosDeviceArm64`,
  `watchosSimulatorArm64`, `watchosX64`), with sources, API docs and a checked public API
