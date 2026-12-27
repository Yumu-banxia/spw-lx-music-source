# 宿主兼容性

当前实机验证范围以 Windows 版 Salt Player for Windows 1.20.0 为主。音源执行层是 GraalJS 协议兼容沙箱，并不启动 LX Music 的 Electron/Chromium 进程；13 项环境检查覆盖协议结构、桌面对象、环境标识、原生 API、加密能力、调用栈、Node/Deno/Bun 特征、脚本完整性与 VM 哈希校验。宿主内部 Hook 属于适配层，版本变化时由 `HostCompatibility` 记录状态，并按能力提供降级行为。

## 能力列表

| 能力 ID | 用途 | 主要入口 | 降级方式 |
| --- | --- | --- | --- |
| `stream-loopback` | 本机 HTTP Range 音频与封面服务 | `StreamServer` | 端口监听失败时禁用远端播放并显示原因 |
| `library-db` | SPW 曲库读写 | `HostDb` | 数据库不可用时保留搜索、试听和下载，不执行映射 |
| `source-engine` | LX 自定义音源执行 | `SourceManager`、`LxSourceEngine` | 音源加载失败时保留配置页和导入诊断 |
| `library-mapping` | 远端曲目、专辑、艺术家与歌单映射 | `MappingService` | 写入失败时保留插件队列与本地下载数据 |
| `source-runtime` | 音源脚本桌面环境与 LX 协议结构 | `lx-bootstrap.js`、`SourceManager` | 12 项本地探针失败时标记 `DEGRADED`；`vm_hash_mismatch` 由音源服务端确认，成功初始化表示该项严格检查通过 |
| `playback-http` | 宿主 HTTP 媒体播放兼容 | `HostPlayback` | Hook 失败时使用周期保活，播放按钮仍提交宿主队列 |
| `cover-row` | 曲库和歌单列表行封面 | `HostCoverHook` | Hook 失败时使用插件 HTTP 封面地址和宿主常规加载 |
| `cover-player` | 底部播放条与全屏播放页封面 | `HostPlaybackCoverHook` | Hook 失败时保留列表封面，播放器回退宿主原封面状态 |
| `lyrics-provider` | LX 歌词和 .lrc 导入 | `SpwLyricsCompat`、`LxPlaybackExtension` | SPW-Lyrics 活动时让出富格式歌词管理 |
| `ui-entry` | 主窗口顶部 LX 音源入口 | `LxHostUi` | Hook 失败时使用模组配置页入口 |
| `ui-workspace` | 宿主内嵌五页工作区 | `LxWorkspaceSession` | Compose 页面冲突时使用同主题主窗口覆盖层 |
| `refresh-self-heal` | 宿主刷新 Hook 与映射自愈 | `HostRefreshHook` | Hook 失败时使用轮询和启动校准 |

## SPW-Lyrics 共存

`SpwLyricsCompat` 检测 SPW-Lyrics 已加载或待启动状态。冲突场景下：

- 本插件停止接管富格式歌词，避免两个插件争用同一个播放扩展。
- 工作区切换到主窗口覆盖层，避免 Compose 页面替换和导航 Hook 冲突。
- 宿主兼容摘要记录 `lyrics-provider` 的 `DEGRADED` 状态和原因。

两个插件单独运行、同时运行、热更新和宿主重启均属于兼容性验收范围。

## 诊断

音源页提供宿主能力摘要和“复制诊断”。摘要包含宿主版本、时间、能力 ID、状态和原因，不包含音源密钥或完整私人路径。

运行日志验收：

```powershell
pwsh -NoProfile -File tools\verify-host.ps1 -RequireCover -RequireLyricsCompat -RequireMapping
```

宿主升级后如果出现未知方法或字段，保留日志和能力摘要，检查 `HostDb`、`HostPlayback`、`HostCoverHook`、`HostPlaybackCoverHook`、`HostRefreshHook` 与 `LxHostUi` 的 Hook 目标。修复时优先增加能力探测和降级，不使用大范围反射兜底吞掉错误。
