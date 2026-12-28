# DiffEverything Android

[![Android 检查](https://github.com/ChidcGithub/DiffEverything-Android/actions/workflows/ci.yml/badge.svg)](https://github.com/ChidcGithub/DiffEverything-Android/actions/workflows/ci.yml)
[![下载](https://img.shields.io/github/v/release/ChidcGithub/DiffEverything-Android?label=Android)](https://github.com/ChidcGithub/DiffEverything-Android/releases/latest)

用手机查看一次应用升级改了哪些权限、组件和包内文件。也可以保存整个设备的应用清单，过一段时间再比较新增、移除和版本变化。

Android 原生界面使用 Kotlin、Jetpack Compose 和 Material 3 Expressive，比较由 [DiffEverything](https://github.com/ChidcGithub/DiffEverything) 的 Rust 引擎在设备上完成。[引擎版本和提交](engine/upstream.json)与 [Android 版本](version.txt) 分别管理。

![快速对比、两份全应用快照的变化、安装包内的 AndroidManifest 差异](docs/android.png)

## 安装

从 [Releases](https://github.com/ChidcGithub/DiffEverything-Android/releases/latest) 下载 APK。支持 Android 8.0（API 26）及以上的 64 位系统。

| 文件后缀 | 设备 |
| --- | --- |
| `arm64-v8a.apk` | 大多数 Android 手机和平板 |
| `x86_64.apk` | x86_64 模拟器或兼容设备 |
| `universal.apk` | 同时包含以上两种架构 |

使用同一签名的新版 APK 可以覆盖安装。每个 Release 提供 `SHA256SUMS.txt` 和证书 SHA-256，发布证书的公开指纹见 [signer-sha256.txt](signer-sha256.txt)。卸载应用会清除本地记录和 APK 归档，请提前导出需要保留的快照。

## 常用操作

- **比较两个版本**　先在应用列表保存一个版本，或创建保留 APK 的设备快照。升级后，在「对比 → 应用」选择该应用，再点另一侧的「与历史版本对比」。也能从文件管理器分享 APK，匹配本机同包名应用。
- **检查设备变化**　在「快照」创建全应用快照，随后选择「与当前对比」或「与其他快照对比」。点新增、变更、移除可筛选，还可反向比较，检查签名、权限、组件、分片和大小变化。
- **文件和文本**　支持系统文档选择器、两份目录、粘贴文本、系统分享和远程地址。报告可并排查看、逐处跳转、搜索、收藏和导出。长按桌面图标可以直接打开应用对比、文本对比或快照。
- **工具**　内置图片热力图、PDF 逐页可视化、离线简体中文与英文 OCR、三方合并、文件夹同步、Rust HDiff / HDiffPatch / BSDiff 补丁、Git 历史、摘要比较和基准测试。「工具 → 试用示例」提供七组离线样本。
- **分享结果**　可保存 JSON、Markdown、HTML、统一差异、纯文本、ANSI 和 PDF。可移交的会话支持打包为 ZIP，解压后在电脑中运行 `diff-everything --load-session session.json`。会话包含输入时请留意文件内容和隐私。

| 快照模式 | 保存的内容 | 适用场景 |
| --- | --- | --- |
| 基本信息 | 版本、签名、权限、组件、状态 | 快速检查日常变化 |
| 校验摘要 | 基本信息和各 APK 分片的 SHA-256 | 检查同版本文件的内容变化 |
| 保留 APK | 基本信息、摘要及可读取的安装包和分片 | 更新后分析旧包，支持内容去重 |

只有双方都有可用安装包时才能继续比较包内内容。缺少摘要的一侧不会被判定为内容不同。读取不完整的项目会显示提示。完整归档可能占用数 GB，可以按需改用单应用版本保存或基本信息快照。

## 权限与平台范围

- `QUERY_ALL_PACKAGES` 用于列出系统允许当前用户查看的应用。可见范围受系统、用户资料和设备策略影响。无需 Root，快照不包含其他应用的聊天、账号、私有数据库或用户数据。
- 文件和文件夹通过系统选择器授权。同步会先列出变更，确认后才写入目标。镜像会删除目标独有的文件，请先查看计划。补丁默认输出到副本。
- `INTERNET` 用于主动选择的远程输入。Android 17 访问局域网目标时可能请求 `ACCESS_LOCAL_NETWORK`。本地对比和 OCR 可离线使用。远程协议的可用性受服务端配置和网络影响。
- 终端交互由 Android 原生报告和系统分享承接。Windows 专用的 Kaspersky 命令、任意桌面程序调用和桌面终端环境请在电脑端使用。可在「设置 → 关于」查询内置引擎的实际构建信息、支持的格式和许可。

## 构建与持续集成

[构建指南](docs/BUILD.md) 包含从源码编译两种 ABI、验证、签名和更新引擎的方法。Git 仓库保存 Android 适配补丁、锁文件和固定提交。执行 `python3 tools/sync_engine.py` 后会得到本地 Rust 工作区。

- [Android checks](.github/workflows/ci.yml) 对 main 推送和拉取请求运行版本规则测试、引擎准备、Android 单元测试和 Lint。
- [Android release](.github/workflows/release.yml) 每小时检查主项目的引擎源码。发现变化后自动更新引擎、增加 Android 补丁版本、构建、签名并发布。仅更新预览图或文档会跳过构建。
- 向本仓库推送 `v主版本.次版本.修订号` 标签可指定 Android 发版版本。也可从 Actions 手动检查更新、递增版本发版或只构建签名产物。

## 许可

项目采用 [MIT](LICENSE) 许可。引擎和各依赖沿用各自的许可，应用内「设置 → 关于」可查看开源声明。
