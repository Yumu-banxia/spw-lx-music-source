# 开发说明

## 工程结构

```text
src/main/java/com/lxs4spw/lx
├── catalog          LX 音源目录搜索与结果转换
├── core             配置、日志、路径与宿主工作线程
├── download         下载队列、续传、元数据和歌词写入
├── host             宿主数据库、播放、Hook、队列和兼容性探测
├── library          曲库映射、歌单导入、封面与自动同步
├── lyrics           音源歌词与平台歌词回退
├── playback         PF4J 播放扩展与 SPW-Lyrics 共存
├── source           LX 自定义音源导入、GraalJS 执行与源仓库
├── stream           本机 HTTP 回环音频与封面服务
└── ui/host          SPW 主窗口入口、内嵌工作区和 Salt UI 页面
```

`src/main/resources/lx-bootstrap.js` 是 LX 自定义音源协议桥。`preference_config.json` 定义 SPW 模组配置页。`libs/spw-hook-helper-1.21.0-dev25-r1.jar` 提供固定版本的宿主导航发现实现。

## 构建环境

使用 JDK 25 和仓库自带的 Gradle Wrapper。

```powershell
.\gradlew.bat clean test plugin
pwsh -NoProfile -File tools\verify.ps1
```

`plugin` 任务通过 `com.xuncorp.spw.workshop` 生成官方 `.spmod`。`verify.ps1` 校验清单中的 `Plugin-Class`、`Plugin-Id`、`Plugin-Name`、`Plugin-Version`、`Plugin-Provider`、`Plugin-Has-Config`、`Plugin-Permissions` 和 `Plugin-Open-Source-Url`。

## 测试分层

默认测试不访问真实音源和平台接口，覆盖导入格式、音源协议、歌词、封面、下载、映射、宿主兼容性与界面状态。

真实音源测试需要显式启用：

```powershell
$env:SPW_LX_LIVE = "1"
$env:SPW_LX_SOURCE_URL = "https://example.com/lx-source"
.\gradlew.bat cleanTest test
```

平台歌单与封面联调分别使用 `SPW_LX_PLAYLIST_LIVE=1` 和 `SPW_LX_COVER_LIVE=1`。不得把真实地址和凭据写入持久化测试配置。

单独验证主窗口导航时，可将 `SPW_LX_HOST_ARCHIVE` 指向本机 SPW 宿主归档或解包后的类目录。只运行下面的测试，无需配置真实音源。默认要求找到完整的内嵌导航。专门验证缺少页面调用方的旧版快照时，在当前终端设置 `$env:SPW_LX_EXPECT_OVERLAY = "1"`，此时要求唯一顶部入口可用且内嵌导航不可用。验证后移除该环境变量。宿主文件不提交到仓库。

```powershell
$env:SPW_LX_LIVE = "1"
$env:SPW_LX_HOST_ARCHIVE = (Resolve-Path 'reference/host-classes').Path
.\gradlew.bat test --tests 'com.lxs4spw.lx.ui.host.HostNavigationIntegrationTest'
```

宿主运行后的日志验收：

```powershell
pwsh -NoProfile -File tools\verify-host.ps1
pwsh -NoProfile -File tools\verify-host.ps1 -RequireCover -RequireLyricsCompat -RequireMapping
```

## 宿主能力与降级

音源脚本运行在 JSON 桥接的 GraalJS 沙箱中。`lx-bootstrap.js` 提供桌面端 LX 协议结构、浏览器全局对象与 13 项运行环境探针；新增协议字段时必须同时增加对应单元测试。

宿主 Hook 通过 `HostCompatibility` 登记能力状态。新增 Hook 前先确认对应能力 ID、注册入口、失败条件和替代行为。界面入口、工作区、播放、封面、歌词和映射任一 Hook 失败时，插件仍需保留配置页和可诊断的降级入口。

`SpwLyricsCompat` 负责检测 SPW-Lyrics 的活动和待启动状态。检测到冲突时，本插件停止接管富格式歌词，并让工作区使用主窗口覆盖层。修改 Hook 顺序、Compose 组合边界或 PF4J 播放扩展时，需要同时验证两个插件共同启用。

## Hook 生命周期

Hook 注册、回环服务、下载队列、GraalJS 上下文和后台线程都必须在插件停止时释放。热更新前停止网络监听、取消下载任务、关闭类加载器引用并等待 Hook 调用退出。宿主对象和 Reflection 缓存禁止持久化。

## 曲库与云同步

曲库写入使用 SPW 的 SQLite 数据库。写入后执行 WAL 检查点，插件退出时执行 `TRUNCATE` 检查点，保证 Steam Cloud 能取得完整数据库。启动阶段等待宿主初始云同步结束，再按映射行数差异校准，避免覆盖云端数据。

映射曲目只使用 `lx:` 前缀，歌单只使用 `lx-pl-` 前缀。移除映射时清理插件产生的孤立专辑与艺术家，保留用户编辑过的数据和已下载文件。

## 隐私规则

日志与诊断摘要不得输出完整音源查询参数、访问密钥、账号 Token 或私人路径。新增网络请求、错误信息和界面诊断时需要检查日志脱敏。


## LX Music 兼容维护

协议基线位于 `compatibility/lx-music`，运行配置位于 `src/main/resources/lx-runtime-profile.json`。修改 `lx-bootstrap.js`、音源能力归一化、响应限制或环境探针时，必须同时更新契约、基线测试和 `src/test/resources/lx-compat` 夹具。半年审计、官方运行探针和基线更新步骤见 `docs/LX-COMPATIBILITY-MAINTENANCE.md`。
