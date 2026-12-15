# Handoff: ios-build (master plan)

**From:** Claude (planner) → **To:** Claude Code CLI (planner + `.claude/agents/` subagents) · **Date:** 2026-11-25 · **Branch/worktree:** one per phase, named below (`feat/ios-i<N>-<slug>`)

This is the master plan for Tarry on iPhone. It is too large for one PR. Work it phase by phase. Before each phase, write a short phase handoff `docs/handoffs/ios-i<N>-<slug>.md` from `_TEMPLATE.md` (scope, files, steps, DoD) using the `plan-feature` skill, get the owner's OK, then implement. Where this file and a phase handoff disagree, the phase handoff wins. Where anything here is ambiguous, stop and ask (AGENTS rule 12).

## Goal

Ship Tarry on the App Store with the same promise as Android: the timesheet that fills itself in, on-device only, 7-day trial then a one-time lifetime unlock (A$19.99). The iPhone build must reuse the Android logic (segmentation, data model, summary/rounding, CSV/PDF layout, backup format, schedule and health rules) so both apps produce the same timeline from the same day, and a backup made on one restores on the other. The live Android app on Google Play must not regress at any point.

## Architecture (decided)

Kotlin Multiplatform shared core + native SwiftUI app.

| Layer | Android (today) | iOS (new) | Shared? |
|---|---|---|---|
| Segmentation | `:segmentation` (pure Kotlin/JVM) | same code | Yes — converted to KMP in place |
| Data | `:core-data` Room 2.8 + DataStore | Room KMP + `BundledSQLiteDriver`, DataStore KMP | Yes — converted to KMP in place; schema v2 unchanged |
| Pure app logic | `:app` packages (tracking rules, summary, export layout, map models, timeline layout, access) | same code | Yes — moved into new KMP module `:core-domain`, same package names |
| DI | Hilt | manual composition root in Swift | No (Hilt stays Android-only) |
| UI | Jetpack Compose, M3 custom theme | SwiftUI, tokens ported from `docs/design/tokens.md` | No |
| Location / motion / geofence | Play Services fused, AR transitions, Geofencing, FGS, exact alarms | Core Location (`CLLocationUpdate.liveUpdates`, `CLBackgroundActivitySession`, significant-change, visits, one stay region), Core Motion | Interfaces shared, implementations native |
| Background work | WorkManager, AlarmManager | wake-driven runs + `BGTaskScheduler` | Rules shared, scheduling native |
| Maps | MapLibre Android + OpenFreeMap | MapLibre Native iOS (SPM) + same `style.json` | Map models shared |
| Geocoding | Android Geocoder | `MKReverseGeocodingRequest` (iOS 26+), `CLGeocoder` fallback | Labelling rules shared |
| Billing | Play Billing lifetime | StoreKit 2 non-consumable | `AccessState`, `TrialClock`, mapping rules shared |
| Export | CSV + Android `PdfDocument` | CSV + `UIGraphicsPDFRenderer` | CSV writer and PDF layout shared; drawing native |
| Backup | gzip JSON `tarry-backup` v1 via SAF | same format via `fileExporter`/`fileImporter` | Yes — codec shared, gzip behind expect/actual |

Rejected: Compose Multiplatform for UI (would refactor the live Android UI and look non-native on iPhone), fully native Swift (throws away segmentation and its golden tests). Record this in ADR 0006 (phase i2).

## Read first

- `AGENTS.md`, `CLAUDE.md` — hard rules still apply to everything shared. Rules 2, 4, 5, 6, 7, 10 matter most here.
- `docs/specs/tarry-mvp.md`, then `docs/specs/build-plan.md` § Spec deltas (job blocks replace per-visit jobs; no tags).
- `docs/decisions/0003-background-start.md` — the Android spike. Phase i1 is the iOS equivalent; copy its rigour.
- `docs/decisions/0004-play-billing-network.md` — the network exception that i6 must mirror for StoreKit.
- `docs/design/tokens.md`, `docs/design/ui-rules.md`, `docs/brand/brand-and-copy.md` — UI and copy source of truth.
- `app/src/main/java/me/tarry/app/tracking/PlatformClients.kt`, `TrackingConfig.kt`, `CaptureModeMachine.kt`, `TrackingController.kt`, `CaptureCoordinator.kt` — the capture engine and its platform seams.
- `app/src/main/java/me/tarry/app/access/` — `Entitlement`, `AccessState`, `TrialClock`, `PurchaseMapping`.

## Owner decisions (defaults applied unless the owner says otherwise)

| # | Decision | Default in this plan |
|---|---|---|
| D1 | Minimum iOS | iOS 18 (gets `CLServiceSession`, mature `liveUpdates`; iOS 26 is current) |
| D2 | Bundle ID | `me.tarry.app` (same as Android); IAP product ID `lifetime` (same as Play) |
| D3 | iCloud device backup of the DB | Excluded (`isExcludedFromBackup`), matching Android's disabled Auto Backup for the DB. Settings' device-local keys too. |
| D4 | Trial anchor survives reinstall | Yes, via Keychain (the iOS equivalent of the Android Auto Backup stamp) |
| D5 | Family Sharing on the lifetime product | Off (owner to confirm; can be switched on later, not off) |
| D6 | Window-start anchor (see "Tracking on iOS") | On, low confidence — decided in ADR 0007 after the spike |
| D7 | App name on the App Store | Same as Play: "Tarry: Work Hours Timeline" |
| D8 | Apple Developer account type | Organisation (matches Play; needs a D-U-N-S number) |

## Hard rules added for iOS (append to AGENTS.md in phase i2)

1. **Android first-class.** Every shared-code PR runs the full Android suite (`testDebugUnitTest :segmentation:test lintDebug`) and keeps it green. No Android behaviour change unless the phase handoff says so.
2. **No schema change for iOS.** Room stays at version 2; `core-data/schemas/me.tarry.core.data.db.TarryDatabase/1.json` and `2.json` must be byte-identical after the KMP move. Any later schema change follows rule 4 and is tested on both platforms.
3. **commonMain is pure.** No `java.*`, `android.*`, `platform.*` imports in commonMain. Time: kotlinx-datetime (`Instant`, `TimeZone`, `LocalDate`); IDs: `kotlin.uuid.Uuid`; I/O: Okio or expect/actual. Platform needs go behind an interface (preferred) or expect/actual (only for tiny primitives: gzip, file paths, locale formatting).
4. **Same tunables.** `TrackingConfig` and `SegmentationParams` are shared. iOS-only tunables live in an `IosCaptureConfig` in iosMain or Swift, never as scattered literals (rule 5).
5. **Never fail silently on iOS either.** Every iOS state where tracking should run but isn't maps to an `AttentionCause` and/or a Gap (rule 6). New causes are added to the shared enum, not invented in Swift.
6. **Privacy (rule 2) on iOS:** network only for map tiles (OpenFreeMap), Apple's geocoder, and StoreKit/App Store (ADR 0008). No analytics, crash SDKs, ads, accounts. No `PrivacyInfo.xcprivacy` tracking domains.
7. **Secrets (rule 10):** never read or write `.p8`, `.p12`, provisioning profiles, `*.mobileprovision`, `AuthKey_*.p8` or App Store Connect API keys. Local signing is Xcode automatic signing on the owner's Mac; CI signing comes from GitHub secrets only. Add these patterns to `.claude/hooks/blocked-patterns.txt` and `.gitignore`.
8. **Xcode project is generated.** The project is defined in `ios/project.yml` (XcodeGen). Never hand-edit or commit `*.xcodeproj/project.pbxproj`.

## Target repo layout

```
settings.gradle.kts          + include(":core-domain", ":shared")
segmentation/                plain KMP: jvm() + iosArm64() + iosSimulatorArm64() (no Android plugin needed)
  src/commonMain/kotlin/me/tarry/segmentation/...   (moved from src/main/kotlin, unchanged packages)
  src/commonTest/kotlin/...                          (pure tests)
  src/jvmTest/kotlin/...  + src/jvmTest/resources/traces/   (CSV trace loader + replay, uses java.io)
core-data/                   KMP: com.android.kotlin.multiplatform.library + kotlin.multiplatform + KSP + Room
  src/commonMain/kotlin/me/tarry/core/data/...       (entities, DAOs, repositories, settings model)
  src/androidMain/kotlin/...                         (Room builder with Context, DataStore file path, Hilt modules)
  src/iosMain/kotlin/...                             (Room builder with NSFileManager path, DataStore path)
  src/androidHostTest/ (or androidUnitTest, per the plugin's naming)  existing Robolectric + MigrationTestHelper tests
  schemas/                                           (unchanged)
core-domain/                 NEW KMP: pure logic moved out of :app, same packages (me.tarry.app.tracking, ...summary, ...)
shared/                      NEW KMP umbrella: exports :segmentation, :core-data, :core-domain as Apple framework "TarryKit"
  src/iosMain/kotlin/me/tarry/shared/                 Swift-facing facade: TarryGraph (plain factory, no DI framework)
app/                         Android app (unchanged except imports of moved code + Hilt @Provides for de-@Inject-ed classes)
ios/
  project.yml                XcodeGen spec (targets: Tarry, TarryTests, TarryUITests)
  Tarry/
    App/                     TarryApp.swift, AppDelegate.swift (location relaunch), CompositionRoot.swift
    Platform/                Location/ Motion/ Regions/ Notifications/ Geocoder/ Store/ Files/ Battery/ BackgroundTasks/
    Features/                Onboarding/ Permissions/ Timeline/ Drawer/ Map/ Summary/ Places/ Jobs/ Schedule/
                             Settings/ Health/ Sessions/ About/ Paywall/
    Design/                  Tokens.swift, Typography.swift, Components/
    Resources/               Assets.xcassets, Localizable.xcstrings, Fonts/ (Nunito, Nunito Sans), map/style.json,
                             licenses/, PrivacyInfo.xcprivacy, Tarry.storekit (local StoreKit test config)
  TarryTests/                Swift Testing: platform adapters with fakes, view-model tests
  TarryUITests/              smoke flows on simulator
  gpx/                       simulator routes generated from segmentation traces
docs/decisions/0006-ios-architecture.md, 0007-ios-background-capture.md, 0008-storekit-network.md
docs/release-ios.md
```

### Module wiring notes

- AGP 9 no longer allows `org.jetbrains.kotlin.multiplatform` together with `com.android.library`; shared modules with an Android target must use `com.android.kotlin.multiplatform.library`. That plugin disables host tests by default — enable them, or the existing Robolectric tests silently stop running.
- `:segmentation` has no Android dependency, so it needs only `jvm()` + the two iOS targets (no Android plugin).
- Room KSP must be declared per target: `kspAndroid`, `kspIosArm64`, `kspIosSimulatorArm64` (not `ksp(...)`).
- Swift interop: add SKIE (Touchlab) to `:shared` so Flow → AsyncSequence, suspend → async, sealed classes → exhaustive Swift enums. First confirm the SKIE version supports the pinned Kotlin (2.2.10). If it does not, stop and ask before bumping Kotlin (a Kotlin bump touches the live Android build). Do not use experimental Swift export.
- Framework integration: Xcode run-script phase calling `./gradlew :shared:embedAndSignAppleFrameworkForXcode` (direct integration). Static framework, `baseName = "TarryKit"`, `export(project(":core-domain"))` etc.

## Tracking on iOS (the hard part: read before i1 and i4)

iOS has no exact alarm that can start location capture from a dead process, and no foreground service. The model changes from "the OS wakes us at the window edge" to "location events wake us, and the shared schedule decides whether to record". Everything below is a hypothesis that phase i1 must prove on the owner's iPhone before i4 builds on it.

| Android mechanism | iOS replacement (proposed) |
|---|---|
| Exact alarm at window start → FGS | No equivalent. A low-power wake layer runs all the time while the schedule has future windows: significant-change + visit monitoring + one stay region (`CLMonitor` circular condition, radius ≥ 100 m) around the last stay. Any wake inside a window opens a session. |
| Foreground service (type location) | `CLBackgroundActivitySession` held while a session is open + `CLLocationUpdate.liveUpdates(...)`. The blue status-bar pill is the transparency signal (replaces the ongoing notification). |
| STATIONARY / MOVING via AR transitions + geofence exit | `liveUpdates` `isStationary` / stationary updates + `CMMotionActivityManager` (needs `NSMotionUsageDescription`) feeding the shared `CaptureModeMachine`. In STATIONARY, stop live updates and rely on the stay region exit + significant-change. |
| Activity on pings | `CMMotionActivityManager.queryActivityStarting(from:to:)` can backfill activity for a batch. Map to the shared `ActivityType`. |
| Window end | Checked on every wake and fix against the shared `EffectiveScheduleCalculator`; the window-end grace rule is shared. A `BGAppRefreshTask` requested for just after the window end is a best-effort extra close, not relied on. |
| Window-start anchor (D6) | If the first wake inside a window is an exit from a stay region armed before the window began, the user was at that stay since the window start. Proposal: record one synthetic ping at window start at the region centre, source `WINDOW_ANCHOR` (new `PingSource` value, stored as a string, so no schema change), so segmentation can produce a low-confidence visit from window start. ADR 0007 decides. |
| `HealthCheckWorker` every 15 min | Dead-man's switch: during an open session, each heartbeat reschedules a local notification (`UNTimeIntervalNotificationTrigger`, `noHeartbeatThresholdMs`, 20 min). If the app dies or stops getting fixes, it fires ("Tarry stopped tracking — open to resume") and the next launch records the Gap from the last heartbeat (shared `HealthGapRecorder`). Also evaluated on every foreground and wake. |
| Force-stop / OEM killers | Swipe-away (force quit) is the main iOS risk. Developer reports say iOS 26 no longer relaunches a force-quit app for significant-change or region events. Onboarding must say "don't swipe Tarry away". The dead-man notification catches it, and so does the Gap on next open. i1 measures what still relaunches. |
| `SCHEDULE_EXACT_ALARM`, `ACCESS_BACKGROUND_LOCATION` preconditions | Always authorisation + Precise (`accuracyAuthorization == .fullAccuracy`) + Background App Refresh on + Low Power Mode noted. Map each to an `AttentionCause` (add `NO_ALWAYS_LOCATION`, `REDUCED_ACCURACY`, `BACKGROUND_REFRESH_OFF` to the shared enum; reuse `NO_FINE_LOCATION`, `LOCATION_OFF`). |
| Battery modes (Precise/Balanced/Saver, low-battery switch) | Same shared `CaptureProfiles` mapped to `CLLocationUpdate.LiveConfiguration` (`.default`, `.automotiveNavigation`/`.otherNavigation`, `.fitness`) and `distanceFilter`; low battery via `UIDevice.batteryLevel`; also enter Saver when `ProcessInfo.isLowPowerModeEnabled`. |
| Boot / time-zone / time-set receivers | `significantTimeChangeNotification`, `NSSystemTimeZoneDidChange`, plus a re-evaluation on every launch (including background relaunch with `UIApplication.LaunchOptionsKey.location`). |
| Segmentation via WorkManager | Run the shared segmentation runner at the end of each wake batch (pure, cheap), on foreground, and in a `BGProcessingTask` (`requiresExternalPower = true`) for retention pruning and geocoding. |

Rules that do not change: the app never polls on its own timer (rule 5) — every run is triggered by a location event, a user action, a notification tap or a system BG task.

## Phases

Each phase: own branch, phase handoff, implementer → test-writer → reviewer, PR with green CI, owner device check. Size: S ≤ 1 session, M 2–3, L 4+.

### i0 — Owner setup (human only, in parallel with i1–i3)

Agents do not do any of this (signup, billing, 2FA are human-only). The session can prepare text.

- Apple Developer Program, organisation (D8). Enrol the D-U-N-S if needed. Join the App Store Small Business Program (15% commission).
- App Store Connect: create the app (bundle ID `me.tarry.app`), sign the Paid Apps agreement, tax and banking (needed before any IAP works, even in sandbox).
- In-app purchase: non-consumable, product ID `lifetime`, reference name "Tarry lifetime", A$19.99, Family Sharing per D5. Add a sandbox tester.
- Xcode on the Mac signed in with the team; iPhone in Developer Mode.
- Install on the Mac: Xcode (current), JDK 25 (same as CI), `brew install xcodegen`. Claude Code runs on the Mac for every phase from i3 on.

### i1 — Background capture spike on iPhone (M) → ADR 0007

Branch `spike/ios-i1-capture`. Throwaway app in `ios/spike/` (plain SwiftUI, no KMP), reverted after the ADR, like ADR 0003's spike commit. Do this first: if iOS can't do set-and-forget well enough, the plan changes before any refactor.

Build a minimal app that logs every wake and fix to a local file (timestamp, app state, launch reason, accuracy, source), with a "share log" button. Owner runs each scenario on the real iPhone. Fill this table in the ADR:

| # | Setup | Event | Measure |
|---|---|---|---|
| A | Always + Precise, app backgrounded then suspended | Walk/drive 2 km | Did `liveUpdates` + `CLBackgroundActivitySession` keep delivering? Fix rate, accuracy, battery %/h |
| B | Same, app terminated by the system (memory pressure: open heavy apps) | Leave home (stay region 100 m), drive | Relaunch? Which API woke it (region / SLC / visit)? Delay to first fix |
| C | Same, force-quit by the owner | Same drive | Relaunch at all? (expected: no on iOS 26) Does the dead-man notification fire on time? |
| D | Stationary at window start, phone idle on a bench 30 min, then leave | — | Is the window-start anchor needed? Does the region exit arrive within ~1–2 min? |
| E | Stationary 3 h at a site with `liveUpdates` running | — | Does `isStationary` pause delivery? Battery cost vs. stopping updates and keeping only the region |
| F | While-in-use only / Reduced accuracy | — | Exact failure modes, so each maps to an `AttentionCause` |
| G | Low Power Mode on | Drive | Delivery rate change |
| H | Reboot the phone, don't unlock, then unlock | Drive | Wakes before first unlock? (affects file protection choice) |

ADR 0007 decides: the wake layer combination, STATIONARY strategy, D6 anchor, dead-man thresholds, file protection class (expected `completeUntilFirstUserAuthentication`), and onboarding copy about force quit. If C and B both fail to wake the app, stop and escalate to the owner: the fallback is "a daily nudge notification at window start: tap to start tracking", which changes the product promise on iOS.

**DoD:** ADR 0007 merged with the filled table and log excerpts; spike code reverted; follow-ups listed.

### i2 — Shared core: KMP conversion with zero Android regression (L) → ADR 0006

Split into three PRs, in order. Use `migration-guard` on i2b.

#### i2a — `:segmentation` to KMP (`feat/ios-i2a-segmentation-kmp`)

- Apply kotlin-multiplatform; targets `jvm()`, `iosArm64()`, `iosSimulatorArm64()`. Move `src/main/kotlin` → `src/commonMain/kotlin` (it already has zero `java.*`/`android.*` imports: confirm with grep).
- Move pure tests to commonTest; keep `CsvTraceLoader`, `ReplayTest`, golden tests that read `src/test/resources/traces/` in jvmTest (they use `java.io`). Keep the `-Ptarry.replay` hook on the jvmTest task.
- Also run the golden cases on iOS: a small commonTest golden set with traces embedded as Kotlin string constants (generated once by a script in `scripts/`), so `iosSimulatorArm64Test` proves the same output on Kotlin/Native.
- `:app` and `:core-data` depend on it unchanged.

#### i2b — `:core-data` to KMP (`feat/ios-i2b-core-data-kmp`)

- Plugins: `com.android.kotlin.multiplatform.library`, kotlin-multiplatform, KSP, `androidx.room`. Targets: android, iosArm64, iosSimulatorArm64. Room KSP per target. Keep `room { schemaDirectory(...) }`.
- Move entities, DAOs, converters, repositories, `Settings*` models to commonMain. Replace `java.util.UUID` → `kotlin.uuid.Uuid` (keep the string form identical), `java.time` → kotlinx-datetime, `TimeUnit` → `kotlin.time`.
- `withTransaction { }` → Room KMP's `useWriterConnection { it.immediateTransaction { } }` (check the exact API in the pinned Room version). `Migrations.kt` → the `SQLiteConnection` overload (`migrate(connection)`), SQL unchanged.
- Database builder is expect/actual or a platform factory: Android keeps `Room.databaseBuilder(context, ...)`; iOS uses `Room.databaseBuilder<TarryDatabase>(name = <Application Support>/tarry.db)` + `setDriver(BundledSQLiteDriver())` + `setQueryCoroutineContext(Dispatchers.IO)`. Annotate the DB with `@ConstructedBy` per Room KMP.
- DataStore: `PreferenceDataStoreFactory.createWithPath { ... }` with a platform-provided path; Android keeps the same file name so existing installs keep their settings.
- Hilt modules (`DatabaseModule`, `SettingsModule`) move to androidMain or into `:app`. Classes that used `@Inject constructor` in moved code drop the annotation and get `@Provides` in `:app` (no `javax.inject` in common).
- Tests: existing Robolectric/`MigrationTestHelper` tests run as Android host tests (enable them on the KMP plugin). Add a commonTest DAO round-trip suite running on `iosSimulatorArm64Test` with the bundled driver (in-memory).
- Proof of no regression: `RealDbMigrationTest` and `RealDbBackupTest` green; schema JSON byte-identical (`git diff --exit-code core-data/schemas`); owner installs the debug build over the Play 1.0.1 install on the Pixel (after a backup) and confirms history, places, jobs and settings are all there.

#### i2c — `:core-domain` (pure logic out of `:app`) (`feat/ios-i2c-core-domain`)

Move these files from `:app` with the same package names so `:app` imports don't change. All currently have no `android.*`/`androidx.*`/Play imports (verified 2026-11-25); `java.*` uses get the same replacements as i2b:

- `access/`: `AccessState`, `TrialClock`, `AccessLocks`, `PurchaseMapping` (generalise its Play-specific input type to a store-neutral `StorePurchase`), `PurchaseStore`, `ForegroundRefresh`, and `PrefsEntitlement` + `RealEntitlement` + `DebugEntitlement` from `Entitlement.kt`.
- `tracking/`: `CaptureMode`, `CaptureModeMachine`, `PingFilter`, `Fix`, `PlatformClients` (interfaces), `TrackingConfig`, `EffectiveScheduleCalculator`, `ScheduleWindowChecker`, `ScheduleEdit`, `ScheduleChange`, `ScheduleInputsProvider`, `HealthEvaluator`, `HealthChecker`, `HealthGapRecorder`, `TrackingState`, `TrackingStateReducer`, `TrackingStateRepository`, `TrackingClock`, `StayRadiusSource`, `WindowEndGraceSource`, `Settings*Source`, `SegmentationTrigger`, `ControllerReconcileTrigger`, `PowerSettingsSource`. `CaptureCoordinator` and `TrackingController`: move only if they compile in commonMain with their dependencies as interfaces (alarm scheduler, service starter, notifier). If they need anything else, leave them in `:app`, list why in the PR, and i4 builds an iOS coordinator in iosMain from the shared pieces. Don't redesign them here.
- `segmentation/` glue: `SegmentationRunner`, `SegmentationInputs`, `SegmentationMapper`, `SegmentationUpgrade`, `PingRetention`, `PlaceRadiusPreview`, `RadiusPreviewDots` (leave `*Worker`, `*Scheduler`, `PlaceGeocoder` in `:app`; extract the geocode labelling rule — `addressExactMaxM`/`addressNearMaxM` — into a shared function).
- `summary/SummaryCalculator`; `export/`: `RawPingFormats`, `backup/BackupCodec` + `BackupModels`, `summary/SummaryCsv`, `CoveredPlaces`, `SummaryPdfLayout`.
- `map/`: `CirclePolygon`, `DayMapModel`, `MapModel`, `MapStyle`, `MiniMap`, `PinPicker`, `RouteBuilder`, `ScrubberModel`, `StripTicks`, `VisitPins`.
- `ui/` pure models: `timeline/DayLayout`, `JobBlocks`, `TrackingMarkers`, `TimelineZoom`, `ManualVisitSlots`, `DaySummary`; `health/TrackingHealthState`; `onboarding/OnboardingState`, `OnboardingGate`; `permissions/PermissionsUiState`; `schedule/PaintStroke`, `ScheduleSummary`; `drawer/DrawerTime`, `EditTarget`; `settings/DataUi`; `about/LicenceText`.
- `BackupCodec` gzip: use Okio's gzip if available for native targets in the pinned Okio; otherwise `expect fun gzipSink/gzipSource` with JVM `GZIP*Stream` and iOS `platform.zlib`. Streaming must stay flat in memory (the 100k-ping test).
- Date/number formatting used in CSV/PDF (`DateTimeFormatter`, `Locale`): put behind a small `Formats` interface with Android and iOS implementations, and golden-test the CSV output on both platforms against the same fixture file.

**i2 DoD (all three PRs):** `./gradlew assembleDebug testDebugUnitTest :segmentation:allTests :core-data:allTests :core-domain:allTests lintDebug` green; no test deleted (moved is fine, and the PR lists each move); Android app behaves identically on the Pixel for a full working day; ADR 0006 written; AGENTS.md updated (architecture map, iOS rules above, commands).

### i3 — iOS app skeleton + CI (M)

Branch `feat/ios-i3-skeleton`. On the Mac.

- `:shared` umbrella module, framework `TarryKit`, SKIE, Swift facade `TarryGraph` in iosMain that builds the DB, settings, repositories, entitlement and segmentation runner once (the iOS composition root's Kotlin half).
- `ios/project.yml`: app target (iOS 18, `me.tarry.app`, automatic signing, team from a local untracked `ios/Signing.xcconfig`, which is in `.gitignore`), test targets, the Gradle run-script phase, Info.plist keys: `NSLocationWhenInUseUsageDescription`, `NSLocationAlwaysAndWhenInUseUsageDescription`, `NSMotionUsageDescription`, `UIBackgroundModes = [location, processing, fetch]`, `BGTaskSchedulerPermittedIdentifiers`. Usage strings come from `brand-and-copy.md` tone: say what is recorded, when, and that it never leaves the phone.
- `PrivacyInfo.xcprivacy` (no tracking, no tracking domains; required-reason APIs actually used, e.g. UserDefaults CA92.1, file timestamps). Check MapLibre's own privacy manifest is bundled.
- Design system: `Tokens.swift` (colours light/dark, spacing, radii, type scale from `tokens.md`), bundled Nunito / Nunito Sans with OFL licences, base components (card, sheet, settings row/group, buttons, states). Dynamic Type and 44 pt minimum touch targets (the iOS equivalent of rule 11's 48 dp).
- App shell: tab/bottom bar (Timeline | tracking toggle | Settings) matching Android's information architecture, empty screens wired to `TarryGraph`.
- File protection: DB directory `completeUntilFirstUserAuthentication` (or as ADR 0007 says); `isExcludedFromBackup` on the DB and DataStore files (D3).
- CI: add an `ios` job on `macos-latest` (keep the Ubuntu job as is): JDK 25, Gradle cache, `./gradlew :segmentation:allTests :core-data:iosSimulatorArm64Test :core-domain:iosSimulatorArm64Test`, then `xcodegen generate` and `xcodebuild test` on an iPhone simulator with `CODE_SIGNING_ALLOWED=NO`.
- Claude Code on the Mac: add iOS commands to AGENTS.md; optionally add XcodeBuildMCP to `.mcp.json` for build/run/screenshot of the simulator.

**DoD:** app launches on simulator and on the owner's iPhone, shows real (empty) data from Room via `TarryGraph`, CI green.

### i4 — iOS capture engine (L)

Branch `feat/ios-i4-capture`. Implements ADR 0007. Platform code in Swift under `ios/Tarry/Platform/`, logic from shared.

- Swift implementations of the shared seams: `LocationClient` (`liveUpdates` + background session; `currentFix` for "Test tracking"), motion (replaces `ActivityTransitionClient`), stay region (replaces `GeofenceClient`, exactly one region at a time), `LocationPermissionChecker` (extended for Always/Precise), battery/power source, clock, notifier.
- iOS coordinator: wake handling in `AppDelegate` (relaunch with the location key), session open/close per the shared schedule, `CaptureModeMachine` + `PingFilter` exactly as Android, pings written through the shared repository with `PingSource` and capture time-zone ID (rule 3).
- Manual controls (start until stopped / end of day / duration; pause 30 min / 1 h / until next window; stop) through the shared `ManualOverride` model. On iOS a manual start begins the background session immediately (foreground).
- Health: dead-man notification, `AttentionCause` mapping, Gaps on next launch, "Test tracking" in Health.
- Segmentation trigger at batch end + foreground + `BGProcessingTask`; retention pruning; geocoding via `MKReverseGeocodingRequest` (iOS 26) or `CLGeocoder` (iOS 18–25) with the shared labelling rule and backoff on throttling (`MKError.loadingThrottled`).
- Review reminder: a repeating `UNCalendarNotificationTrigger` at the user's time (no wake needed).
- Simulator testing: `scripts/trace-to-gpx` converts `segmentation/src/test/resources/traces/*.csv` to GPX in `ios/gpx/`; UI tests drive them with a simulated location scheme. Unit tests use a fake `LocationClient` replaying the same traces and assert the same visits/trips as the JVM golden output.

**DoD:** owner dogfoods 3 working days on the iPhone next to the Pixel; per-day visit count and on-site minutes within agreed tolerance of Android (owner sets it, e.g. ±5 min per visit); every forced failure (Always revoked, Precise off, force quit, location services off) shows ATTENTION and a Gap.

### i5 — SwiftUI screens (L, split into PRs)

Order by value; each PR is one bullet. Logic comes from `:core-domain` models; Swift view models are thin `@Observable` classes. Copy text comes from the Android `strings*.xml` into `Localizable.xcstrings` with the same wording (English only). Use `ui-reviewer` with simulator screenshots (iPhone SE, 16, 16 Pro Max; light/dark; largest Dynamic Type).

- Onboarding + permissions (`OnboardingState`, `PermissionsUiState`): When-in-use → Always upgrade, Precise, Motion, notifications, "don't swipe Tarry away", schedule paint. Trial anchor written at completion (Keychain, D4).
- Timeline (`DayLayout`, `JobBlocks`, `TrackingMarkers`, `TimelineZoom`): port `DayCanvas`/`JobColumn` with SwiftUI `Canvas`; week strip; pinch zoom; selection; review rows; undo. Geometry must match Android for the same day (snapshot test against shared layout output).
- Edit drawer (trim, split, merge, create, delete, reassign place, job block create/edit, notes, reset to detected).
- Map + scrubber (`DayMapModel`, `RouteBuilder`, `VisitPins`, `ScrubberModel`, `StripTicks`): MapLibre Native iOS via `UIViewRepresentable`, same `style.json`, OpenFreeMap tiles, OSM/ODbL attribution visible, tile User-Agent set.
- Summary + export: range picker, rounding, CSV (shared writer) and PDF (shared `SummaryPdfLayout` drawn with `UIGraphicsPDFRenderer`), share via `ShareLink`/`fileExporter`.
- Places, Jobs (radius sheet with preview dots, ignore, defaults; job colours from `JobPalette`).
- Schedule grid (paint strokes, day sheet, week overrides, edit history).
- Settings (rounding, minimum billable, retention, reminder, theme, power mode, stay radius, window-end grace, data: backup/restore/delete), Tracking health, Sessions, About + licences (add MapLibre iOS licence and Apple-specific notices; remove the Play Billing notice on iOS).

### i6 — StoreKit 2 entitlement (M) → ADR 0008

Branch `feat/ios-i6-storekit`.

- ADR 0008: amends rule 2 for iOS — StoreKit/App Store is the third network exception, no app data goes into it, verification is on-device (StoreKit 2 JWS `VerificationResult`), no server (mirrors ADR 0004).
- `StoreKitPurchaseClient` implementing the shared purchase-client contract: `Product.products(for: ["lifetime"])`, `purchase()`, `Transaction.currentEntitlements` on launch/foreground, `Transaction.updates` listener from app start, `.pending` (Ask to Buy) → PENDING, `revocationDate` → REVOKED, verified-owned → OWNED, then the shared mapping into `PurchaseStore`. Restore Purchases button (`AppStore.sync()`), required by App Review.
- Trial: same shared `TrialClock` (7 × 24 h from onboarding completion, clock-rollback high-water mark). Anchor and high-water mark mirrored to Keychain so a reinstall doesn't reset the trial (D4).
- Paywall screen + trial-end card with the same copy as Android, the localised `displayPrice`, and links to the privacy policy and Apple's standard EULA (or a custom one).
- Tests: Xcode `Tarry.storekit` configuration for local purchases (buy, pending, refund, revoke) + shared `EntitlementTest` cases running on iOS. Debug access switch as on Android (`DebugAccess`), debug builds only.

### i7 — Backup portability (S)

Branch `feat/ios-i7-backup`. Same `tarry-backup` v1 file via `fileExporter`/`fileImporter` (`.tarrybackup` UTType exported by the app, gzip JSON content).

**DoD:** a backup made on the Pixel restores on the iPhone and the reverse, with identical Summary totals for a fixture week (automated with a committed fixture both ways + one manual owner check). Note in the copy: backups are files the user moves; nothing syncs.

### i8 — App Store launch (M)

Branch `feat/ios-i8-launch` + `docs/release-ios.md` (owner runbook, like `docs/release.md`).

- Versioning: `MARKETING_VERSION` / `CURRENT_PROJECT_VERSION` in `project.yml`; `CHANGELOG.md` gets an iOS section.
- Release workflow: tag `ios-v<version>` → macOS job archives and uploads to TestFlight using App Store Connect API key secrets (`ASC_KEY_ID`, `ASC_ISSUER_ID`, `ASC_KEY_P8_BASE64`) — owner creates them; agents never see the values.
- App Store Connect (owner, session drafts text): privacy nutrition label (expected "Data Not Collected": owner checks Apple's definitions), age rating, category (Business or Productivity), screenshots (reuse `docs/handoffs/marketing-screenshots.md` approach on simulator), description from `docs/store-listing.md` adapted to iOS, support URL and privacy policy on tarry.me.
- App Review notes for Always location: why background location is core (automatic work-hours timeline during the user's own schedule), how to see it work (demo steps + a short screen recording), that nothing leaves the device. Expect questions here; have the recording ready.
- `docs/privacy-policy.md`: add iOS specifics (Apple geocoder, StoreKit, OpenFreeMap) and keep Android wording intact.
- Marketing site (separate Next.js repo, tarry.me — not in this repo): App Store badge, iOS mention on the homepage and /for/ pages, privacy policy page updated. Write a short `docs/handoffs/web-ios-launch.md` for that repo instead of editing it from here. Optional later: Smart App Banner meta tag.
- TestFlight with the owner's network (most of whom are on iPhone) for at least one week before submitting for review.

## Definition of done (whole project)

- [ ] ADRs 0006 (architecture), 0007 (iOS background capture), 0008 (StoreKit network) merged.
- [ ] Android: all existing tests green at every merge; Pixel install over Play 1.0.1 keeps all data; no behaviour change.
- [ ] Shared golden segmentation cases pass on JVM and iOS simulator.
- [ ] iPhone dogfood: 3+ working days matching the Pixel within the owner's tolerance; all failure modes visible.
- [ ] Backup made on either platform restores on the other with identical totals.
- [ ] Trial, purchase, pending, refund/revoke, restore and reinstall all behave as on Android (StoreKit config + sandbox).
- [ ] VoiceOver labels on all controls, Dynamic Type to the largest accessibility size without truncating totals, contrast per tokens (WCAG 2.2 AA).
- [ ] Only allowed network traffic (check once with a proxy such as Charles or Proxyman on the device: tiles, Apple geocoder, App Store only).
- [ ] App Store approved; listing, privacy policy and tarry.me updated.

## Verification commands

```
# Android + shared (any machine)
./gradlew assembleDebug testDebugUnitTest lintDebug
./gradlew :segmentation:allTests :core-data:allTests :core-domain:allTests
git diff --exit-code core-data/schemas

# iOS (Mac)
./gradlew :core-domain:iosSimulatorArm64Test :core-data:iosSimulatorArm64Test
cd ios && xcodegen generate
xcodebuild -project ios/Tarry.xcodeproj -scheme Tarry -destination 'platform=iOS Simulator,name=iPhone 16' test
xcrun simctl location booted start --speed=15 <lat,lng> <lat,lng> ...   # quick route without a GPX scheme

# Boundary checks
grep -rnE '^import (java|android)\.' */src/commonMain && echo "commonMain is not pure" && exit 1
```

## Known risks / questions

- **Force quit (high).** If iOS 26 won't relaunch a swiped-away app for location events, set-and-forget only holds while the user leaves Tarry in the app switcher. Mitigation: onboarding copy, dead-man notification, honest Gaps. i1 decides whether that's acceptable; the owner signs off.
- **Window start while stationary (medium).** Without alarms, time between window start and first movement relies on the anchor (D6). Usually that time is at home (not billable); confirm in dogfooding.
- **CLMonitor reliability (medium).** Developer reports since iOS 18 describe flaky circular conditions; i1 compares `CLMonitor` with legacy `CLCircularRegion` monitoring and picks the reliable one.
- **Kotlin/tooling versions (medium).** SKIE and Room KMP must support the pinned Kotlin 2.2.10 / AGP 9.4.1. Ask before bumping Kotlin, because it affects the live Android build.
- **Behavioural drift between platforms (medium).** Prevented by sharing logic, golden tests on both targets, and the dogfood comparison. Don't reimplement any shared rule in Swift.
- **App Review on Always location (medium).** Clear purpose strings, demo video, no location use outside the schedule except the low-power wake layer, and say so in the review notes.
- **Geocoder rate limits (low).** Throttling on `MKReverseGeocodingRequest`; batch and back off as the Android worker does.
- **Pro tier later.** The Go server, sync, multi-user and MCP come after iOS. Don't add network code now. The UUID + `updatedAt` + `deleted` model (rule 3) already allows sync later on both platforms.

## Out of scope

Pro tier (sync, accounts, MCP server), Xero direct integration, Live Activities / widgets / App Intents (good follow-ups after launch: Live Activity "Tracking" with Pause/Stop would fit well), iPad and Apple Watch layouts, localisation beyond English, changes to the marketing site repo.

## Where each phase can run (added 2026-12-15)

Kotlin/Native iOS targets and all Xcode work build only on macOS. On Windows, Gradle skips `ios*` targets; commonMain still compiles (so purity is enforced), and JVM/Android tests run. The repo is public, so a `macos-latest` CI job is free and is how iOS targets get compiled from Windows.

| Phase | Windows workstation | Mac / iPhone |
|---|---|---|
| i0 | Draft text | All owner steps |
| i1 | Spike Swift code, scenario checklist, ADR skeleton (optional CI simulator build) | Sign, install, run scenarios A–H |
| i2a | Nearly all; Android suite + JVM goldens | iOS tests via macOS CI |
| i2b | Most; host tests, schema check, Pixel install over Play 1.0.1 | iOS Room/KSP + DAO suite via macOS CI |
| i2c | Most; JVM actuals, CSV golden | iOS actuals via macOS CI |
| i3 | macOS CI job, PrivacyInfo, Info.plist strings, Tokens.swift draft, AGENTS.md rules | XcodeGen project, TarryGraph + SKIE, run on device |
| i4 | Shared enum/PingSource additions, `scripts/trace-to-gpx` | All Swift platform code, dogfooding |
| i5 | String extraction | Everything else |
| i6 | ADR 0008, `StorePurchase` refactor | StoreKit client, sandbox |
| i7 | Shared codec fixture tests (JVM) | iOS round-trip |
| i8 | Runbook, privacy policy, listing copy, review notes, release workflow YAML | Archive, TestFlight, screenshots, review |

Order: master plan PR → owner starts i0 → version checks (SKIE vs Kotlin 2.2.10, Okio native gzip, KMP Android plugin host tests) → i1 spike (code here, run on iPhone) → i2a here while the spike runs → i2b/i2c after ADR 0007 confirms iOS is viable → Mac from i3.
