#requires -Version 5.1
<#
.SYNOPSIS
    一键启动智能导诊系统：中间件虚拟机（无界面后台）→ 后端 Spring Boot → 前端 Vite。
.EXAMPLE
    mw-up.cmd                 启动中间件、重启或启动本项目后端、复用已运行的前端
    mw-up.cmd mw              只启动中间件（虚拟机 + 四个中间件端口）
    mw-up.cmd status          查看全部状态
    mw-up.cmd stop            挂起虚拟机（后端与前端不受影响，要停请直接关它们的窗口）
    mw-up.cmd up -Rebuild     先关闭本项目旧后端，再重新打包并启动
#>
param(
    [ValidateSet('up', 'mw', 'status', 'stop')]
    [string]$Action = 'up',
    [switch]$Rebuild,
    [ValidateRange(1, 86400)]
    [int]$TimeoutSec = 240
)

$ErrorActionPreference = 'Stop'
$Vmrun = Join-Path ${env:ProgramFiles(x86)} 'VMware\VMware Workstation\vmrun.exe'
$Vmx = 'D:\u2\u2.vmx'
$MiddlewareHost = '192.168.193.131'
if ($env:GUIDE_VMRUN) { $Vmrun = $env:GUIDE_VMRUN }
if ($env:GUIDE_VMX) { $Vmx = [IO.Path]::GetFullPath($env:GUIDE_VMX) }
if ($env:GUIDE_MW_HOST) { $MiddlewareHost = $env:GUIDE_MW_HOST }
$Ports = [ordered]@{ Redis = 6379; MinIO = 9000; pgvector = 5432; Elasticsearch = 9200 }
$RepoRoot = Split-Path $PSScriptRoot -Parent
$Jar = Join-Path $RepoRoot 'backend\admin\target\admin-0.0.1-SNAPSHOT.jar'
$JavaHome = 'C:\Program Files\Java\jdk-17'
if ($env:GUIDE_JAVA_HOME) { $JavaHome = $env:GUIDE_JAVA_HOME }
$BackendPort = 8080
$FrontendPort = 5173

function Test-VmRunning {
    $running = & $Vmrun list
    if ($LASTEXITCODE -ne 0) { throw 'vmrun list 失败，无法确认虚拟机状态。' }
    return @($running | ForEach-Object { $_.Trim() }) -contains $Vmx
}

function Test-VmxProcess {
    # 挂起写盘时目标可能已从 vmrun list 消失。无权查看命令行时保守地继续等待。
    $pattern = '(?:^|[\s"])' + [regex]::Escape($Vmx) + '(?:$|[\s"])'
    foreach ($vm in Get-CimInstance -ClassName Win32_Process -Filter "Name='vmware-vmx.exe'") {
        if (-not $vm.CommandLine -or $vm.CommandLine -match $pattern) { return $true }
    }
    return $false
}

function Test-VmBusy {
    return (Test-VmRunning) -or (Test-VmxProcess)
}

function Test-Port([string]$HostName, [int]$Port) {
    # 按地址族建套接字：默认 TcpClient 是 IPv4 套接字，直接连 ::1 会失败；Vite 默认只绑 [::1]
    try { $addrs = [System.Net.Dns]::GetHostAddresses($HostName) } catch { return $false }
    foreach ($a in $addrs) {
        $client = New-Object -TypeName System.Net.Sockets.TcpClient -ArgumentList $a.AddressFamily
        try {
            $async = $client.BeginConnect($a, $Port, $null, $null)
            if ($async.AsyncWaitHandle.WaitOne(800) -and $client.Connected) { return $true }
        } catch {
        } finally {
            $client.Close()
        }
    }
    return $false
}

function Get-MwState {
    $state = [ordered]@{}
    foreach ($name in $Ports.Keys) { $state[$name] = Test-Port $MiddlewareHost $Ports[$name] }
    return $state
}

function Format-MwState($state) {
    ($state.GetEnumerator() | ForEach-Object {
        if ($_.Value) { "$($_.Key) 就绪" } else { "$($_.Key) 等待中" }
    }) -join '   '
}

function Start-Middleware {
    if (-not (Test-VmRunning)) {
        $started = $false
        for ($attempt = 1; $attempt -le 3 -and -not $started; $attempt++) {
            Write-Host "正在后台启动/恢复虚拟机（第 $attempt 次尝试，不打开 VMware 窗口）……"
            & $Vmrun start $Vmx nogui 2>&1 | ForEach-Object { Write-Host "  vmrun: $_" }
            # 等挂起残留进程收尾，并确认虚拟机真的进入运行列表
            $checkDeadline = (Get-Date).AddSeconds(20)
            while ((Get-Date) -lt $checkDeadline) {
                if (Test-VmRunning) { $started = $true; break }
                Start-Sleep -Seconds 2
            }
        }
        if (-not $started) {
            Write-Host "虚拟机启动失败。请在 VMware Workstation 中检查锁占用或待确认的弹窗，手动启动后重试。" -ForegroundColor Red
            exit 1
        }
    }

    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    $elapsed = 0
    while ($true) {
        $state = Get-MwState
        Write-Host ("[{0,3}s] {1}" -f $elapsed, (Format-MwState $state))
        if ($state.Values -notcontains $false) {
            Write-Host "中间件全部就绪。" -ForegroundColor Green
            return
        }
        if ((Get-Date) -ge $deadline) {
            $missing = ($state.GetEnumerator() | Where-Object { -not $_.Value } |
                ForEach-Object { "$($_.Key)($($Ports[$_.Key]))" }) -join '、'
            Write-Host "$TimeoutSec 秒内未就绪：$missing。可连入虚拟机 $MiddlewareHost 检查 docker ps。" -ForegroundColor Yellow
            exit 1
        }
        Start-Sleep -Seconds 3
        $elapsed += 3
    }
}

function Build-Backend {
    Write-Host "正在打包后端（跳过单测，首次约 1–3 分钟）……"
    $mvn = (Get-Command mvn.cmd -ErrorAction SilentlyContinue).Source
    if (-not $mvn) { $mvn = (Get-Command mvn -ErrorAction Stop).Source }
    Push-Location $RepoRoot
    $oldJh = $env:JAVA_HOME
    try {
        if (Test-Path $JavaHome) { $env:JAVA_HOME = $JavaHome }
        # admin 自身没变时也要生成新 JAR，让 Spring Boot 重新装入子模块。
        $buildArgs = @('-f', 'backend/pom.xml', '-B', '-pl', 'admin', '-am', 'package',
            '-DskipTests', '-Dmaven.jar.forceCreation=true', '-Dstdout.encoding=UTF-8')
        & $mvn -o @buildArgs
        if ($LASTEXITCODE -ne 0) {
            Write-Host "离线打包失败，改为联网拉取依赖再试……" -ForegroundColor Yellow
            & $mvn @buildArgs
            if ($LASTEXITCODE -ne 0) { throw "后端打包失败（mvn exit $LASTEXITCODE）" }
        }
    } finally {
        $env:JAVA_HOME = $oldJh
        Pop-Location
    }
}

function Get-BackendListenerIds {
    # 同一进程可能同时监听 IPv4、IPv6，只处理一次。
    Get-NetTCPConnection -LocalPort $BackendPort -State Listen -ErrorAction SilentlyContinue |
        Select-Object -ExpandProperty OwningProcess -Unique
}

function Test-ProjectBackend($Info) {
    if ($Info.Name -notin @('java.exe', 'javaw.exe') -or -not $Info.CommandLine) { return $false }
    $line = $Info.CommandLine.Replace('/', '\')
    if ($line -match '(?:^|\s)-jar\s+(?:"([^"]+)"|(\S+))') {
        return ($Matches[1] -eq $Jar -or $Matches[2] -eq $Jar)
    }

    # Maven 或 IDE 直接运行主类时，还需匹配本仓库的编译目录。
    $classes = [regex]::Escape((Join-Path $RepoRoot 'backend\admin\target\classes'))
    return ($line -match '(?:^|\s)com\.guide\.admin\.GuideApplication(?=\s|$)' -and
            $line -match ('(?:^|[\s";])' + $classes + '\\?(?=[\s";]|$)'))
}

function Stop-PreviousBackend {
    $owners = @(Get-BackendListenerIds)
    if ($owners.Count -eq 0) {
        if (Test-Port 'localhost' $BackendPort) { throw "端口 $BackendPort 已占用，无法读取监听进程。" }
        return
    }
    if ($owners.Count -gt 1) { throw "端口 $BackendPort 有多个监听进程（PID $($owners -join ', ')），未关闭任何进程。" }

    $ownerId = $owners[0]
    $info = Get-CimInstance -ClassName Win32_Process -Filter "ProcessId=$ownerId"
    if (-not (Test-ProjectBackend $info)) {
        throw "端口 $BackendPort 已被 PID $ownerId 占用，无法确认属于当前项目，未关闭该进程。请检查端口占用。"
    }
    # 固定进程句柄并核对启动时间，避免原进程退出、PID 被复用时误停。
    $running = Get-Process -Id $ownerId
    $null = $running.Handle
    if ([Math]::Abs(($running.StartTime - $info.CreationDate).TotalMilliseconds) -ge 1) {
        throw "端口 $BackendPort 的进程已变化，请重新运行脚本。"
    }
    Write-Host "正在重启本项目后端（端口 $BackendPort，原 PID $ownerId）……"
    Stop-Process -InputObject $running -Force
    if (-not $running.WaitForExit(15000)) { throw "旧后端 PID $ownerId 未在 15 秒内退出。" }
    if (@(Get-BackendListenerIds).Count) { throw "端口 $BackendPort 已被其他进程接管，已中止启动。" }
}

function Start-Backend {
    $java = Join-Path $JavaHome 'bin\java.exe'
    if (-not (Test-Path $java)) { $java = (Get-Command java -ErrorAction Stop).Source }
    # Windows 会锁住正在运行的 JAR，重新打包前必须等旧进程退出。
    Stop-PreviousBackend
    if ($Rebuild -or -not (Test-Path -LiteralPath $Jar -PathType Leaf)) { Build-Backend }
    Write-Host "启动后端：java -jar $Jar"
    # 双击入口时保留可手动关闭的控制台，重定向执行时在后台运行。
    $style = if ([Console]::IsOutputRedirected) { 'Hidden' } else { 'Normal' }
    $backend = Start-Process -FilePath $java -WorkingDirectory $RepoRoot -WindowStyle $style -PassThru `
        -ArgumentList '-jar', "`"$Jar`""

    $deadline = (Get-Date).AddSeconds(240)
    while ((Get-Date) -lt $deadline) {
        if ($backend.HasExited) { throw "后端已退出（退出码 $($backend.ExitCode)），请检查 temp\logs\guide.log。" }
        if ((Test-Port 'localhost' $BackendPort) -and (@(Get-BackendListenerIds) -contains $backend.Id)) {
            Write-Host "后端已就绪（PID $($backend.Id)）：http://localhost:$BackendPort" -ForegroundColor Green
            return
        }
        Start-Sleep -Seconds 3
    }
    throw "后端 240 秒内未在 $BackendPort 监听，请检查 temp\logs\guide.log。"
}

function Start-Frontend {
    if (Test-Port 'localhost' $FrontendPort) {
        Write-Host "前端 5173 已在运行，跳过启动。" -ForegroundColor Green
        return
    }
    $npm = (Get-Command npm.cmd -ErrorAction SilentlyContinue).Source
    if (-not $npm) { $npm = (Get-Command npm -ErrorAction Stop).Source }
    Write-Host "启动前端（新窗口）：npm run dev"
    Start-Process -FilePath $npm -WorkingDirectory (Join-Path $RepoRoot 'frontend') -WindowStyle Normal `
        -ArgumentList 'run', 'dev'

    $deadline = (Get-Date).AddSeconds(90)
    while ((Get-Date) -lt $deadline) {
        if (Test-Port 'localhost' $FrontendPort) {
            Write-Host "前端已就绪：http://localhost:$FrontendPort" -ForegroundColor Green
            return
        }
        Start-Sleep -Seconds 2
    }
    Write-Host "前端 90 秒内未在 5173 监听，请查看前端窗口的报错。" -ForegroundColor Red
    exit 1
}

function Show-Status {
    $vmText = if (Test-VmRunning) { '虚拟机运行中' } elseif (Test-VmxProcess) { '虚拟机收尾中/挂起中' } else { '虚拟机未运行' }
    $state = Get-MwState
    $be = if (Test-Port 'localhost' $BackendPort) { '后端 就绪' } else { '后端 未运行' }
    $fe = if (Test-Port 'localhost' $FrontendPort) { '前端 就绪' } else { '前端 未运行' }
    Write-Host "[$vmText]"
    Write-Host ("  " + (Format-MwState $state))
    Write-Host ("  " + $be + "   " + $fe)
    if ($state.Values -contains $false) { exit 1 }
    exit 0
}

if ($MyInvocation.InvocationName -eq '.') { return }

if (-not (Test-Path $Vmrun)) {
    Write-Host "找不到 vmrun：$Vmrun" -ForegroundColor Red
    exit 1
}

switch ($Action) {
    'stop' {
        if (Test-VmRunning) {
            & $Vmrun suspend $Vmx 2>&1 | Out-Null
            if ($LASTEXITCODE -ne 0) { & $Vmrun suspend $Vmx hard 2>&1 | Out-Null }
        } elseif (-not (Test-VmxProcess)) {
            Write-Host "虚拟机未在运行。"
            exit 0
        }
        # vmrun suspend 会在挂起真正写盘完成前返回，必须等 vmware-vmx 进程退出，否则紧接着启动会撞锁
        $deadline = (Get-Date).AddSeconds(90)
        while ((Get-Date) -lt $deadline -and (Test-VmBusy)) {
            Start-Sleep -Seconds 2
        }
        if (Test-VmBusy) {
            Write-Host "挂起 90 秒内未完成，请稍后重试 status。" -ForegroundColor Yellow
            exit 1
        }
        Write-Host "虚拟机已挂起（后端与前端进程未结束）。"
        exit 0
    }
    'status' { Show-Status }
}

Start-Middleware
if ($Action -eq 'mw') { exit 0 }
Start-Backend
Start-Frontend
Write-Host "全部就绪：前端 http://localhost:$FrontendPort ，患者端/管理端由此进入。" -ForegroundColor Green
