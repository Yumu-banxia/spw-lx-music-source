# 宿主兼容性

当前适配目标为 Salt Player for Windows 1.21.0，同时保留 1.20.0 封面入口。音源执行层是 GraalJS 协议兼容沙箱，并不启动 LX Music 的 Electron/Chromium 进程；13 项环境检查覆盖协议结构、桌面对象、环境标识、原生 API、加密能力、调用栈、Node/Deno/Bun 特征、脚本完整性与 VM 哈希校验。宿主内部 Hook 属于适配层，版本变化时由 `HostCompatibility` 记录状态，并按能力提供降级行为。

## 能力列表

| 能力 ID | 用途 | 主要入口 | 降级方式 |
| --- | --- | --- | --- |
| `stream-loopback` | 本机 HTTP Range 音频与封面服务 | `StreamServer` | 端口监听失败时禁用远端播放并显示原因 |
| `library-db` | SPW 曲库读写 | `HostDb` | 数据库不可用时保留搜索、试听和下载，不执行映射 |
| `source-engine` | LX 自定义音源执行 | `SourceManager`、`LxSourceEngine` | 音源加载失败时保留配置页和导入诊断 |
| `library-mapping` | 远端曲目、专辑、艺术家与歌单映射 | `MappingService` | 写入失败时保留插件队列与本地下载数据 |
| `source-runtime` | 音源脚本桌面环境与 LX 协议结构 | `lx-bootstrap.js`、`SourceManager` | 12 项本地探针失败时标记 `DEGRADED`；`vm_hash_mismatch` 由音源服务端确认，成功初始化表示该项严格检查通过 |
| `playback-http` | 宿主 HTTP 媒体播放兼容 | `HostPlayback` | Hook 失败时使用周期保活，播放按钮仍提交宿主队列 |
| `cover-row` | 曲库和歌单列表行封面 | `HostCoverHook`、`HostCoverImageLoaderHook` | 等待加载器或映射失败时标为 `DEGRADED`，保留宿主加载流程 |
| `cover-player` | 底部播放条与全屏播放页封面 | `HostPlaybackCoverHook` | Hook 失败时保留列表封面，播放器回退宿主原封面状态 |
| `lyrics-provider` | LX 歌词和 .lrc 导入 | `SpwLyricsCompat`、`LxPlaybackExtension` | SPW-Lyrics 活动时让出富格式歌词管理 |
| `ui-entry` | 主窗口顶部 LX 音源入口 | `LxHostUi` | Hook 失败时使用模组配置页入口 |
| `ui-workspace` | 宿主内嵌五页工作区 | `LxWorkspaceSession` | Compose 页面冲突时使用同主题主窗口覆盖层 |
| `refresh-self-heal` | 宿主刷新 Hook 与映射自愈 | `HostRefreshHook` | Hook 失败时使用轮询和启动校准 |

## 1.21.0 封面验收

1.20.0 通过 `DesktopAudioCoverFetcher.Factory.create` 读取封面。1.21.0 从 `getCoverImageLoader` 获取共享加载器，并替换组件注册表中注册的 `AudioCover Fetcher.Factory`。LX 曲目交给插件包装工厂，再由 Coil 的 `ByteArray` 取图器沿用宿主解码、缩放和缓存；非 LX 曲目继续调用原工厂。缺少可用工厂时才按接口签名找到 Coil 的字符串映射器，将插件曲目转为本机封面地址。切换加载器或停用插件时恢复原工厂与映射，保留其他插件的项。

当前 `0.6.4` 发布包包含 `cover-14` 构建标识。安装后完全退出并重启 SPW，可在 LX 音源页复制诊断，确认 `插件版本：0.6.4` 和 `诊断构建：cover-14`。Steam 创意工坊更新后，以实际加载版本和构建标识为准。

1. 打开含 LX 映射曲目的曲库和歌单。选择一首之前没有显示过封面的歌曲，确认列表封面正确，普通本地歌曲不受影响。启动约 15 秒后切出并重新进入曲库。旧 LX 回环曲目的初始封面版本会升级一次。检查诊断中的“已映射 LX 封面地址”或“已向 Coil 提交 LX 封面字节”。后一条表示宿主音频取图工厂已接收图片数据。两种方式都需要目视确认最终图片。
2. 播放两首不同封面的 LX 歌曲，检查底部播放条和全屏页随切歌更新。再切回普通本地歌曲，确认宿主恢复原封面。另选一首尚未加载封面的 LX 歌曲，在封面出现前快速切回本地歌曲，等待数秒，确认底栏和全屏页都没有被旧封面覆盖。
3. 分别从插件试听队列和宿主曲库播放，包含一首已下载并映射的 LX 歌曲。试听 ID 为 `lx:` 前缀，曲库 ID 为 `lx-` 前缀。没有回环音频地址时，后者须能在插件曲目表中查到。
4. 停用后重新启用插件或执行热更新，再次打开列表并播放。运行 `pwsh -NoProfile -File tools\verify-host.ps1 -RequireCover`。

脚本只检查最近一次启动，使用 `-RequireCover` 时还会核对诊断构建标识。1.21.0 需出现列表封面可用和播放器封面已接管记录。列表还须有地址已映射或字节已提交的记录。播放器接管日志只在新解码的位图成功写入宿主后记录。已取消的请求不计入接管。日志只能证明当次启动中有过成功更新，切歌后的最终显示效果需要在 Windows 上目视确认。

## 同版本安装

本地插件的 `.spmod` 和解包目录可能同时存在。若收到的诊断只有 `0.6.4` 且没有构建标识，先核对实际加载的代码。诊断的生成时间不能证明插件已经替换。

1. 完全退出 SPW，包括托盘进程。将 `LX-0.6.4-cover-14-Windows.zip` 解压到独立文件夹，双击 `Install.cmd`。安装器检查包校验值和清单，先解压到临时目录，再将旧的本地 LX 插件备份到 `workshop/backups` 并替换。配置、曲库和 Steam 订阅保持原样。
2. 重启 SPW，双击 `Check.cmd`。它用最近一次启动日志核对构建标识。若 `diagnosticBuild` 失败，请在模组管理中核对同名 Steam 订阅版与本地版是否同时启用。脚本失败时保留窗口中的错误提示，无需清空曲库。
3. 以“复制诊断”中同时出现 `诊断构建：cover-14` 和“封面诊断（本次启动累计）”为准。滚动曲库后再复制一次，按下文判断。安装和日志检查通过仍需查看实际画面。

开发环境可在生成 `.spmod` 及同名 `.sha256` 后运行 `pwsh -NoProfile -File tools/build-local-bundle.ps1`。输出在 `build/`，Windows 启动器优先使用 PowerShell 7，找不到时使用系统自带的 Windows PowerShell。

## 导航降级

宿主升级后，如果页面或导航目标缺失，插件会单独核对顶部控件签名和外部调用点。只有入口唯一时才注册顶部按钮并使用主窗口覆盖层，跳过页面替换、返回和关窗 Hook。此时 `ui-entry` 可用，`ui-workspace` 显示降级。

## SPW-Lyrics 共存

`SpwLyricsCompat` 检测 SPW-Lyrics 已加载或待启动状态。冲突场景下：

- 本插件停止接管富格式歌词，避免两个插件争用同一个播放扩展。
- 工作区切换到主窗口覆盖层，避免 Compose 页面替换和导航 Hook 冲突。
- 宿主兼容摘要记录 `lyrics-provider` 的 `DEGRADED` 状态和原因。

两个插件单独运行、同时运行、热更新和宿主重启均属于兼容性验收范围。

## 诊断

音源页的“复制诊断”生成当前进程的报告。报告含运行版本、构建标识、系统和 Java 版本、启动与生成时间、各项能力和本次启动的累计计数。复制只读取内存。可在打开曲库前后各复制一次，比较计数增量。重启或重新启用插件后重新计数。

| 观察项 | 如何判断 |
| --- | --- |
| 启动校准 | 启动任务通常延迟 15 秒。曲目与歌单显示校准时的宿主行数和插件记录数，读取失败单独标记。封面修复分别统计曲目版本升级、专辑和艺术家记录，执行失败与跳过会说明原因。 |
| 加载器与入口 | 查看 getter、1.21 取图工厂及 1.20 旧入口的注册结果。1.21 缺少旧入口可以正常工作。实例数统计首次获取及更换，getter 回调可能包含启动探测。 |
| Mapper 与取图工厂 | 1.21 有原生取图工厂时，Mapper 回调为零属于预期，取图工厂应出现 LX、创建成功和字节已提交。只有缺少原生工厂时才安装 Mapper。若两者回调均为零，请滚动到未显示过的 LX 曲目后再复制，并结合加载器、目标模型和注册表检查宿主取图路径。 |
| 模型与路径 | 有回调但 LX 为零时检查实际模型类型、Vri 成员、文本回退及未匹配分类。“其他回环”表示地址使用了不同的本机端口。“非共享实例”表示工厂收到的加载器与已观察的共享加载器不同。 |
| 封面交付 | 映射成功表示地址转换成功。工厂创建与提交分别统计取得取图器和写入 Hook 返回值。两条路径都无法证明宿主已解码显示。 |
| 回环与封面服务 | 区分 GET、HEAD、200 和 404。回环也可能接到专辑等请求。封面服务统计所有调用方，包括播放器和直接取图工厂。直接提交字节无需经过回环。 |
| 播放器位图 | 写入只计成功更新，复用包含在写入次数中。切歌取消单独统计。异常保留最近一次的类型，便于恢复后排查。 |

新增统计不保存曲目 ID、标题、原始路径、完整请求地址或异常正文。音源引擎仅报告已识别的平台，曲库桥显示数据库文件名。分享前请检查报告并移除其他私人信息。

运行日志验收：

```powershell
pwsh -NoProfile -File tools\verify-host.ps1 -RequireCover -RequireLyricsCompat -RequireMapping
```

宿主升级后如果出现未知方法或字段，保留日志和能力摘要，检查 `HostDb`、`HostPlayback`、`HostCoverHook`、`HostPlaybackCoverHook`、`HostRefreshHook` 与 `LxHostUi` 的 Hook 目标。修复时优先增加能力探测和降级，不使用大范围反射兜底吞掉错误。


## LX Music 上游基线

当前协议基线与维护流程见 [LX-COMPATIBILITY-MAINTENANCE.md](LX-COMPATIBILITY-MAINTENANCE.md)。最后一次兼容审计记录、稳定版本文件和官方运行观察均保存在 `compatibility/lx-music`。发布前会运行本地兼容配置校验；半年审计发现差异时创建 GitHub 维护 issue。
