# DiffEverything Android

[![Android checks](https://github.com/ChidcGithub/DiffEverything-Android/actions/workflows/ci.yml/badge.svg)](https://github.com/ChidcGithub/DiffEverything-Android/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/ChidcGithub/DiffEverything-Android?label=Android)](https://github.com/ChidcGithub/DiffEverything-Android/releases/latest)

Find out what changed in an app update, from permissions and components to individual files inside the APK. Save a snapshot of all visible apps and compare it with your device later to see what was installed, removed, or updated.

The [DiffEverything](https://github.com/ChidcGithub/DiffEverything) Rust engine runs on your device. The native Android interface uses Kotlin, Jetpack Compose, and Material 3 Expressive. The [Android app](version.txt) and the [bundled engine](engine/upstream.json) have separate version numbers.

![Quick comparison, changes between two device snapshots, and changes inside an Android manifest](docs/android.png)

## Install

[Download the latest signed APK](https://github.com/ChidcGithub/DiffEverything-Android/releases/latest) for **64-bit Android 8.0 (API 26) or later**. The app interface is currently in Simplified Chinese.

| APK suffix | Choose it for |
| --- | --- |
| `arm64-v8a.apk` | Most Android phones and tablets |
| `x86_64.apk` | Intel or AMD emulators and compatible devices |
| `universal.apk` | Either of the two architectures above, at a larger download size |

Install the new APK over your existing copy to keep your snapshots and history. Both versions must use the same signing key. Uninstalling removes local records and archived APKs, so export anything you want to keep first.

To verify a download, compare its SHA-256 hash with the entry in `SHA256SUMS.txt`. You can also run `apksigner verify --print-certs` on the APK and compare the certificate digest with the [published signing fingerprint](signer-sha256.txt).

## Compare apps

### Inspect an update

1. Before updating, save the installed version from the app list or create a device snapshot that retains APKs.
2. After updating, choose the app on the comparison screen and select its saved version on the other side. You can also share an APK from a file manager to match it with an installed app by package name.
3. Review changes to the signature, permissions, components, split APKs, and size. Open the file report to inspect changes inside the packages.

### Track changes across the device

Save a snapshot, then compare it with the current device or with another snapshot. Filter by added, changed, or removed apps. Reverse the comparison to see what changed in the opposite direction.

| Snapshot mode | What it stores | When to use it |
| --- | --- | --- |
| Metadata | Version, signing information, permissions, components, and app state | Routine checks with minimal storage |
| Checksums | Metadata and SHA-256 hashes of the base APK and each split | Detecting file changes even when the version stays the same |
| Retain APKs | Metadata, checksums, and copies of all readable APKs and splits | Inspecting package contents after an update |

Comparing files inside two packages requires both APKs. The app flags incomplete reads and treats missing checksums as unknown. Identical APKs share storage, but a full archive can still use several gigabytes. Save a single app version if you only need to track one app.

## Files, tools, and reports

- Compare files, directories, pasted text, shared items, or remote inputs. Long-press the launcher icon to jump to app comparison, text comparison, or snapshots.
- View differences side by side, jump between changes, search a report, or add it to favorites.
- Explore image heatmaps, page-by-page PDF comparisons, offline English and Simplified Chinese OCR, Git history, checksums, and benchmarks. The tools screen includes seven offline examples.
- Merge three versions, preview directory synchronization, or create and apply patches with Rust HDiff, HDiffPatch, and BSDiff. Review the plan before confirming a mirror operation, which deletes files found only at the destination. Patches write to a copy by default.
- Export JSON, Markdown, HTML, unified diff, plain text, ANSI, or PDF. For sessions that support desktop handoff, unpack the exported ZIP and run `diff-everything --load-session session.json`. Check whether the archive contains private inputs before sharing it.

## Permissions and platform support

- `QUERY_ALL_PACKAGES` lets the app list packages visible to the current Android user. Profiles and device policies can restrict visibility. Snapshots work without root and exclude other apps' private data, including messages, accounts, and databases.
- Android's system picker grants access to selected files and folders. Local comparisons and OCR work offline.
- `INTERNET` enables remote inputs. Android 17 may also request `ACCESS_LOCAL_NETWORK` for local network hosts. Protocol support depends on the server and network configuration.
- Android uses native reports and the system share sheet for interactive tasks. Use the desktop CLI for terminal sessions, Windows-specific Kaspersky commands, and external desktop programs. The About screen lists the installed engine build, supported formats, and licenses.

## Build and release

The [build guide](docs/BUILD.md) covers both architectures, testing, signing, and engine updates. The repository stores the upstream commit, Android patches, and a lockfile. Run `python3 tools/sync_engine.py` to prepare the Rust workspace.

- [Android checks](https://github.com/ChidcGithub/DiffEverything-Android/actions/workflows/ci.yml) runs release tests, verifies the pinned sources, and runs Android unit tests and lint on pushes and pull requests to `main`.
- [Android release](https://github.com/ChidcGithub/DiffEverything-Android/actions/workflows/release.yml) is scheduled to check upstream hourly. Changes to the engine trigger an Android patch version bump, a signed build, and a GitHub release. Documentation and social preview updates alone do not trigger a release.
- Push a `vMAJOR.MINOR.PATCH` tag to release a specific Android version. The workflow also supports manual sync, patch releases, and signed builds without publication.

## License

DiffEverything Android is available under the [MIT License](LICENSE). The engine and dependencies retain their respective licenses. Open the About screen for third-party notices.
