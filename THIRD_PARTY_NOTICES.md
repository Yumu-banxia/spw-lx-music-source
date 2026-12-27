# 第三方组件与来源说明

本项目包含或依赖以下第三方工作。原创业务代码使用 MIT + NO CLAUDE License（`MITNC-1.0`）；以下组件保留各自许可证。

## SPW 宿主适配层

以下文件改编自 [syc0000000/spw-navidrome-connector](https://github.com/syc0000000/spw-navidrome-connector)（MIT，Copyright (c) 2026 nbbnbb）：

- `src/main/java/com/lxs4spw/lx/core/HostWorker.java`
- `src/main/java/com/lxs4spw/lx/core/Log.java`
- `src/main/java/com/lxs4spw/lx/host/HostDb.java`
- `src/main/java/com/lxs4spw/lx/host/HostPlayback.java`
- `src/main/java/com/lxs4spw/lx/host/HostCoverHook.java`
- `src/main/java/com/lxs4spw/lx/host/HostRefreshHook.java`
- `src/main/java/com/lxs4spw/lx/library/Library.java` 的数据库表布局与写入思路

这些实现中的宿主反射与 Room 连接策略，最初来源于 [FUFUTPR/spw-netease-plugin](https://github.com/FUFUTPR/spw-netease-plugin)（MIT，Copyright (c) 2025 TPR）。本项目只调用用户本机安装的 Salt Player 公共或内部接口，不包含 Salt Player 本体、反编译类或参考插件二进制。

## GraalJS

- 组织：Oracle GraalVM
- 组件：`org.graalvm.polyglot:js`、`org.graalvm.polyglot:polyglot` 及传递依赖
- 许可证：Universal Permissive License 1.0 与 MIT
- 用途：在 Salt Player JVM 内执行用户导入的 LX Music 自定义音源脚本

## SQLite JDBC

- 组织：Xerial
- 组件：`org.xerial:sqlite-jdbc:3.41.2.2`
- 许可证：Apache License 2.0
- 用途：只读导入 LX Music 本地 `lx.data.db` 歌单数据库
## Gson

- 组织：Google
- 组件：`com.google.code.gson:gson:2.13.1`
- 许可证：Apache License 2.0
- 用途：配置 JSON、LX 音源索引与曲目元数据序列化

## SPW Workshop API

- 项目：[Moriafly/spw-workshop-api](https://github.com/Moriafly/spw-workshop-api)
- 许可证：Apache License 2.0
- 用途：仅在编译期引用；运行时由 Salt Player 提供

## LX Music

- 项目：[lyswhut/lx-music-desktop](https://github.com/lyswhut/lx-music-desktop)
- 本项目实现的是 LX Music 公开的自定义源事件协议，不包含 LX Music 程序或音源脚本。目录搜索字段映射参考该项目的公开源码。
## Salt UI

- 项目：[Moriafly/SaltUI](https://github.com/Moriafly/SaltUI)
- 组件：`io.github.moriafly:salt-ui:3.1.0`
- 许可证：Apache License 2.0
- 用途：仅在编译期引用；内嵌页面在运行时复用 SPW 提供的 Salt UI、主题与控件

## JetBrains Compose

- 项目：[JetBrains/compose-multiplatform](https://github.com/JetBrains/compose-multiplatform)
- 许可证：Apache License 2.0
- 用途：仅在编译期引用；Compose 运行时由 SPW 提供

## SPW Hook Helper

- 项目：[GaBoron/SPW-Hook-Helper](https://github.com/GaBoron/SPW-Hook-Helper)
- 固定版本：`1.21.0-dev25-r1`
- 用途：只读解析当前 SPW 的宿主导航与 Compose 页面调用点，为顶部入口和内嵌页面提供稳定的适配边界
- 发行包中嵌入其 `io.github.gaboron.spwhooks` 导航适配类；宿主对象、Reflection 缓存与 Hook 句柄不会被持久化
