# SPW LX Music 音源桥

Salt Player for Windows 创意工坊模组，用于载入 LX Music 自定义音源脚本，在 SPW 中完成目录搜索、试听、歌单导入、下载和原生曲库映射。

[![Build](https://github.com/Yumu-banxia/spw-lx-music-source/actions/workflows/build.yml/badge.svg)](https://github.com/Yumu-banxia/spw-lx-music-source/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/Yumu-banxia/spw-lx-music-source)](https://github.com/Yumu-banxia/spw-lx-music-source/releases/latest)
[![License: MITNC-1.0](https://img.shields.io/badge/License-MITNC--1.0-4f7cac)](LICENSE)
[![SPW Plugin](https://img.shields.io/badge/SPW-salt--player--plugins-4f7cac)](https://github.com/topics/salt-player-plugins)

本仓库遵循 [SPW Workshop API](https://github.com/Moriafly/spw-workshop-api) 的插件结构，并使用官方 Gradle 插件生成 `.spmod`。GitHub 仓库已添加官方要求的 `salt-player-plugins` topic。

## 功能

- 网络音源导入：支持 HTTP(S) 地址、原始 JavaScript、LX 索引 JSON、单条索引对象与 `gz_` 压缩脚本，日志隐藏查询参数密钥
- 本地音源导入：读取 LX Music `user_api.json`、独立 JS 文件或索引 JSON
- 宿主内嵌界面：音源、搜索、歌单、下载、曲库五个页面直接显示在 SPW 主窗口，采用桌面侧栏和窄窗口标签布局，沿用宿主 Compose 与 Salt UI 视觉
- 扩展共存：SPW-Lyrics 活动或待启动时使用主窗口覆盖层，避免页面替换与导航 Hook 冲突
- 兼容诊断：音源页显示宿主能力摘要，可复制回环、音源、曲库、播放、封面、歌词、工作区和音源运行环境状态
- 主窗口入口：顶部“LX 音源”按钮打开工作区，退出或宿主返回时恢复原界面
- 目录搜索：支持酷我、酷狗、QQ 音乐、网易云音乐、咪咕音乐，实际启用平台以音源脚本声明为准
- 歌单导入：读取 LX Music `lx.data.db`、`.lxmc` 压缩导出、旧版 `.json`、平台分享链接与文本歌单
- 封面补全：统一五平台封面地址，为曲目、专辑、艺术家和歌单提供宿主可读取的本地封面端点
- 播放器封面：底部播放条与全屏播放页通过宿主封面状态流接入插件曲目，保留宿主尺寸适配和缓存
- 下载管理：单曲与整张歌单下载、并发队列、进度显示、取消、失败重试、Range 断点续传、文件类型识别和可配置文件名模板
- 下载队列持久化：任务状态写入插件数据目录，SPW 重启后恢复未完成任务
- 音频元数据：MP3 写入 ID3v2.3，FLAC 写入 Vorbis Comment 与 PICTURE，包含标题、艺术家、专辑、封面和歌词
- 歌词支持：优先调用 LX 音源 lyric 动作，回退五平台公开歌词接口，并提供本地缓存、双语合并与 `.lrc` 文件
- 曲库映射：远端曲目按 SPW 原生曲目、专辑、艺术家和歌单展示，播放时由 LX 音源解析地址
- 映射清理：移除插件曲目后清理因此产生的孤立专辑、艺术家条目，用户编辑过的数据保持原样
- 启动自动同步：远端曲目、下载文件和导入歌单在 SPW 重启后自动恢复
- 数据清理：只清理 `lx-` 与 `lx-pl-` 前缀的插件曲目和歌单，宿主原有数据与已下载文件保留

## 安装

### GitHub Release

从 [Latest Release](https://github.com/Yumu-banxia/spw-lx-music-source/releases/latest) 下载单个 `.spmod` 文件，并核对同一 Release 中的 `.sha256` 文件。

1. 在 SPW 打开“创意工坊 → 模组管理 → 导入模组”。
2. 选择 `.spmod` 文件，启用“LX Music 音源桥”。
3. 授予“允许修改应用行为与界面”和“允许读取曲库”。
4. 在模组配置页点击“打开 LX 音源主窗口页面”，或使用主窗口顶部“LX 音源”入口。

### Steam 创意工坊

在 SPW 创意工坊中检索“LX Music 音源桥”，订阅后授予相同权限。Steam 条目与 GitHub Release 使用同一个 `.spmod` 安装包。

### 升级说明

SPW 1.21.0 封面诊断包沿用 `0.6.4`。导入 `plugin-com.lxs4spw.lx.source-0.6.4.spmod`，完全退出并重启 SPW。等待启动校准约 15 秒，打开包含 LX 映射曲目的曲库或歌单，滚动列表并播放一首，再到 LX 音源页点击“复制诊断”。确认同时出现 `插件版本：0.6.4` 和 `诊断构建：cover-14`。若缺少构建标识，请核对本地包和 Steam 订阅版，只启用目标包。无需清空配置或曲库。详见[诊断字段说明](docs/HOST-COMPATIBILITY.md#诊断)。

如果报告里只有 `0.6.4`，没有 `cover-14`，可使用 [Windows 同版本安装包](docs/HOST-COMPATIBILITY.md#同版本安装)。先完全退出 SPW，解压整个 ZIP，双击 `Install.cmd`，重启 SPW 后再双击 `Check.cmd`。

从 `0.5.0` 及更早版本升级至 `0.5.1` 以后版本，需要退出一次 SPW，再替换旧插件包。旧版尚未包含热更新所需的资源停止与类加载器关闭逻辑，运行中的 `lib` JAR 可能阻止宿主移动插件目录。

从 `0.5.1` 开始，后续版本可在宿主模组管理中使用 `.spmod` 热更新。插件会先停止回环服务、后台任务、GraalJS 上下文和宿主 Hook，再关闭旧版类加载器。配置、权限、下载任务与曲库映射保持原样。

本地开发安装脚本会先备份旧插件二进制，再替换当前安装包：

```powershell
pwsh -NoProfile -File tools\install-local.ps1
pwsh -NoProfile -File tools\install-local.ps1 -WaitForExit
```

## 使用

### 音源

填写网络音源地址后点击“下载网络音源并载入”，或选择本地 JS、索引 JSON 文件。当前脚本名称、支持平台和可用音质显示在能力卡片中。

### 搜索

输入关键词、选择平台、数量和下载音质后执行搜索。结果行正文单击用于聚焦，双击直接试听，右键菜单提供单曲试听、下载、加入歌单和复制操作；所有这些行级操作都不会修改圆圈勾选集合。选中结果仍可通过工具条批量试听、导入或下载。

搜索结果导入和平台歌单导入会打开目标歌单对话框。搜索导入默认沿用上次成功目标，平台导入默认新建真实名称歌单；目标也可改为任意现有插件映射歌单。向已有歌单导入时只追加尚不存在的曲目，批量导入允许目标歌单已经包含其中部分曲目。

### 歌单

支持以下导入来源：

- LX Music 默认数据库 `lx.data.db`：导入“我的收藏”“试听列表”及用户歌单
- `.lxmc`：LX Music 压缩导出的歌单文件
- `.json`：旧版或新版 LX 歌单文件
- 平台分享链接：可留空平台自动识别，支持分享文案、移动版和短链接；网易云私人歌单可追加 `MUSIC_U` Token
- 文本歌单：每行“歌名 - 歌手”，按选定平台搜索并映射

歌单列表支持名称筛选、全选当前结果与清除选择。点击歌单行打开详情，左侧选择标记用于批量操作，右侧按钮可快速播放整张歌单。导入后的歌单可整张播放、整张下载或从映射中移除。

### 下载

下载页显示歌曲、目标音质、状态、实时进度、目标文件与错误信息。支持选择下载目录、取消任务、失败重试和清理已结束任务。未完成任务保留 `.part` 文件，重试时通过 HTTP Range 续传。

下载完成后获取封面与歌词，为 MP3 写入 ID3v2.3 标签与 APIC 封面，为 FLAC 写入 Vorbis Comment 与 PICTURE 元数据块，并生成同名 `.lrc` 文件。插件重启后恢复排队与运行中的任务。

### 曲库映射

曲库页显示远端映射与本地下载曲目。支持关键词筛选、存储来源筛选、立即同步、播放选中曲目、移除选中映射、清空全部映射和打开下载目录。

移除插件曲目后自动清理因此产生的孤立专辑、艺术家条目。宿主的播放次数、用户编辑和已下载文件保持不变。

## 宿主兼容

当前构建适配 Windows Steam 版 Salt Player for Windows 1.21.0，并保留 1.20.0 的封面入口。1.21.0 的曲库列表与播放器封面完成 Windows 实机验证；普通曲目继续委托宿主原工厂，插件停用和加载器切换会恢复原注册。宿主内部 Hook 随版本变化，具体能力 ID、入口和降级行为见 [docs/HOST-COMPATIBILITY.md](docs/HOST-COMPATIBILITY.md)。

音源脚本运行在 GraalJS 协议兼容沙箱中，并非原版 LX Music 的 Electron 进程。正式兼容基线为 LX Music Desktop `v2.12.7` 和 `v2.12.6`；音源页会显示当前协议版本、最近审计时间和 13 项环境检查结果。半年审计发现上游协议变化时会创建 GitHub 维护 issue，官方运行探针与基线更新流程见 [docs/LX-COMPATIBILITY-MAINTENANCE.md](docs/LX-COMPATIBILITY-MAINTENANCE.md)。

SPW-Lyrics 已加载或待启动时，本插件检测冲突并停止接管富格式歌词，工作区切换到主窗口覆盖层。宿主升级后可在音源页复制兼容诊断，并通过 `tools\verify-host.ps1` 检查运行日志。

## 开发与构建

环境要求：

- Windows 10 或 Windows 11
- PowerShell 7
- JDK 25，CI 使用 Temurin 25
- 可访问 Gradle Plugin Portal、Maven Central 与 JitPack

工程使用仓库自带的 Gradle Wrapper：

```powershell
.\gradlew.bat clean test plugin
pwsh -NoProfile -File tools\verify.ps1
```

`tools\verify.ps1` 会清理旧构建、执行测试、检查 `.spmod` 关键内容与官方清单字段，并输出包大小和 SHA-256。真实 LX 音源联调需要显式启用：

```powershell
$env:SPW_LX_LIVE = "1"
$env:SPW_LX_SOURCE_URL = "https://example.com/lx-source"
pwsh -NoProfile -File tools\verify.ps1 -Live
```

平台歌单与封面联调分别使用 `SPW_LX_PLAYLIST_LIVE=1` 和 `SPW_LX_COVER_LIVE=1`。

宿主运行后的日志验收：

```powershell
pwsh -NoProfile -File tools\verify-host.ps1
pwsh -NoProfile -File tools\verify-host.ps1 -RequireCover -RequireLyricsCompat -RequireMapping
pwsh -NoProfile -File tools\verify-host.ps1 -RequireRuntime
```

开发约定见 [CONTRIBUTING.md](CONTRIBUTING.md) 和 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

## 仓库结构

```text
.github/                 GitHub Actions、Issue 表单与 PR 模板
docs/                    开发、发布与宿主兼容性说明
gradle/                  Gradle Wrapper 配置
libs/                    固定版本 SPW Hook Helper
src/main/java/           宿主适配、音源、下载、歌词、曲库与界面状态
src/main/kotlin/         SPW 主窗口入口与 Compose 页面
src/main/resources/      LX 协议桥与模组配置
src/test/                单元测试与显式启用的真实音源测试
tools/                   验证、宿主日志检查和发布准备脚本
```

## 发布

版本遵循语义化版本。每次发布同时更新 `build.gradle.kts` 与 `CHANGELOG.md`，运行 `tools\verify.ps1`，然后推送 `v<version>` 标签。GitHub Actions 会校验标签与工程版本，创建 GitHub Release，并上传 `.spmod` 与 `.sha256`。

GitHub Release 和 Steam 创意工坊使用同一个 `.spmod`。Steam 封面使用小于 1 MB 的 PNG、JPG 或 GIF 文件。完整步骤见 [docs/RELEASING.md](docs/RELEASING.md)。

## 工作原理

- `LxSourceEngine` 在 GraalJS 中运行脚本，提供 `window.lx` 2.0.0 接口、Node Buffer 子集、HTTP 请求、AES、RSA、MD5、随机数和 zlib
- `CatalogSearch` 将五个平台的搜索结果转换为 LX Music `musicInfo`
- `TrackStore` 与 `PlaylistStore` 持久化远端映射、下载文件和歌单关系
- `MappingService` 合并变更后同步到宿主 SQLite 曲库，保留播放次数并清理过期插件行
- `StreamServer` 只监听 `127.0.0.1`，响应宿主 Range 请求并代理 LX 音源解析结果
- `DownloadManager` 下载音频、持久化任务、恢复断点续传，并把曲目切换为本地文件
- `AudioMetadataWriter` 为 MP3 与 FLAC 写入歌曲标签、内嵌封面和歌词
- `LyricService` 读取 LX 音源 lyric 动作和五平台歌词，通过 `LxPlaybackExtension` 接入 SPW 歌词流程
- `PlaylistImporter` 读取 SQLite、GZIP JSON、平台歌单和文本歌单
- `CoverService` 规范化平台封面地址、回查缺失封面并缓存图片，通过 `/cover/<trackId>` 提供给宿主
- `HostQueue` 通过 SPW 原生 `PlaybackController` 提交播放队列
- `LxHostUi` 使用固定版本 SPW Hook Helper 识别宿主导航页面，在顶部加入“LX 音源”入口并以 Compose 页面覆盖宿主内容区

## 隐私与网络

- 搜索请求访问对应音乐平台接口
- 音频地址解析和网络请求由导入的 LX 音源脚本完成
- 网络音源地址的查询参数保存在本机插件配置，不写入日志与工程文件
- 上游音频直链只保存在进程内存中
- 下载文件保存在配置指定的本地目录
- 日志、Issue 与诊断信息不得包含完整音源地址、查询参数密钥、账号 Token 或私人路径

安全问题通过 GitHub Security Advisories 报告，方式见 [SECURITY.md](SECURITY.md)。

## 许可证

本项目原创业务代码使用 MIT + NO CLAUDE License，许可证标识为 `MITNC-1.0`。第三方组件与参考实现保留各自许可证，具体见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
