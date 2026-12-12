#requires -Version 5.1
[CmdletBinding()]
param([switch]$VerifyOnly)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$apk = Join-Path $root 'build\ToolboxNext-0.1.0.apk'
$package = 'com.self.toolbox'
$signerSha1 = 'FFE1FF4DCC481509F4ADABD91FC5FEA4A384A0C4'
$signerSha256 = 'CC25853039CF371263BC76B54034B7230403AEAAFBE7881DB2D143F66EF9FBCD'

function Find-ToolboxSdk {
    $props = Join-Path $root 'local.properties'
    $local = if (Test-Path -LiteralPath $props) {
        $entry = Get-Content -LiteralPath $props | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
        if ($entry) { $entry.Substring(8).Trim().Replace('\:', ':').Replace('\\', '\') }
    }
    foreach ($path in @($local, $env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk")) {
        if ($path -and (Test-Path -LiteralPath (Join-Path $path 'build-tools') -PathType Container)) { return $path }
    }
    throw '未找到 Android SDK。请先配置 ANDROID_HOME。'
}

function Assert-ToolboxCertificate([string[]]$Lines) {
    $sha1 = @($Lines -match '^Signer #\d+ certificate SHA-1 digest:')
    $sha256 = @($Lines -match '^Signer #\d+ certificate SHA-256 digest:')
    if ($sha1.Count -ne 1 -or $sha256.Count -ne 1 -or
        $sha1[0].Split(':')[-1].Trim() -ne $signerSha1 -or $sha256[0].Split(':')[-1].Trim() -ne $signerSha256) {
        throw 'APK 签名证书与 Toolbox 正式签名不符。'
    }
}

function Assert-ToolboxPackage([string]$Id, [string]$Version, [string]$Code) {
    if ($Id -cne $package -or $Version -cne '0.1.0' -or $Code -cne '1') {
        throw '只允许安装 com.self.toolbox 0.1.0 (1)。请勿使用旧版或导出补丁。'
    }
}

function Confirm-ToolboxApk([string]$Sdk) {
    if (!(Test-Path -LiteralPath $apk -PathType Leaf) -or !(Test-Path -LiteralPath "$apk.sha256" -PathType Leaf)) {
        throw "缺少新版 APK 或配套的 .sha256 文件。请核对 $apk"
    }
    $expected = (Get-Content -LiteralPath "$apk.sha256" -Raw).Trim()
    if ($expected -cnotmatch '^[0-9A-F]{64}$' -or (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash -cne $expected) {
        throw 'APK 文件校验失败，已停止。'
    }
    $tools = Get-ChildItem -LiteralPath (Join-Path $Sdk 'build-tools') -Directory |
        Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' -and (Test-Path -LiteralPath "$($_.FullName)\lib\apksigner.jar") } |
        Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
    if (!$tools) { throw '请先安装 Android SDK Build-Tools 正式版。' }
    $java = if ($env:JAVA_HOME -and (Test-Path -LiteralPath "$env:JAVA_HOME\bin\java.exe")) {
        "$env:JAVA_HOME\bin\java.exe"
    } else { (Get-Command java.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source }
    $certificates = & $java -jar "$($tools.FullName)\lib\apksigner.jar" verify --print-certs $apk
    if ($LASTEXITCODE -ne 0) { throw 'APK 签名校验失败。' }
    Assert-ToolboxCertificate $certificates

    $aapt2 = Join-Path $tools.FullName 'aapt2.exe'
    $badging = $null
    if (Test-Path -LiteralPath $aapt2) {
        try {
            $lines = & $aapt2 dump badging $apk
            if ($LASTEXITCODE -eq 0) { $badging = $lines | Where-Object { $_ -match '^package:' } | Select-Object -First 1 }
        } catch { $badging = $null }
    }
    if ($badging -match "^package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'") {
        Assert-ToolboxPackage $Matches[1] $Matches[3] $Matches[2]
    } else {
        # If the native SDK executable is unavailable, bind Gradle's metadata to these exact APK bytes.
        $release = Join-Path $root 'app\build\outputs\apk\release'
        $metadata = Get-Content -LiteralPath "$release\output-metadata.json" -Raw -Encoding UTF8 | ConvertFrom-Json
        if ($metadata.variantName -cne 'release' -or @($metadata.elements).Count -ne 1 -or
            $metadata.elements[0].outputFile -cne 'app-release.apk' -or
            (Get-FileHash -LiteralPath "$release\app-release.apk" -Algorithm SHA256).Hash -cne $expected) {
            throw '无法确认 APK 身份，请检查 Android SDK Build-Tools 或本地正式构建产物。'
        }
        $element = $metadata.elements[0]
        Assert-ToolboxPackage $metadata.applicationId $element.versionName $element.versionCode
    }
    Write-Host '校验通过：Toolbox Next 0.1.0 (1) · com.self.toolbox · 文件摘要及正式签名一致。' -ForegroundColor Green
    return $expected
}

function Assert-ToolboxEndpoint([string]$Endpoint) {
    if ($Endpoint -notmatch '^((?:\d{1,3}\.){3}\d{1,3}):([1-9]\d{0,4})$' -or [int]$Matches[2] -gt 65535) {
        throw '请输入手机显示的 IPv4 地址和端口，例如 192.168.1.8:38123。'
    }
    $ip = $Matches[1]
    $address = $null
    if (![Net.IPAddress]::TryParse($ip, [ref]$address) -or $address.ToString() -cne $ip) { throw 'IP 地址无效。' }
}

function Install-ToolboxWireless([string]$Adb, [string]$Expected) {
    Write-Host '手机和电脑连接同一 Wi-Fi。打开手机的「开发者选项 → 无线调试」。'
    Write-Host '首次配对请点「使用配对码配对设备」。下一行先输入弹窗中的地址和端口，之后在 adb 的提示中输入配对码。'
    $pair = (Read-Host '配对地址 IP:端口（已配对请直接回车）').Trim()
    if ($pair) {
        Assert-ToolboxEndpoint $pair
        # Only adb reads the pairing code, directly from the interactive console.
        & $Adb pair $pair
        if ($LASTEXITCODE -ne 0) { throw '配对未成功，请打开新的配对弹窗后重试。' }
    }
    $target = (Read-Host '返回「无线调试」主页面，输入连接地址 IP:端口（通常与配对端口不同）').Trim()
    Assert-ToolboxEndpoint $target
    if ($pair -and $pair.Split(':')[0] -ne $target.Split(':')[0]) { throw '配对与连接 IP 不一致，请核对手机。' }
    $connection = & $Adb connect $target
    if ($LASTEXITCODE -ne 0 -or ($connection -join ' ') -notmatch '(?:^| )connected to ') {
        throw "连接失败。请核对无线调试主页面端口。$connection"
    }
    $state = & $Adb -s $target get-state
    if ($LASTEXITCODE -ne 0 -or ($state -join '').Trim() -cne 'device') { throw '目标手机未授权或不在线。' }
    $model = & $Adb -s $target shell getprop ro.product.model
    if ($LASTEXITCODE -ne 0 -or !$model) { throw '读取手机型号失败。' }
    $installed = & $Adb -s $target shell pm list packages $package
    if ($LASTEXITCODE -ne 0) { throw '无法检查手机上的应用。' }
    if (@($installed) -cmatch '^package:com\.self\.toolbox\s*$') { throw '手机上已有 Toolbox Next，已停止以避免覆盖。' }
    Write-Host "仅在 $model ($target) 上安装 Toolbox Next。原版保留，不自动授予应用权限。" -ForegroundColor Cyan
    if ((Read-Host '确认安装请输入 YES，其他输入取消') -cne 'YES') { Write-Host '已取消安装。'; return }
    if ((Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash -cne $Expected) { throw 'APK 已变化，已停止。' }
    Write-Host '如手机提示安装，请在手机上确认。'
    $result = & $Adb -s $target install -R $apk
    if ($LASTEXITCODE -ne 0 -or !(@($result) -match '^Success\s*$')) { throw "安装未成功。$result" }
    $after = & $Adb -s $target shell pm list packages --show-versioncode $package
    if ($LASTEXITCODE -ne 0 -or !(@($after) -cmatch '^package:com\.self\.toolbox\s+versionCode:1\s*$')) {
        throw '已提交安装，但未能核实手机上的版本。请查看手机应用信息。'
    }
    Write-Host '已验证安装成功。若要迁入备份，请先进入全局设置 → 本机迁移，再打开待办、阅读或云同步。' -ForegroundColor Green
}

try {
    $sdk = Find-ToolboxSdk
    $digest = Confirm-ToolboxApk $sdk
    if (!$VerifyOnly) {
        $adb = Join-Path $sdk 'platform-tools\adb.exe'
        if (!(Test-Path -LiteralPath $adb -PathType Leaf)) { throw '请先安装 Android SDK Platform-Tools。' }
        Install-ToolboxWireless $adb $digest
    }
} catch {
    Write-Host "已停止。$($_.Exception.Message)" -ForegroundColor Red
    exit 1
}
