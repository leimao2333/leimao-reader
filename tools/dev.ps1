<#
.SYNOPSIS
    磊毛阅读开发快捷脚本（构建 / 测试 / 安装 / 签名校验 / 日志 / Venera 工具）。

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File tools\dev.ps1 -Action build
    powershell -ExecutionPolicy Bypass -File tools\dev.ps1 -Action verify
    powershell -ExecutionPolicy Bypass -File tools\dev.ps1 -Action probe -Rest --scenario search
#>
param(
    [Parameter(Position = 0)]
    [ValidateSet('build', 'test', 'lint', 'install', 'release', 'verify', 'smoke', 'probe', 'logcat', 'check', 'help')]
    [string]$Action = 'help',

    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$Rest
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path | Split-Path -Parent
Set-Location $root

function Invoke-Gradle {
    param([string[]]$Tasks)
    & "$root\gradlew.bat" @Tasks
    if ($LASTEXITCODE -ne 0) { throw "Gradle 失败：$($Tasks -join ' ')" }
}

function Show-Help {
    @'
用法：powershell -ExecutionPolicy Bypass -File tools\dev.ps1 -Action <动作> [参数]

动作：
  build     构建 debug APK（assembleDebug）
  test      跑 debug 单元测试（testDebugUnitTest）
  lint      跑 debug lint（lintDebug）
  install   构建并安装 debug 包到已连接设备
  release   构建全部 release APK（assembleRelease，按 ABI 拆分）
  verify    校验 arm64 release 包签名与 SHA-256 指纹
  smoke     跑 Venera runtime 冒烟测试（Node，无需 WebView）
  probe     跑 Venera 源探针，剩余参数原样透传
  logcat    只显示本应用相关 tag 的日志（Ctrl+C 退出）
  check     test + smoke，快速回归
  help      显示本帮助
'@ | Write-Output
}

switch ($Action) {
    'build'   { Invoke-Gradle @('assembleDebug') }
    'test'    { Invoke-Gradle @('testDebugUnitTest') }
    'lint'    { Invoke-Gradle @('lintDebug') }
    'install' { Invoke-Gradle @('installDebug') }
    'release' { Invoke-Gradle @('assembleRelease') }
    'check'   { Invoke-Gradle @('testDebugUnitTest'); & "$root\tools\dev.ps1" -Action smoke }

    'smoke' {
        if (-not (Get-Command node -ErrorAction SilentlyContinue)) { throw '未找到 node，无法跑 Venera 冒烟测试' }
        & node "$root\tools\venera-runtime-smoke.js"
        if ($LASTEXITCODE -ne 0) { throw 'Venera 冒烟测试失败' }
    }

    'probe' {
        if (-not (Get-Command node -ErrorAction SilentlyContinue)) { throw '未找到 node，无法跑 Venera 源探针' }
        & node "$root\tools\venera-source-probe.js" @Rest
        if ($LASTEXITCODE -ne 0) { throw 'Venera 源探针失败' }
    }

    'logcat' {
        & adb logcat -v time '*:S' 'VeneraProbe:V' 'VeneraEngine:V' 'Venera:V' 'ComicReader:V' 'VideoBuffer:V' 'NovelReader:V' 'AndroidRuntime:E'
        if ($LASTEXITCODE -ne 0) { throw 'adb logcat 失败，请确认 adb 在 PATH 中且设备已连接' }
    }

    'verify' {
        $apk = Join-Path $root 'app\build\outputs\apk\release\app-arm64-v8a-release.apk'
        if (-not (Test-Path $apk)) { throw "找不到 release 包：$apk（先跑 -Action release）" }

        $sdk = $env:ANDROID_HOME
        if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
        if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
        $buildTools = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending | Select-Object -First 1
        if (-not $buildTools) { throw '未找到 Android SDK build-tools，请设置 ANDROID_HOME' }

        $apksigner = Join-Path $buildTools.FullName 'apksigner.bat'
        if (-not (Test-Path $apksigner)) { $apksigner = Join-Path $buildTools.FullName 'apksigner' }
        & $apksigner verify -v $apk
        if ($LASTEXITCODE -ne 0) { throw 'apksigner verify 失败' }

        $certs = & $apksigner verify --print-certs $apk 2>&1 | Out-String
        Write-Output $certs
        $expected = '0dece99b5a1ecb661b6e482da57d8c2a682a7a2458490d532955bd5cdc2cced0'
        if ($certs -match $expected) {
            Write-Output '签名指纹校验通过。'
        } else {
            throw "签名指纹不匹配，期望：$expected"
        }
    }

    default { Show-Help }
}

