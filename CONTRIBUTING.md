# 贡献指南

本仓库维护 SPW LX Music 音源桥插件、宿主适配层、测试和发布工具。提交修改前先阅读 [开发说明](docs/DEVELOPMENT.md) 与 [宿主兼容性](docs/HOST-COMPATIBILITY.md)。

## 环境要求

- Windows 10 或 Windows 11
- PowerShell 7
- JDK 25，使用 Temurin 25 可复现 CI 构建
- 可访问 Gradle Plugin Portal、Maven Central 与 JitPack

工程使用 Gradle Wrapper，不需要安装额外 Gradle 版本。

```powershell
.\gradlew.bat clean test plugin
pwsh -NoProfile -File tools\verify.ps1
```

`tools\verify.ps1` 会清理旧构建、运行测试、检查 `.spmod` 的关键类、运行时依赖和官方清单字段，最后输出包大小与 SHA-256。

## 联调环境变量

真实音源联调默认关闭，避免测试依赖外部服务。

```powershell
$env:SPW_LX_LIVE = "1"
$env:SPW_LX_SOURCE_URL = "https://example.com/lx-source"
pwsh -NoProfile -File tools\verify.ps1 -Live
```

其它可选联调开关：

```text
SPW_LX_PLAYLIST_LIVE=1
SPW_LX_COVER_LIVE=1
```

真实地址、歌单链接和账号 Token 只能放在本机临时环境中，禁止写入测试文件、源码、Issue、提交信息或发布附件。

## 修改要求

宿主 Hook 修改必须同时处理能力探测失败、权限缺失、宿主版本变化和扩展冲突。新增或调整宿主入口时，使用 `HostCompatibility` 记录 `AVAILABLE`、`DEGRADED`、`UNAVAILABLE` 状态，并为界面入口、播放、封面、歌词和映射提供可确认的降级行为。

涉及 SPW-Lyrics 的修改必须验证插件单独运行、SPW-Lyrics 已加载、SPW-Lyrics 处于待启动状态三种场景。

涉及曲库写入的修改必须验证 SQLite 连接关闭、WAL 检查点、Steam Cloud 同步和映射清理。测试数据只能写入临时目录。

## 依赖与许可证

新增第三方依赖前确认许可证与运行方式。运行时 JAR 放入 `lib`，编译期依赖保持 `compileOnly`，避免把宿主已经提供的 Compose、Salt UI 或 Workshop API 重复打入安装包。

新增或修改第三方代码时同步更新 `THIRD_PARTY_NOTICES.md`。`libs/spw-hook-helper-1.21.0-dev25-r1.jar` 是本工程固定版本的构建依赖，修改来源或版本时同时更新说明。

## 提交前检查

- 默认测试与 `tools\verify.ps1` 全部通过。
- 修改宿主 Hook 时补充降级测试或记录实机验证结果。
- 用户可见变化写入 `CHANGELOG.md`。
- 发布前同步更新 `build.gradle.kts` 中的 `version`。
- 提交内容不包含音源密钥、查询参数、日志、个人路径、`reference/`、`build/` 或本地安装包。
- Pull Request 描述写明修改范围、验证命令、宿主版本和未验证事项。

## Issue 与安全报告

普通缺陷与功能建议使用 `.github/ISSUE_TEMPLATE` 中的表单。音源密钥泄露、代码执行、权限绕过、任意文件访问和隐私问题通过 GitHub Security Advisories 私下报告，方式见 [SECURITY.md](SECURITY.md)。
