# 一键启动脚本使用说明

在 Windows 上双击 [mw-up.cmd](mw-up.cmd)，或在仓库根目录执行 `.\scripts\mw-up.cmd`。入口调用同目录的 [mw-up.ps1](mw-up.ps1)，依次恢复 VMware 虚拟机、等待四个中间件端口、启动 Spring Boot 和 Vite。后端和前端分别在独立窗口中运行，重复执行会跳过已监听的端口。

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
| `scripts\mw-up.cmd up -Rebuild` | 仅在 8080 空闲时重新打包并启动后端。若端口已占用，会跳过打包和启动 |
| `scripts\mw-up.cmd up -TimeoutSec 300` | 自定义中间件端口等待超时时间（秒），默认 `240` |

## 执行细节

- 端口检查同时尝试 `localhost` 的 IPv4 和 IPv6 地址。端口可达只说明有进程监听，需在浏览器打开 [患者端](http://localhost:5173/) 确认登录及接口可用。
- `stop` 只挂起指定虚拟机，最多等待 90 秒，直到目标从运行列表消失且对应的 `vmware-vmx` 进程退出。若无法读取进程命令行，脚本会保守等待。遇到锁占用时，请在 VMware Workstation 中核对状态，脚本会保留所有 `.lck` 目录。
- 缺少后端 JAR 或指定 `-Rebuild` 时，先执行 `mvn -o -f backend/pom.xml -B -pl admin -am package -DskipTests`，离线失败后联网重试。后端从仓库根目录启动。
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
- **后端 240 秒内未在 8080 监听 / 前端 90 秒内未在 5173 监听**：直接查看新弹出的后端或前端窗口中的报错信息。
- **修改了后端代码或 `application-local.yml` 后没生效**：`application-local.yml` 会打进 jar，需先关掉原后端窗口，再运行 `scripts\mw-up.cmd up -Rebuild`。
- **关闭整套服务**：手动关闭后端和前端的命令行窗口，再运行 `scripts\mw-up.cmd stop` 挂起虚拟机。

## 相关目录

- `scripts/sql/`：MySQL / pgvector 初始化与迁移脚本，说明见 [`scripts/sql/README.md`](sql/README.md)。
