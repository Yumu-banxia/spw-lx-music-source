# 安全策略

## 支持范围

安全修复面向仓库最新 GitHub Release 与 Steam 创意工坊版本。旧版插件仍可继续使用，但不再接收针对性修复。

## 私下报告

通过以下地址提交 GitHub Security Advisory：

https://github.com/Yumu-banxia/spw-lx-music-source/security/advisories/new

报告中说明受影响版本、SPW 版本、触发条件、影响范围和建议修复方式。可以附最小复现材料，材料中的音源地址、查询参数、账号 Token 和本机路径需要替换为占位值。

## 敏感数据

LX 音源地址可能包含账号标识和访问密钥。公开 Issue、讨论、日志、截图和 Pull Request 中不得出现完整网络音源地址。

提交日志前检查以下内容：

- URL 查询参数与 `key`、`token`、`cookie` 字段
- `%APPDATA%`、用户目录、Steam 安装目录等本机路径
- 网易云音乐 `MUSIC_U`、酷狗 Token 和其它平台凭据
- 回环服务访问日志中的完整媒体地址
- SQLite 查询输出中的私人歌单与文件路径

插件日志已经隐藏已知音源查询参数，其余外部日志仍需要人工检查。

## 处理目标

确认报告后优先发布补丁版本，更新 GitHub Release、SHA-256 文件和 Steam 创意工坊包。修复发布后可在 Advisory 中公开技术细节。
