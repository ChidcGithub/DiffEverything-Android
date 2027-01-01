# Building DiffEverything Android

## Prerequisites

The release workflow uses Ubuntu 24.04, JDK 17, Python 3.12, Rust 1.100.1, Android SDK 37.2, Build Tools 37.0.0, NDK 25.1.8937393, and CMake 3.22.1. Install Git, curl, Perl, Make, rustup, and the Android SDK command-line tools. Set `ANDROID_HOME` to the SDK directory and add `sdkmanager` to your path. The Gradle wrapper pins the distribution and its checksum.

## Build from a clean checkout

Run the following commands from the repository root. The first build downloads upstream sources, dependencies, and toolchains. The engine, OCR executable, and patch utilities are built from source. Generated native libraries and SDK files stay out of Git.

```bash
sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "ndk;25.1.8937393" "cmake;3.22.1"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/25.1.8937393"
export RUSTUP_TOOLCHAIN=1.100.1
rustup toolchain install "$RUSTUP_TOOLCHAIN" --profile minimal
rustup target add aarch64-linux-android x86_64-linux-android
python3 tools/sync_engine.py

llvm="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64"
PATH="$llvm/bin:$PATH" bash tools/openssl.sh "$llvm/sysroot"
python3 tools/native.py
python3 tools/ocr.py
python3 tools/hdiff.py
python3 tools/check_engine.py

./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
./gradlew -PsplitApks :app:assembleRelease
```

The release task produces unsigned APKs. Each native build embeds the engine version, target, and full upstream revision in a build ID. The build checks this ID and the ELF architecture before packaging and verifies them again in the signed APKs. Android runs the position-independent executables from `nativeLibraryDir`, so keep `useLegacyPackaging` and the existing library filenames.

On machines with limited memory, set `DE_JOBS=2` and `CARGO_BUILD_JOBS=2`, then add `--max-workers=2` to Gradle commands.

On Windows, use `gradlew.bat` and `python`. You can build OpenSSL in WSL with Clang, llvm-ar, and llvm-ranlib. Pass the mounted NDK sysroot path to the script. The remaining Python build tools run on Windows. To regenerate the vector icons, run `python3 tools/symbols.py`.

## Versions and engine updates

[version.txt](../version.txt) sets the Android version. Stable tags use `vM.m.p`, with M from 1 to 2100 and m and p from 0 to 999. Android uses `versionCode = (M - 1) × 1000000 + m × 1000 + p + 1`, so version 1.0.4 has code 5.

[engine/upstream.json](../engine/upstream.json) records the engine version, codename, commit, and upstream Git object IDs. [engine/port](../engine/port) contains the Android patches, Rust adapter, and Cargo lockfile.

- Run `python3 tools/sync_engine.py --update` to check the upstream main branch and refresh the pin and lockfile. Resolve any patch conflicts before continuing.
- Run `python3 tools/sync_engine.py --check` to compare the generated workspace with the patched source at the pinned commit.
- Add `--desktop /path/to/DiffEverything` to read from an existing Git checkout. The script leaves that checkout untouched.
- Rebuild both native targets with `python3 tools/native.py` after changing the pin or the Android adapter.

## Signing

Run `python3 tools/release.py` to sign the split and universal APKs. The script reads `diffeverything.p12` and `password` from `.private/` or the directory set by `DIFFE_KEY_DIR`. Use `--init` only when creating the first key for an independently signed fork. Android requires the same signing identity for in-place updates.

Use `python3 tools/release.py --verify-only` to check a local build. To check downloaded APKs, place the three APKs and two verification files in `dist/` at the matching release tag and add `--detached`. This checks the package name, version, signing certificate, both ABIs, engine identity, checksums, and 16 KiB alignment. Detached verification requires no private key or local native build.

## GitHub Actions

[Android release](../.github/workflows/release.yml) checks upstream at minute 17 of every hour. GitHub may delay scheduled runs. To check immediately, run `sync` in Actions or send an `upstream-update` repository dispatch event. The event triggers a check against the configured upstream repository.

| Trigger | Result |
| --- | --- |
| Schedule, `sync`, or `upstream-update` | When tracked sources change, refresh the engine, increment the Android patch version, and publish |
| `bump` | Keep the pinned engine, increment the Android patch version, and publish |
| `build` | Produce signed artifacts at the current version without creating a release |
| Push a `vM.m.p` tag | Check that the tagged commit belongs to the history of main, then publish that version |

The `android-release` environment allows the main branch and `v*` tags. Set the environment secrets `ANDROID_KEYSTORE_BASE64` (a base64-encoded PKCS#12 keystore with alias `diffeverything`) and `ANDROID_KEYSTORE_PASSWORD`. A fork must replace [signer-sha256.txt](../signer-sha256.txt) with its own public certificate fingerprint. Keep signing keys, passwords, access tokens, device snapshots, and test logs out of Git.

Build jobs use read-only repository permissions. The release workflow also builds the desktop engine at the same revision and tests Android's report parser against its output. A separate runner signs and verifies the unsigned APKs using a temporary directory for key material. Only the final publishing job can write to the repository.

Automatic updates push the version commit and tag atomically after verification. The workflow uploads three APKs and two verification files to a draft, checks the uploaded assets, and publishes the release. It leaves existing public releases intact.

## Tests

```bash
python3 tools/test_ci.py
(cd engine && cargo test --workspace --all-features --profile mobile --locked)
(cd engine && cargo build -p diff-cli --features full --profile mobile --locked)
python3 tools/fixture_reports.py --exe engine/target/mobile/diff-everything
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

Generate the desktop reports before running the Android unit tests to include the compatibility test. A release build requires that test to run.

Use `tools/parity.py` with `--serial`, `--exe`, and `--abi` to compare the Android and desktop engines on a dedicated emulator. For the integration tests, install the debug and test APKs and run `python3 tools/interop.py --serial emulator-5554`. Substitute your emulator serial. The tests cover a local Git server, file operations, OCR, patches, snapshots, and desktop session handoff.
