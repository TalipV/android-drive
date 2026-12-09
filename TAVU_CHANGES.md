# Changes against upstream Proton Drive

This file lists every place where this fork (Proton Drive TAVU) differs from the original Proton
Drive for Android. Keep it complete: every change to upstream files or new file is recorded here
in the same commit. In the code, our changes are marked with `TAVU:` comments, so
`git grep -n "TAVU"` finds them.

## Upstream base

| | |
|---|---|
| Upstream repository | https://github.com/ProtonDriveApps/android-drive |
| Base tag | `3.4.0` (also the newest commit of upstream's `main`) |
| Base commit | `51fa6fe5` (2026-11-27) |
| Upstream version | 3.4.0 (versionCode 581 by upstream's formula in the public repository) |

Full diff against upstream: `git diff 51fa6fe5 main`.

When a new upstream release is merged, update this table and check every entry below against the
new upstream code.

## 1. Own app identity (installs next to the original app)

- `app/build.gradle.kts`, flavor `prod`: `applicationIdSuffix = ".tavu"`, so the package is
  `me.proton.android.drive.tavu`. The `namespace` is unchanged.
- `app/src/prod/res/values/strings_tavu.xml` (new): `app_name` is "Proton Drive TAVU" (overrides
  upstream's string, which is not touched).

## 2. Versioning

- `app/build.gradle.kts`: `tavuVersion` (own counter) as `versionNameSuffix` of `prod`
  (`3.4.0.1`); `tavuUpstreamVersionCode` (581) instead of the commit count; `versionCode` in CI =
  `tavuUpstreamVersionCode * 1000 + run number`; new BuildConfig field `UPSTREAM_VERSION_NAME`.
  `APP_VERSION_HEADER` is unchanged (upstream version).
- `app/src/main/kotlin/me/proton/android/drive/network/DriveApiClient.kt`: the user agent has the
  upstream version.

## 3. Release signing

- `app/build.gradle.kts`: signing config `tavuRelease` from the environment variables
  `TAVU_KEYSTORE_FILE`, `TAVU_KEYSTORE_PASSWORD`, `TAVU_KEY_ALIAS`, `TAVU_KEY_PASSWORD`; without
  them `release` uses the debug keystore as upstream does.

## 4. New files

- `.github/workflows/build.yml`: builds `prodRelease`; pushes to `main` refresh the prerelease
  `latest`.
- `CLAUDE.md`, `TAVU_CHANGES.md`.

## 5. Missing upstream file

- `app/src/release/kotlin/me/proton/android/drive/usecase/GetFileLoggerTree.kt` (new): upstream's
  release version is not in the public repository, because `app/.gitignore` excludes the folder
  (add changes there with `git add -f`). Ours does nothing; the app calls it only in debug and
  alpha builds.

## 6. Second source for build plugins

- `settings.gradle.kts`: `mavenCentral()` in addition to the Gradle plugin portal. The portal
  repeatedly failed to deliver Proton's `include-core-build` plugin to CI.

## 7. Memory split of the CI build

- `.github/workflows/build.yml`: 10 GB heap for Gradle (R8 runs in it; upstream's
  `gradle.properties` has 7 GB) and at most 3 GB for the Kotlin daemon. Set only in CI,
  `gradle.properties` is unchanged.
- Why: the first build took 66 minutes, 52 of them in R8 (`minifyProdReleaseWithR8`). Measured on
  2026-12-03 with these values: 15.5 minutes, about 6 of them in R8 (one run, no build cache).
- It is tight: the 16 GB runner had only about 0.5 GB left at the worst moment. If builds get slow
  or run out of memory, adjust the values, use a larger runner or switch R8 off.

## 8. Update check

- Whenever the main screen comes to the front, the app reads the title of our GitHub release `latest`
  in the background (at most every 5 minutes). If that version is newer than the installed one, a dialog
  locks the app until that version is skipped ("Skip this version"; the next newer release shows
  the dialog again) or installed; "Open download page" keeps it open. Errors (e.g. offline) show nothing. Only the main screen is locked.
- `app/src/main/kotlin/.../tavu/update/TavuUpdateCheck.kt` (new, same file in all TAVU apps),
  `res/values*/strings_tavu_update.xml` (new), provider in `AndroidManifest.xml`.
- It needs a public repository and the release title "TAVU <version> (...)" that the CI writes. If
  the repository becomes private, the check finds nothing without any message.

## 9. Moving shows at once (since 3.4.0.4)

Upstream moves in a background worker; the folder list changed only when the server had answered,
which can take half a minute, so a move looked like it had not worked.
- After "Move" the items leave the old folder at once and a toast says "Moved to "<folder>"". When the
  worker is done they are in the new folder; on failure they come back and a dialog that must be
  confirmed says so (in addition to upstream's error message).
- `drive/files/domain/.../tavu/TavuPendingMoves.kt` (new): the items being moved, `showError`.
- `app/.../ui/viewmodel/MoveToFolderViewModel.kt` (`confirmMove`), `app/.../ui/viewmodel/FilesViewModel.kt`
  (`driveLinks` hides them), `drive/files/data/.../move/worker/MoveFileWorker.kt` (done / failure).
- `app/.../tavu/TavuErrorDialogActivity.kt` (new, in `AndroidManifest.xml`), strings
  `res/values*/strings_tavu.xml` (new).
- Since 3.4.0.5: the move worker is expedited on Android 12+ (`MoveFileWorker.getWorkRequest`), so it
  starts at once instead of when Android likes. It logs how long it waited to start and how long the
  move took ("TAVU move started ... ms after confirming", "TAVU move of ... took ... ms").
  Refreshing the folders afterwards was already there: upstream wraps the move in `updateEventAction`,
  which fetches the server's changes right after it.
