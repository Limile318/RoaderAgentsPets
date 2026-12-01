# RoaderAgent（Windows 桌面）

RoaderAgent 是 Windows 桌面上的 Agent 通知与监控工具。用户切到其他应用后，仍能知道后台
有哪些 Agent、哪些正在执行、哪些会话正在等待权限审批。桌宠按 **Agent 类型**（Codex、
OpenCode）展示状态，会话只用于后台身份验证、计数、去重和提醒「查看」的本地目标。

## 参考与素材来源

- 该工程的参考工程为 [Ark-Pets](https://github.com/isHarryh/Ark-Pets)。
- 像素头像以及软件图标素材来源为森空岛作者 **“地图延伸至此”**。

内置动态头像与程序图标仅用于本项目展示；公开发行前请自行确认对应素材的再分发授权。

## 已实现

- **执行 / 权限待审批双计数**：头像下方和信息面板按类型显示
  `Codex 执行中 1 · 权限待审批 1`、`OpenCode 权限待审批 2` 等正数项。同一会话最多计入
  两项中的一项；任意一项为正即保留该类型行，两项归零才移除。重复投递、同会话多请求只算 1。
- **气泡「查看」**：具体会话的提醒提供「查看」。按钮只传展示令牌，主进程在点击时复核令牌、
  来源代次、授权、请求存续和会话有效性，再由本地导航层选择原对话。没有经验证的原生入口时
  保持当前前台并显示「暂时无法打开原对话」；成功只收起本条气泡，查看与收起都不批准、拒绝
  或改变计数。
- **多个权限请求**：首条合格权限请求占用气泡和「查看」目标；后到请求即时计数，不排队、
  不补弹、不额外生成台词，也不延长临时置顶。释放后真正的新请求仍可正常提醒。
- **固定程序图标**：`assets/icons/amiya-app.ico`（16–256 px 共 9 层）用于 EXE 与快捷方式，
  `amiya-app.png`（256 × 256）用于托盘、面板、气泡、设置和渲染窗口。图标与动态头像独立。
- **登录自启动与单实例**：设置「启动」页可写入当前用户启动文件夹的固定
  `RoaderAgent.lnk`，目标为成品 `RoaderAgent.exe`，参数 `--startup`，工作目录为 EXE 目录，
  图标取 EXE 内嵌资源。重复保存只有一个条目；关闭只删除本应用条目。Windows 禁用、入口
  失效、同名冲突和写入失败均显示原因，不修改系统禁用记录。
- **事件上下文精准回复**：增强默认关闭；输入 ≤ 480 tokens、可选上下文 ≤ 80、输出 ≤ 96，
  每事件最多一次生成；供应商硬上限无法核实时使用本地台词。
- **四套内置动态头像**：`birthday-amiya`、`doctor-amiya`、`kaltsit`、`origin-amiya`
  随桌面 jar 分发，按实际帧、像素与时序去重。
- **全屏临时置顶**：合格提醒在首帧提交时无激活抬层，气泡在头像之上，原应用保持焦点；
  共享窗口最多 8 秒，连续替换不续期。
- **Agent 聚合与可信证据**：同类型多进程、多端点、多会话只产生一条 Agent 记录。存在、
  可接入和执行分开判定；普通进度、会话登记、心跳和历史快照不单独证明执行。Codex 使用经
  信任的 Hooks，OpenCode 使用已授权本机服务。
- **安全边界**：命名管道当前用户 DACL、拒绝远程；SQLite 单写者；渲染 IPC 只传 Agent 计数
  行与视觉资源，不传会话、项目、来源实例或原生事件；默认本地、关闭遥测；桌宠模型 Key 使用
  当前用户 DPAPI 存储。

## 目录结构

```text
core/             Agent 聚合、会话引擎、回复规则、渲染投影
connectors/       Codex / Claude Code Hook 安装与 OpenCode 只读客户端
desktop-app/      主进程、托盘、面板、设置、气泡、启动项与导航
pet-renderer/     JavaFX 透明桌宠渲染子进程
hook-bridge/      短生命周期 Hook 桥
ipc-win/          当前用户命名管道
storage-sqlite/   SQLite 单写者存储
acceptance-tests/ 跨模块验收测试
assets/icons/     固定程序图标（ICO/PNG）
```

## 构建与运行

要求：Windows 10/11、JDK 21、PowerShell 5.1+。仓库自带 Gradle Wrapper 8.10.2。

```powershell
# 测试（中文路径下建议使用 ASCII 目录联接脚本）
powershell -ExecutionPolicy Bypass -File .\scripts\test-windows.ps1

# 测试并构建 fat jar、文档副本与 jpackage app-image
powershell -ExecutionPolicy Bypass -File .\scripts\test-windows.ps1 -Dist

# 成品 GUI 入口（无需系统 Java）
.\build\dist\RoaderAgent\RoaderAgent.exe

# 既有 jar / 控制台诊断入口
.\build\dist\roaderagent.bat
.\build\dist\roaderagent-console.bat
```

`dist` 产物：

- `build/dist/RoaderAgent/RoaderAgent.exe`：jpackage app-image GUI 入口，使用阿米娅图标。
- `build/dist/RoaderAgent/runtime/`：自带运行时，保留 `java.exe`/`javaw.exe`，供渲染器与
  Hook 桥从同一运行时启动。
- `build/dist/roaderagent-*.jar`：兼容既有脚本与诊断的三个 fat jar。

## 首次使用

打开托盘 →「设置」：

1. **Codex**：阅读将写入的文件路径与工作区后显式启用。只添加带
   `roaderagent-hook-bridge` 标记的条目；保留其他 Hook 和审批策略。Codex 仍需在
   原 CLI 的 `/hooks` 中信任新增或变更条目。
2. **OpenCode**：可留空端点让 `opencode service status` 自动发现，或显式填写回环端点；
   输入用户授予的本机服务口令。口令只经 DPAPI 保存。
3. **启动**：需要登录后自动运行时，在「启动」页开启「开机自启动」；状态来自真实启动项
   文件与 Windows 启用状态。
4. **桌宠模型 / 台词**：默认关闭；仅在确认 HTTPS 端点后输入 Key 并启用。模型只接收角色
   字段、Agent 类型和事件类别，失败或超时保留本地台词。

## 目标版本探测

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\probe-targets.ps1
```

只打印 Codex/OpenCode 版本、OpenCode 服务状态、Codex hooks 路径和时间，不读取密钥。

## 已知限制

- **原对话正向跳转尚未满足**：Codex CLI 0.172.0 与 OpenCode 2.4.x 当前没有经本机实测确认
  的原生接口，可在共享终端窗口中选中既有对话；生产导航层因此返回「暂时无法打开原对话」，
  保持当前前台，不做标题、路径或最近活跃猜测。共享标签页选中、最小化恢复和真实系统拒绝
  切换仍需目标版本提供可验证入口后复测。
- 真实用户注销/重启后的登录自启、Windows 设置中手动禁用后的界面状态、托盘菜单与图标的
  目视验收仍需在目标机器执行。
- Codex 通用待答事件在当前 Hook 接入中没有已验证信号；OpenCode 的真实权限/表单待答、
  回复后恢复执行、断连重连后的权威执行重建仍需授权环境复测。
- 真实桌宠模型服务的关闭、鉴权失败、超时、迟到和不合规输出端到端样本仍需用户提供 Key。
- Claude Code 与 DeepSeek Harness 的 P1 实机验收需对应环境。
