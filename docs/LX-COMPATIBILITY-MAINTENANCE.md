# LX Music 兼容维护

## 基线

正式维护范围仅包含 `lyswhut/lx-music-desktop`。当前正式兼容两个稳定版本：

- `v2.12.7`：最新稳定版。
- `v2.12.6`：上一稳定版。

协议版本为 `2.0.0`，桌面运行环境标识为 `desktop`。任何新版本发布后，都需要先完成上游审计和协议回归，再更新 `compatibility/lx-music/index.json`、两个版本基线、`src/main/resources/lx-runtime-profile.json` 和契约测试。

## 半年审计

计划审计日期为每年 1 月 15 日和 7 月 15 日 03:00 UTC。GitHub Actions 工作流 `lx-compat-audit.yml` 同时支持手动触发。

手动审计：

```powershell
pwsh -NoProfile -File tools\audit-lx-compat.ps1
```

工作流审计并自动创建 issue：

```powershell
pwsh -NoProfile -File tools\audit-lx-compat.ps1 -CreateIssue
```

审计会比较最新 Release、上一稳定 Release、master 提交和以下关键文件：

- `src/main/modules/userApi/renderer/preload.js`
- `src/common/types/user_api.d.ts`
- `src/main/modules/userApi/main.ts`
- `src/main/modules/userApi/rendererEvent/rendererEvent.ts`
- `src/common/constants.ts`
- `package.json`

发现差异时只创建维护 issue，不自动修改契约。处理顺序为：

1. 阅读 `build/lx-compat-audit/lx-compat-audit.md`。
2. 运行 `pwsh -NoProfile -File tools\update-lx-compat.ps1` 更新基线元数据和文件摘要。
3. 人工检查 `contract.v2.0.0.json`，同步 API、事件、音源动作、音质和响应限制。
4. 根据官方运行观察更新 `lx-runtime-profile.json`。
5. 补充或修改合成夹具与测试。
6. 执行 `pwsh -NoProfile -File tools\verify.ps1`。
7. 关闭维护 issue，并按普通插件版本发布。

## 官方运行观察

先启动接收器：

```powershell
pwsh -NoProfile -File tools\capture-lx-runtime.ps1
```

再在官方 LX Music 中导入 `tools/lx-runtime-probe-source.js`，并将它设为当前音源。探针只采集白名单环境特征，最终写入：

```text
compatibility/lx-music/observations/latest.json
```

确认没有账号、Cookie、Token、真实接口地址、私人文件和完整屏幕数据后，将结果按稳定版本归档并替换对应的 pending 观察文件。

## 特征分类

- 必须一致：LX API、事件、音源动作、音质、请求响应字段和长度限制。
- 允许规范化：Navigator 稳定字段、User-Agent 形态、计时边界和调用栈类别。
- 明确不同：GraalJS 引擎和宿主应用身份。
- 无法观察：Electron 原生绑定、Chromium 内部状态和 V8 内部堆布局。

插件只承诺用户音源协议和可观察桌面特征兼容，不声称与 Electron 二进制内部完全等价。

## 真实音源测试

合成夹具保存在 `src/test/resources/lx-compat`。真实网络音源继续通过环境变量启用：

```powershell
$env:SPW_LX_LIVE = "1"
$env:SPW_LX_SOURCE_URL = "https://example.com/lx-source"
.gradlew.bat cleanTest test
```

真实地址和凭据不得写入仓库、测试报告或 CI 日志。
