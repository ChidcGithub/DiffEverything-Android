# 构建 DiffEverything Android

## 环境

CI 使用 Ubuntu 24.04、JDK 17、Python 3.12、Rust 1.100.1、Android SDK 37.2、Build Tools 37.0.0、NDK 25.1.8937393 和 CMake 3.22.1。Gradle Wrapper 固定版本和分发包校验值。主机还需要 Git、curl、Perl、Make 和 Android SDK 命令行工具。Android SDK 路径由 `ANDROID_HOME` 提供。

## 从干净的工作区编译

以下命令在仓库根目录运行。首次运行会下载上游源码、依赖和工具。引擎、OCR 和补丁工具均从源码构建，无需在仓库保存本机 SDK 或编译后的 `.so`。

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

每次构建 APK 前会验证引擎版本、提交和两种架构。Android 通过 `nativeLibraryDir` 使用随包安装的 PIE 程序。请保留 `useLegacyPackaging` 和对应的文件名。低内存机器可设置 `DE_JOBS=2`、`CARGO_BUILD_JOBS=2` 并给 Gradle 加上 `--max-workers=2`。

Windows 上使用 `gradlew.bat` 和 `python`。OpenSSL 可在 WSL 中用 Clang、llvm-ar 和 llvm-ranlib 构建，向脚本传入挂载后的 NDK sysroot 路径。其余 Python 构建工具可以在 Windows 原生运行。重建内置矢量图标使用 `python3 tools/symbols.py`。

## 版本和签名

- `version.txt` 保存 Android 版本。稳定标签采用 `vM.m.p`，M 的范围为 1 到 2100，m 和 p 的范围为 0 到 999。`versionCode = (M - 1) × 1000000 + m × 1000 + p + 1`，所以 1.0.2 对应 3。
- `engine/upstream.json` 保存引擎版本、代号、提交和上游源码对象 ID。`engine/port` 存放 Android 补丁、额外的 Rust 模块和锁文件。`tools/sync_engine.py --update` 从主项目 main 更新。遇到补丁冲突会停止。解决后可用 `--check` 比对生成的文件。可用 `--desktop /path/to/DiffEverything` 只读复用已有的上游 Git 仓库。
- 本地签名使用 `python3 tools/release.py`。该命令从 `.private/` 或 `DIFFE_KEY_DIR` 读取已有的 PKCS#12 文件及密码文件。只有创建独立签名的新分支项目才需要首次使用 `--init`。不同证书之间不能覆盖安装。
- `python3 tools/release.py --verify-only` 校验本地发布包。只有签名 APK 时可追加 `--detached`，验证版本、包名、官方证书、两种 ABI、引擎和 16 KiB 对齐，不需要本地私钥或预编译库。

## GitHub Actions

`Android release` 每小时的第 17 分钟检查上游 main。GitHub 可能延后定时任务。需要立即检查时可从 Actions 选择 `sync`，或向本仓库发送类型为 `upstream-update` 的 `repository_dispatch`。事件只用于唤醒检查，源码仍来自固定的主项目。

| 入口 | 行为 |
| --- | --- |
| 定时、`sync`、`upstream-update` | 源码和锁文件等发生变化时更新引擎并自动增加补丁版本 |
| `bump` | 使用当前固定引擎，递增 Android 补丁版本并发布 |
| `build` | 生成签名产物供下载，保留当前版本，不创建 Release |
| 推送 `vM.m.p` | 验证标签指向 main 历史内的提交，按标签指定版本构建发布 |

签名使用独立的 `android-release` 环境，只允许 main 分支和 v* 标签。配置 `ANDROID_KEYSTORE_BASE64`（PKCS#12，别名 `diffeverything`）和 `ANDROID_KEYSTORE_PASSWORD` 两项环境 Secrets。`signer-sha256.txt` 只包含允许发布的证书公开指纹。自行部署时替换为自己的公开指纹。不要将证书私钥、口令、令牌、设备快照或测试日志放进版本库。

编译任务只读仓库。发布时会额外构建同一提交的桌面引擎，用它生成样本报告，交给 Android 报告解析器测试。校验通过后，签名任务在新的运行器上处理未签名 APK，使用临时目录存放密钥，结束即清理。只有最后的发布任务获得仓库写权限。自动更新先完成签名校验，再原子推送版本提交和标签。Release 上传三个 APK 和两份校验文件后，会检查远端附件大小和摘要，确认完整再公开。已经发布的同名版本不会被替换。

## 验证

```bash
python3 tools/test_ci.py
(cd engine && cargo test --workspace --all-features --profile mobile --locked)
(cd engine && cargo build -p diff-cli --features full --profile mobile --locked)
python3 tools/fixture_reports.py --exe engine/target/mobile/diff-everything
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

最后两步让 Android 报告解析器使用真实的桌面样本。没有生成样本时，这一项测试会跳过。`tools/parity.py` 可通过 `--serial`、`--exe` 和 `--abi` 指定隔离模拟器、桌面二进制文件和目标架构。先安装调试 APK 和测试 APK，再运行 `python3 tools/interop.py --serial emulator-5554` 测试本地 Git 服务、文件操作、OCR、补丁、快照和桌面会话。请按实际模拟器端口调整序列号。
