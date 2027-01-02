# 一键启动脚本使用说明

在 Windows 上双击 [mw-up.cmd](mw-up.cmd)，或在仓库根目录执行 `.\scripts\mw-up.cmd`。入口调用同目录的 [mw-up.ps1](mw-up.ps1)，依次恢复 VMware 虚拟机、等待四个中间件端口、启动 Spring Boot 和 Vite。重复执行会自动重启 8080 上的本项目后端，复用已运行的 5173 前端。只想检查服务时请用 `status`。

## 前置条件

- Windows + PowerShell 5.1 及以上
- VMware Workstation（含 `vmrun.exe`），虚拟机已配置好 Docker 开机自启
- 虚拟机内的 Redis（6379）、MinIO（9000）、pgvector（5432）、Elasticsearch（9200）容器已设置为随 Docker 启动
- 本机 MySQL（3306）已启动（脚本**不**负责启停 MySQL）
- 本机已安装 JDK 17、Maven（打包时使用）和 Node.js / npm。首次在仓库根目录运行 `npm --prefix frontend ci`
- 先按[快速开始](../README.md#快速开始)初始化数据库并创建本机 `application-local.yml`。已有库请按 [SQL 升级说明](sql/README.md)完成迁移，脚本不会自动改表

## 常用用法

以下命令在仓库根目录运行。首次使用建议先执行 `status`，确认虚拟机和端口符合本机配置。

| 命令 | 作用 |
| --- | --- |
| `scripts\mw-up.cmd` | 一键启动：中间件虚拟机 → 后端（8080）→ 前端（5173） |
| `scripts\mw-up.cmd mw` | 只启动/唤醒虚拟机并等待 4 个中间件端口就绪 |
| `scripts\mw-up.cmd status` | 查看虚拟机、4 个中间件端口、后端、前端当前状态 |
| `scripts\mw-up.cmd stop` | 挂起虚拟机（**不会**关闭后端和前端窗口） |
| `scripts\mw-up.cmd up -Rebuild` | 关闭本项目旧后端，重新打包并启动，再检查前端 |
| `scripts\mw-up.cmd up -TimeoutSec 300` | 自定义中间件端口等待超时时间（秒），默认 `240` |

## 执行细节

- 端口检查同时尝试 `localhost` 的 IPv4 和 IPv6 地址。端口可达只说明有进程监听，需在浏览器打开 [患者端](http://localhost:5173/) 确认登录及接口可用。
- `stop` 只挂起指定虚拟机，最多等待 90 秒，直到目标从运行列表消失且对应的 `vmware-vmx` 进程退出。若无法读取进程命令行，脚本会保守等待。遇到锁占用时，请在 VMware Workstation 中核对状态，脚本会保留所有 `.lck` 目录。
- 普通启动复用已有 JAR。若 8080 已有本项目后端，脚本会先停止旧进程并等待退出，释放 Windows 对 JAR 的占用。重启会中断进行中的请求。新进程接管 8080 后才报告就绪。
- 缺少后端 JAR 或指定 `-Rebuild` 时，脚本用 Maven 重新生成各模块 JAR 并打包到启动器中。优先离线打包，失败后联网重试。后端从仓库根目录启动。双击启动时可直接关闭后端控制台，重定向输出时后端在后台运行。
- 成功查询虚拟机状态后，`status` 仅根据四个中间件端口返回退出码，全部就绪为 `0`，否则为 `1`。前端、后端状态单独列出。

## 本机配置

可在当前 PowerShell 窗口设置环境变量，随后从同一窗口执行命令。修改中间件地址时，请同时核对后端连接配置。

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `GUIDE_VMRUN` | `%ProgramFiles(x86)%\VMware\VMware Workstation\vmrun.exe` | VMware 控制程序 |
| `GUIDE_VMX` | `D:\u2\u2.vmx` | 虚拟机配置文件完整路径 |
| `GUIDE_MW_HOST` | `192.168.193.131` | 探测中间件端口的主机 |
| `GUIDE_JAVA_HOME` | `C:\Program Files\Java\jdk-17` | JDK 17 目录 |

```powershell
$env:GUIDE_VMX = 'D:\VMs\guide\guide.vmx'
$env:GUIDE_MW_HOST = '192.168.56.10'
.\scripts\mw-up.cmd status
```

## 常见问题

- **提示某个中间件端口超时未就绪**：连入虚拟机执行 `docker ps -a` 检查对应容器状态；若未设自启，可执行：
  ```bash
  docker update --restart unless-stopped es redis minio pgvector
  docker start es
  ```
- **虚拟机启动失败**：打开 VMware Workstation 检查是否有弹窗等待确认，或手动启动虚拟机后重跑脚本。
- **8080 被占用时**，脚本只自动关闭运行当前仓库 JAR 的 Java 进程，或同时匹配本仓库编译目录和 `com.guide.admin.GuideApplication` 主类的进程。遇到其他程序、多个进程或命令行无法核实时，请根据提示核对 PID。
- **后端或前端未就绪时**，查看启动窗口的报错信息，后端日志在 `temp/logs/guide.log`。
- **修改后端代码或 `application-local.yml` 后**，直接运行 `scripts\mw-up.cmd up -Rebuild` 即可将变化打进 JAR。
- **关闭整套服务**：手动关闭后端和前端的命令行窗口，再运行 `scripts\mw-up.cmd stop` 挂起虚拟机。

## 相关目录

- `scripts/sql/`：MySQL / pgvector 初始化与迁移脚本，说明见 [`scripts/sql/README.md`](sql/README.md)。
