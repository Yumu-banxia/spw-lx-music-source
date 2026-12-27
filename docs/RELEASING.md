# 发布说明

## 发布前准备

1. 更新 `build.gradle.kts` 中的 `version`，格式为语义化版本。
2. 在 `CHANGELOG.md` 增加 `## <version>` 小节，写清用户可见变化与兼容性说明。
3. 运行默认测试与包校验。

```powershell
pwsh -NoProfile -File tools\verify.ps1
```

4. 在可用的实机环境验证宿主启动、热更新、播放、封面、歌词、下载、歌单导入和曲库映射。
5. 确认 `libs`、`reference`、日志、密钥与个人路径没有进入提交。

## 发布资产

`tools\prepare-release.ps1` 从 `CHANGELOG.md` 提取对应版本说明，生成 GitHub Release 说明、`.sha256` 文件和发布附件。

```powershell
pwsh -NoProfile -File tools\prepare-release.ps1 -Tag v0.6.1
```

发布包位于 `build\release\assets`：

```text
plugin-com.lxs4spw.lx.source-0.6.1.spmod
plugin-com.lxs4spw.lx.source-0.6.1.spmod.sha256
```

GitHub Release 与 Steam 创意工坊必须上传同一个 `.spmod`。GitHub Release 同时保留 `.sha256` 文件。

## 自动化发布

`.github/workflows/release.yml` 在推送 `v*` 标签时执行以下检查：

1. 检出完整标签历史。
2. 使用 JDK 25 运行 `tools\verify.ps1`。
3. 校验标签版本与 Gradle 版本一致。
4. 生成 `.spmod`、`.sha256` 和 Release 说明。
5. 创建或更新 GitHub Release。

发布步骤：

```powershell
git tag -a v0.6.1 -m "LX Music source bridge 0.6.1"
git push origin main
git push origin v0.6.1
```

## Steam 创意工坊

Steam 条目上传与 GitHub Release 相同的 `.spmod`。封面使用小于 1 MB 的 PNG、JPG 或 GIF 文件。Steam 描述中同时写入项目仓库和 GitHub Release 地址，便于非 Steam 用户直接下载。

上传前检查 Steam 条目描述包含以下信息：

- 支持的 SPW 版本
- Java、音源地址与本地 LX Music 数据库要求
- 插件权限和隐私说明
- 已知兼容性问题与反馈地址
- GitHub Release 下载地址
- MIT + NO CLAUDE License（MITNC-1.0）与第三方组件说明

## GitHub 仓库设置

公开插件仓库的 About 区域需要添加官方要求的 topic：

```powershell
gh repo edit Yumu-banxia/spw-lx-music-source --add-topic salt-player-plugins
```

同时建议在 About 中填写以下内容：

```text
Description: LX Music custom source bridge for Salt Player for Windows
Website: https://github.com/Yumu-banxia/spw-lx-music-source/releases/latest
Topics: salt-player-plugins, salt-player, spw, lx-music, graaljs, compose-desktop
```

每次发布后核对 Release 资产、下载地址、SHA-256 和 Steam 条目描述。
