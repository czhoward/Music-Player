# Music Player Modernization Handoff

## Intent

Bring this Android music player up to current standards while keeping the core listening experience stable. The work is intended to modernize the codebase, reduce legacy compatibility debt, add missing regression coverage, and simplify the implementation where possible.

The current scope is broader than bug fixes alone. A support-floor change is acceptable if it unlocks meaningful cleanup and reduces long-term maintenance cost.

## What Has Already Been Done

- Implemented an explicit backup policy: cloud backup is disabled, device-to-device transfer includes shared preferences and the Room database, SAF permissions use a separate excluded preference file, and stale SAF grants are cleared before scanning.
- Added a real fallback notification for the `MediaSessionService` foreground-service start-not-allowed case instead of leaving the previous TODO path.
- Centralized notification construction in `NotificationHelper` so the permission, scanner, and fallback notifications share one builder path.
- Removed the custom Room query executor from `SongsDatabase` and deleted the now-unused `MyExecutor` singleton.
- Added JUnit coverage for moving queued list items before earlier and later targets in `MutableListTest`.
- Added a Robolectric test for `MediaItemProvider` root construction and its pre-reload readiness contract.
- Fixed `MediaItemProvider.reload()` so a build failure remains `STATE_ERROR` instead of being overwritten by `STATE_INITIALIZED`.
- Replaced `MediaItemProvider`'s private executor with a serial IO coroutine scope; `PlaybackService.onDestroy()` closes the scope while allowing launched work to drain.
- Moved periodic sleep-timer seconds from EventBus to lifecycle-collected `StateFlow`; kept expiry as a one-shot EventBus event to avoid replaying a stale finish signal.
- Audited EventBus use: playlist, track, and fragment refreshes remain one-shot invalidations; recurring timer state is now modeled explicitly.
- Added Robolectric coverage for empty and seeded-Room library reloads, `PlaybackService.onCreate()` initialization, and fallback notification delivery when foreground start is blocked.
- Added player-level Robolectric coverage for inserting a new next item, moving an existing queued item, and preserving next-item behavior under a deterministic shuffle order.
- Added a controlled API 36 Robolectric MediaStore scan test covering track, artist, album, genre, and all-tracks playlist persistence.
- Extended the MediaStore scan regression test to verify excluded-folder tracks are omitted, manually removed tracks stay in the library but out of the all-tracks playlist, and scan callbacks preserve their two-stage order.
- Added Room-backed `AudioHelper` coverage proving playlist-specific removal preserves the library track.
- Added Room-backed playlist deletion coverage proving playlist rows and playlist tracks are removed without deleting the library copy.
- Added queue persistence coverage proving reset replaces stale items and stores the selected current track and resume position.
- Set the minimum supported Android version to Android 16/API 36, removed `WRITE_EXTERNAL_STORAGE` and the old storage-permission selector, and removed unreachable pre-Android-10/11 MediaStore, file-delete, filename-rename, and SAF fallback paths.
- Upgraded Robolectric to 4.17 for API 36, aligned manifest-backed tests to API 36, and configured the Java 21 module opens required by Robolectric. The API-36 MediaStore scan fixture now uses a test provider compatible with Robolectric's `FakeMediaProvider`.
- Removed five lint-baseline entries made obsolete by the API-36 floor.
- Added regression coverage for `AudioHelper.getQueuedTracksLazily()` emitting the current track before the full ordered queue, with saved position and worker-thread callbacks.
- Released `maybePreparePlayer()`'s in-progress guard after its initial prepare callback so an empty library does not permanently block retries; added a Robolectric regression test that passes under Java 21.
- Merged the obsolete `mipmap-anydpi-v26` folder into `mipmap-anydpi` and removed the 95 density-specific launcher bitmaps that the adaptive icons always shadow at API 36. All three variants rebuilt from scratch and lint passes. After resource deletions, run with `--rerun-tasks` once, since a stale generated R class produces misleading `Unresolved reference 'mipmap'` errors.
- Refreshed four stale lint-baseline records for the version catalog's moved path and updated lint messages; no dependency or SDK versions were changed.
- Removed the inert `requestLegacyExternalStorage` flag, reviewed manifest permissions and exported components, and removed the legacy storage permission after the API-36 support-floor decision.
- Converted source-track loading in `TracksActivity` to lifecycle-owned IO coroutine work, keeping adapter updates and placeholder state on the main dispatcher.
- Converted `TracksActivity`'s file-to-playlist validation, MediaStore/Room lookup, and playlist insert to lifecycle-owned IO; retained the existing path-rescan callback.
- Converted third-party URI track resolution to a cancellable suspend lookup on IO, consumed by `TrackActivity`'s lifecycle scope.
- Moved track-deletion Room cleanup and legacy file deletion to lifecycle-owned IO; kept recoverable MediaStore permission requests and UI/player callbacks on main.
- Converted `PlaylistsAdapter`'s delete-files track lookup to the host Activity lifecycle scope before entering the shared deletion flow.
- Converted album, artist, and genre deletion lookups and category-row Room deletes to host Activity lifecycle IO, keeping adapter mutations on main.
- Replaced `SimpleMediaScanner`'s background-thread helper with a scanner-owned IO coroutine scope, preserving its application lifetime and worker-thread callback contract.
- Converted the direct Room-backed loads in the Albums, Artists, Folders, Genres, and Playlists pager views to the hosting Activity's lifecycle scope with IO queries and main-thread rendering.
- Converted `SimpleControllerActivity.refreshQueueAndTracks()` to fetch queue tracks in `Dispatchers.IO` and resume player updates from the Activity lifecycle scope.
- Removed the redundant `ensureBackgroundThread` wrapper from player preparation because `AudioHelper.getQueuedTracksLazily()` already owns background dispatch.
- Removed stale `ensureBackgroundThread` imports from `Activity.kt` and `SimpleControllerActivity.kt` after their prior coroutine conversions.
- Replaced `TrackActivity`'s blocking Glide `FutureTarget.get()` path with an asynchronous `CustomTarget` request managed by the Activity's Glide request manager.
- Added lifecycle-owned IO artwork lookups for Activity, adapter, and `CurrentTrackBar` callers; the view unwraps themed contexts and retains a generic fallback when no app Activity is available.
- Removed unused generic `Context` category-art callbacks; Activity and adapter callers use lifecycle-owned overloads.
- Replaced the sole AutofitTextView use with native `TextView` autosizing and removed its dependency and license flag.
- Audited remaining `ensureBackgroundThread` calls; retained only the generic Context artwork fallback and owner-agnostic two-stage queue loader, with the latter's callback contract covered by a regression test.
- Reviewed the deprecated shuffle-order workaround; AndroidX Media issue 325 remains open, so the tested ExoPlayer-specific implementation stays until a public `Player` API exists.
- Replaced `SimpleMediaController`'s single-thread executor and blocking controller-future reads with completion listeners; callbacks now wait for an available connected controller, and releasing before first acquisition is safe.
- Added `addListenerWithResult` and a regression test proving callbacks run only after their future completes.
- Removed eager application-start controller acquisition. Activities and widget actions acquire the process-wide controller on demand; the Application observes process stop to release it.
- Consolidated album, artist, and genre contextual-action dispatch in `BaseMusicAdapter`, preserving each adapter's category-specific delete flow.
- Consolidated shared track contextual-action dispatch across `TracksAdapter`, `TracksHeaderAdapter`, and `AlbumsTracksAdapter`; playlist-only removal remains track-list-specific.
- Consolidated normalized title filtering for the Albums, Artists, Folders, Genres, and Playlists fragments in `MyViewPagerFragment`.
- Preserved no-selection and unknown-action no-op behavior in shared adapter dispatch; normalized filtering avoids unsafe collection casts.
- Consolidated selected-row removal in track and mixed album/track adapters, sorting and validating captured adapter positions before mutating the list.
- Converted the artist-album load in `AlbumsActivity` from `ensureBackgroundThread` plus `runOnUiThread` to `lifecycleScope` and `Dispatchers.IO`, so work is canceled with the Activity.
- Converted source-track loading in `TracksActivity` to lifecycle-owned IO coroutine work, keeping adapter updates and placeholder state on the main dispatcher.
- Converted queue-to-playlist Room insertion in `QueueActivity` to lifecycle-owned IO work.
- Converted `SimpleControllerActivity.refreshQueueAndTracks()` to fetch queue tracks in `Dispatchers.IO` and resume player updates from the Activity lifecycle scope.
- Converted `MainActivity`'s M3U parsing and playlist database insert to lifecycle-owned IO work, then handles the result and fragment refresh on main.
- Converted `TracksFragment`'s Room-backed track query to the owning Activity's lifecycle scope, keeping custom-view updates on main.
- Added `awaitFolderTracks()` to bridge the callback-based folder scanner to suspension; `MainActivity` and `TracksActivity` now await folder results in lifecycle scopes and perform playlist writes/refresh queries on IO.
- Converted the shared add-to-playlist Room insert and playlist-row deletion to Activity lifecycle IO; adapter selection reads for queue/properties actions now stay on main.
- Moved polymorphic selected-track resolution in `BaseMusicAdapter` to lifecycle-owned IO, then dispatched share/dialog/player UI actions on main.
- Moved `TracksHeaderAdapter`'s album lookup to the Activity lifecycle IO scope while keeping artwork loading on its existing callback path.
- Moved track-deletion selection and row-position snapshots in both track adapters back to main before the existing MediaStore deletion workflow.
- Removed redundant background-thread wrappers from `TracksAdapter` and `TracksHeaderAdapter` deletion callbacks; the shared Activity flow owns IO and main-thread permission handling.
- Consolidated repeated category-adapter row background, selection, title-highlighting, and quantity-label binding in `BaseMusicAdapter`.
- Converted `AlbumsTracksAdapter`'s album-track lookup and deletion setup to host Activity lifecycle IO after snapshotting selection and items on main.
- Moved album, artist, and genre deletion selection/position snapshots to main before their existing track/database deletion work.
- Converted `SelectPlaylistDialog`'s playlist query to the host `BaseSimpleActivity` lifecycle scope and IO dispatcher.
- Converted `NewPlaylistDialog` duplicate-title checks and Room create/rename operations to lifecycle-owned IO while keeping dialog feedback on main.
- Kept `ExportPlaylistDialog` callbacks on main for picker/file-stream work and moved its export-path preference update to lifecycle IO.
- Moved `EditDialog`'s Room track-info and tag writes to lifecycle-owned IO; recoverable permission requests start on main, and file rename remains callback-driven.
- Converted `TracksAdapter` playlist removal and reorder persistence to lifecycle-owned IO, while keeping selected-item snapshots and adapter mutations on main.
- Consolidated album, artist, and genre deletion confirmation, IO lookup, and selected-row removal in `BaseMusicAdapter`.
- Reformatted a long `AlbumHeader` constructor call in `TracksActivity` to satisfy Detekt.
- Compiled the `coreDebug`, `fossDebug`, and `gplayDebug` variants successfully.
- Ran lint successfully for all three debug variants and Detekt successfully across 107 Kotlin files.
- Ran the core JVM/Robolectric unit tests successfully. Split the long `SimpleMediaScannerTest` method so Detekt passes, and re-ran Detekt and core lint successfully.
- Verified the final patch with `git diff --check`.
- Revalidated this UI cleanup with core Kotlin compilation, Detekt, core lint, and the core JVM/Robolectric unit tests.
- Revalidated shared selected-row removal with core Kotlin compilation, Detekt, core lint, and the core JVM/Robolectric unit tests.
- Kept the app single-module: current playback, storage, and UI code share Android-specific APIs without a stable platform-independent domain boundary.

## Current Working Tree

The earlier modernization work is committed. Check `git status` for subsequent changes.

## Environment and Validation Notes

- JDK 21 is installed at `/usr/lib/jvm/java-21-openjdk-amd64`; set `JAVA_HOME` to it for builds and API 36 Robolectric tests. The default `java` is JDK 25. Module-open test flags are configured in `app/build.gradle.kts`.
- `ANDROID_HOME` is `/home/colin/android-sdk`; the API 36 platform, Build-Tools 36, emulator, and an API 36 x86_64 system image are installed.
- The physical host has ample RAM and disk space. The `music-api36` AVD boots with KVM; if an existing session has not picked up `kvm` group membership, start a fresh login session or run the emulator from a `newgrp kvm` shell. A headless launch can use `-no-window -gpu swiftshader_indirect -no-audio -no-snapshot-save -accel on`.
- On 2026-11-06, `:app:assembleCoreDebug` succeeded with JDK 21, and the debug APK installed and launched on `music-api36`.
- Lint passes for all three debug variants with the refreshed baseline; core reports 13 warnings and FOSS/GPlay report 15 each. The baseline filters 5 errors and 194 warnings, with no stale entries.
- The tests cover list movement, player-level next-item insertion/reordering including shuffle order, future and folder-callback completion, sleep-timer state, provider root construction and empty/seeded-Room reloads, service `onCreate()` initialization, fallback notification delivery, and a controlled populated MediaStore scan. The folder bridge ignores callbacks after cancellation, but the external rescan itself is not cancellable.
- On 2026-11-06, an API 36 emulator smoke test granted audio and notification permissions, indexed a generated WAV, and started playback in the app. Android reported the playback service foreground with media playback type and a media notification; playback remained foreground after Home, and media-key pause and resume worked while the launcher was visible. A second indexed WAV was added by the app's rescan (All tracks increased from one to two). No app crash was observed.
- That smoke test did **not** exercise Android denying a foreground-service start: playback entered the foreground while the app was visible, and the background pause/resume reused that foreground service. It also did **not** verify the manual filesystem fallback: the emulator indexed the second `adb push` before the app rescan.
- On 2026-11-16, an API 36 emulator attempt to exercise the denial remained exempt: a background media-button start was allowed for `MEDIA_BUTTON`, and a widget play action was allowed under the MediaSession `GET_EXTRA_BINDER` temporary allowlist. Neither attempt invoked the fallback callback or posted its notification, so neither counts as denial-path coverage.
- On 2026-11-16, the isolated-UID driver successfully exercised the denial path on API 36. It connects to the player and prepares a track, waits 15 seconds for the initial temporary allowlist to expire, backgrounds itself, then sends a debug-only custom session command. The runner uses the emulator's sticky process-unfreeze control so the background driver can deliver the delayed command; the target delays `play()` another 15 seconds so the command callback's temporary allowance also expires. The runner asserts both Android's `Background started FGS: Disallowed ... code:DENIED` log and fallback notification ID 42. The driver and emulator-only runner are under `tools/fgs-test-driver/`; reproduce with `FGS_TEST_RESET_APP_DATA=1 ./tools/fgs-test-driver/run-device-test.sh` after booting an API 36 emulator. The environment variable is required because the runner clears the debug app's data.
- On 2026-11-19, the manual filesystem fallback was exercised on an API 36 emulator with `READ_MEDIA_AUDIO` granted. A valid WAV remained in shared `Music` storage while its MediaStore row was omitted using a controlled test setup. The app's actual scanner did not enumerate that unindexed file (`File.listFiles()` exposed only the indexed fixture and `.thumbnails`), did not insert it into Room with `FLAG_MANUAL_CACHE`, and therefore did not recover it. This is a failed validation of the current raw-path fallback, not a passing scan. Under API 36 scoped storage, arbitrary unindexed shared audio is not reliably visible to this traversal.

## Recommended Next Steps

1. [x] Add repeatable device-level coverage for Android denying a background foreground-service start and verify the fallback notification. The separate-UID driver and emulator runner are in `tools/fgs-test-driver/`; the debug-only custom session command delays playback until its callback allowance expires, and the runner checks both the denial log and notification ID 42 on API 36.
2. Retain the generic Context artwork fallback for callers without an Activity owner and the tested `AudioHelper.getQueuedTracksLazily()` callback contract; revisit only if their ownership model changes.
3. EventBus audit complete: retain the non-sticky one-shot invalidations for now. `MainActivity` is the sole subscriber, and replacing these with a replaying state-holder would change delivery semantics; recurring timer state already uses `StateFlow`.
4. Retain the tested ExoPlayer shuffle-order workaround until AndroidX Media exposes shuffle-order control through `Player` (issue 325 remains open).
5. [x] Removed the manual raw-filesystem fallback. Added a one-folder, user-granted SAF flow with persistable URI permission, recursive `DocumentFile` scanning, Room caching, stable SAF track IDs, SAF playback URIs, and SAF-aware deletion.
6. [x] Lint warnings and the localization/flavor audit were reviewed. Removed all 56 unused `rename_song_error` translations and the orphan `show_donate_in_about` flavor override. Retained `hide_google_relations` and `pretend_thank_you_installed`: the former is used directly by the app, and the latter is read by Fossify Commons.
7. Dependency review complete: retain `EventBus` for non-sticky app invalidations and `jAudioTagger` for embedded-tag editing across supported audio formats; revisit only if a concrete replacement preserves those contracts.

## Open Decisions

- **Unindexed audio access:** Resolved with a one-folder SAF flow. Users select the folder once in Settings, the persistable read/write URI permission is retained, and SAF tracks are recursively scanned and cached.
- **Backup policy:** Resolved. Cloud backup is disabled; device-to-device transfer includes shared preferences and the Room library database. The SAF URI preference uses a separate shared-preferences file and is excluded from both modern and legacy backup rules.
- **Localization and flavor overrides:** Resolved. `rename_song_error` and all 56 locale entries were removed because no call site exists. `show_donate_in_about` was removed because it is neither referenced by app code nor by the current Commons dependency. `hide_google_relations` remains because app menus/About content read it. `pretend_thank_you_installed` remains because Fossify Commons reads it.
- **Dependency upgrades:** Continue deferring upgrades until a concrete compatibility/security need is identified; any replacement for EventBus or jAudioTagger must preserve their documented contracts.
- Artwork fallback, queue callback contract, EventBus invalidations, and the ExoPlayer shuffle-order workaround remain deliberate retain-until-triggered decisions; revisit only if their ownership model or the upstream public API changes.

## Planned Modernization TODO

### P0: Stabilize and Validate

- [x] Get Android SDK configuration working on the new OS.
- [x] Compile `coreDebug`, `fossDebug`, and `gplayDebug` successfully.
- [x] Run lint for all three debug variants and Detekt.
- [x] Add initial queue-order primitive tests.
- [x] Add a Robolectric test for provider root construction and pre-reload readiness.
- [x] Cover successful empty-library reload and playback-service `onCreate()` initialization.
- [x] Verify a seeded Room track is published by provider reload.
- [x] Add player-level queue insertion and reordering tests.
- [x] Add a controlled Robolectric MediaStore scan test for imported library metadata and playlist persistence.
- [x] Verify scanner handling of excluded folders, manual all-tracks playlist removals, and two-stage callback order.
- [x] Verify removing a track from a user playlist preserves its library entry.
- [x] Verify deleting a playlist removes its playlist tracks while preserving library tracks.
- [x] Verify queue reset replaces stale entries and persists the current track position.
- [x] Cover `AudioHelper.getQueuedTracksLazily()` callback order, saved position, and worker-thread delivery.
- [x] Refresh four stale lint-baseline records to match the current version-catalog path and lint messages.

### P1: Remove Legacy Surfaces

- [x] Revisit `SimpleMediaController` and remove its dedicated controller-acquisition executor.
- [x] Replace the media provider's executor with service-lifecycle-scoped coroutine work.
- [x] Move recurring sleep-timer updates to lifecycle-collected state while retaining expiry as a one-shot event.
- [x] Audit EventBus flows; keep one-shot refresh events and migrate recurring timer state.
- [x] Add deterministic regression coverage for the current shuffle-order next-item workaround.
- [x] Convert `AlbumsActivity`'s artist-album loading to lifecycle-owned IO work.
- [x] Convert `TracksActivity`'s source-track loading to lifecycle-owned IO work.
- [x] Convert `TracksActivity`'s file-to-playlist validation and database work to lifecycle-owned IO.
- [x] Convert third-party URI track lookup to a lifecycle-owned suspend IO operation.
- [x] Move track-deletion database and legacy file work to lifecycle-owned IO while keeping permission UI on main.
- [x] Resolve playlist tracks on IO before entering the shared deletion flow.
- [x] Move the application-owned media scanner from `ensureBackgroundThread` to an owned IO coroutine scope.
- [x] Convert `SimpleControllerActivity`'s queue refresh query to lifecycle-owned IO work.
- [x] Remove redundant player-preparation worker dispatch when delegated queue loading already runs in the background.
- [x] Convert `QueueActivity`'s queue-to-playlist Room write to lifecycle-owned IO work.
- [x] Convert `MainActivity`'s M3U import processing to lifecycle-owned IO work.
- [x] Convert `TracksFragment`'s Room-backed track query to the owning Activity lifecycle scope.
- [x] Bridge folder-track callbacks to suspension and convert MainActivity/TracksActivity folder-playlist flows.
- [x] Move shared playlist inserts and playlist-row deletion to lifecycle-owned IO; keep adapter selection reads on main.
- [x] Keep adapter-owned queue/properties selection and share-intent operations on main.
- [x] Resolve polymorphic selected-track queries on IO before dispatching adapter player/share/properties actions.
- [x] Keep album/artist/genre deletion selection and adapter-position snapshots on main.
- [x] Move album/artist/genre deletion queries and category-row Room deletes to lifecycle-owned IO.
- [x] Move TracksAdapter playlist removal and reorder Room writes to lifecycle-owned IO.
- [x] Snapshot track-deletion selection and row positions on main before the MediaStore deletion workflow.
- [x] Remove redundant background-thread wrappers from track-adapter deletion callbacks.
- [x] Convert AlbumsTracksAdapter album-track lookup to lifecycle-owned IO after snapshotting selection and items on main.
- [x] Move the TracksHeaderAdapter album lookup to lifecycle-owned IO.
- [x] Move `SelectPlaylistDialog`'s Room query into the host Activity lifecycle scope.
- [x] Move playlist create/rename database work into the dialog Activity lifecycle scope.
- [x] Keep export callbacks on main and move export-path persistence to lifecycle IO.
- [x] Move edited-song Room metadata and tag writes to lifecycle-owned IO; start the recoverable permission flow on main.
- [x] Convert Albums, Artists, Folders, Genres, and Playlists pager queries to their hosting Activity's lifecycle scope.
- [x] Move Activity-owned artwork lookup and bitmap extraction to lifecycle-owned IO while retaining the generic Context fallback.
- [x] Audit remaining background-thread helpers; retain only callback utilities without a single lifecycle owner.
- [x] Audit `EventBus` usage; retain the non-sticky one-shot invalidations because `MainActivity` is the sole lifecycle-bound subscriber and these events should not replay. Sleep-timer display state remains in `StateFlow`, with expiry as a one-shot event.
- [x] Review the deprecated shuffle-order workaround; retain it until AndroidX Media issue 325 is resolved with a public `Player` API.

### P2: Simplify App Behavior

- [x] Audited localization and flavor resource overrides; removed unused `rename_song_error` and `show_donate_in_about`, while retaining the app/Commons-supported Google-relations and thank-you overrides.
- [x] Remove or isolate storage and permission compatibility that is no longer needed after the support-floor decision.
- [x] Define explicit backup rules: keep `allowBackup=true`, disable cloud backup, enable device-to-device transfer, include shared preferences and the Room database, and exclude the SAF grant preference.
- [x] Store the SAF tree URI in `saf_access` shared preferences instead of the general app preferences so modern and legacy backup rules can exclude it.
- [x] Validate SAF persisted read grants before each SAF scan; clear stale URI state and rely on the startup MediaStore/SAF rescan if the grant was not restored.
- [ ] Device-smoke-test backup/restore behavior and verify that cloud backup stays excluded, device transfer restores settings/database, stale SAF grants are cleared, and a MediaStore/SAF rescan repairs derived state.
- [x] Review the manifest for obsolete permissions, exported declarations, and legacy compatibility flags.
- [x] Consolidate shared category-row title, selection, and quantity-label binding in the base music adapter.
- [x] Consolidate category-adapter deletion confirmation, IO lookup, and selected-row removal.
- [x] Reduce UI duplication in adapter action dispatch/removal and shared fragment title filtering.
- [x] Tighten the startup path so the app controller lifecycle is easier to reason about.

### P3: Dependency and Architecture Cleanup

- [x] Replace AutofitTextView with platform autosizing and remove its dependency and license entry.
- [x] Evaluate `EventBus` and `jAudioTagger`; retain them for non-sticky invalidations and embedded-tag editing, respectively, until a replacement preserves those contracts.
- [x] Keep the app single-module for now: current features share Android-specific playback, storage, and UI APIs, and no stable platform-independent domain boundary justifies a split yet.
- [x] Improve test coverage for database, playback, and library scanning logic.

## Useful Files to Resume From

- `app/build.gradle.kts`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/res/xml/backup_rules.xml`
- `app/src/main/res/xml/data_extraction_rules.xml`
- `app/src/main/kotlin/org/fossify/musicplayer/App.kt`
- `app/src/main/kotlin/org/fossify/musicplayer/helpers/NotificationHelper.kt`
- `app/src/main/kotlin/org/fossify/musicplayer/playback/PlaybackService.kt`
- `app/src/main/kotlin/org/fossify/musicplayer/playback/player/SimpleMusicPlayer.kt`
- `app/src/test/kotlin/org/fossify/musicplayer/playback/player/SimpleMusicPlayerTest.kt`
- `app/src/main/kotlin/org/fossify/musicplayer/helpers/SimpleMediaController.kt`
- `app/src/main/kotlin/org/fossify/musicplayer/databases/SongsDatabase.kt`
- `gradle/libs.versions.toml`

## Suggested Resume Command Sequence

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew --no-daemon --max-workers=1 -Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs='-Xmx1024m -Dfile.encoding=UTF-8' :app:compileCoreDebugKotlin
```

For analysis, run one task at a time with the same options, for example `:app:detekt` or `:app:lintCoreDebug`. The SDK is available at `/home/colin/android-sdk`; set `ANDROID_HOME` to that path if it is not already exported in the shell.
