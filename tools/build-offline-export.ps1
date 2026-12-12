# Build a separately signed, optional export update for existing installations.
# No device access, installation, publishing, account access or changes to the active source tree.
[CmdletBinding()]
param([switch]$PrepareOnly, [string[]]$GradleOptions = @())

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$baseline = '7a70fb567a832f0735c3e35bd68ac3378560e158'
$build = [System.IO.Directory]::CreateDirectory((Join-Path $root 'build')).FullName
$work = Join-Path $build ('export-' + [guid]::NewGuid().ToString('N').Substring(0,8))
$source = Join-Path $work 'src'
$archive = Join-Path $work 'base.zip'
$utf8 = [System.Text.UTF8Encoding]::new($false)

function Update-ExportSource {
    param([string]$Path, [string]$Before, [string]$After)
    $target = Join-Path $source $Path
    $text = [System.IO.File]::ReadAllText($target, $utf8)
    if (-not $text.Contains($Before)) { throw "Unexpected source file: $Path" }
    [System.IO.File]::WriteAllText($target, $text.Replace($Before, $After), $utf8)
}

if (Test-Path -LiteralPath $work) { throw 'Temporary export directory already exists.' }
[void][System.IO.Directory]::CreateDirectory($work)
try {
    & git -C $root archive --format=zip "--output=$archive" $baseline
    if ($LASTEXITCODE -ne 0) { throw 'The 2.8.2 baseline is missing. Fetch the repository history first.' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [System.IO.Compression.ZipFile]::ExtractToDirectory($archive, $source)
    $app = 'app/src/main/kotlin/com/self/toolbox'
    foreach ($name in @('LocalArchive.kt', 'LocalExport.kt')) {
        Copy-Item -LiteralPath (Join-Path $root "$app/$name") -Destination (Join-Path $source "$app/$name")
    }
    Update-ExportSource 'build.gradle.kts' 'extra["toolboxVersionCode"] = 67' 'extra["toolboxVersionCode"] = 68'
    Update-ExportSource 'build.gradle.kts' 'extra["toolboxVersionName"] = "2.8.2"' 'extra["toolboxVersionName"] = "2.8.3"'
    # Reuse the local signing configuration in place, without copying keys into the build.
    Update-ExportSource 'app/build.gradle.kts' 'rootProject.file("keystore/keystore.properties")' 'rootProject.file("../../../keystore/keystore.properties")'
    Update-ExportSource 'app/build.gradle.kts' 'rootProject.file(it)' 'rootProject.file("../../../").resolve(it)'
    $anchor = 'ToolboxSettingsGroup(title = "'
    $entry = 'ToolboxSettingsGroup(title = "\u672c\u673a\u8fc1\u79fb") { LocalExport() }'
    $shellPath = Join-Path $source "$app/ToolboxShellUi.kt"
    $shell = [System.IO.File]::ReadAllText($shellPath, $utf8)
    $cloudLabel = [string][char]0x4e91 + [char]0x540c + [char]0x6b65
    $index = $shell.IndexOf($anchor + $cloudLabel + '"', [StringComparison]::Ordinal)
    if ($index -lt 0) { throw 'Could not locate the global settings panel.' }
    [System.IO.File]::WriteAllText($shellPath, $shell.Insert($index, $entry + "`n                "), $utf8)
    if ($PrepareOnly) {
        Write-Output 'Prepared the independent 2.8.3 export source successfully.'
        return
    }
    # local.properties is not tracked. Only carry its SDK path over to the isolated checkout.
    $local = Join-Path $root 'local.properties'
    if (Test-Path -LiteralPath $local) {
        $sdk = Get-Content -LiteralPath $local | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
        if ($sdk) { [System.IO.File]::WriteAllText((Join-Path $source 'local.properties'), $sdk, $utf8) }
    }
    Push-Location -LiteralPath $source
    try {
        & .\gradlew.bat --offline @GradleOptions :app:assembleRelease
        if ($LASTEXITCODE -ne 0) { throw 'Export update build failed.' }
    } finally { Pop-Location }
    $apk = Join-Path $build 'Toolbox-Export-2.8.3.apk'
    Copy-Item -LiteralPath (Join-Path $source 'app/build/outputs/apk/release/app-release.apk') -Destination $apk
    Write-Output $apk
} finally {
    $actual = (Resolve-Path -LiteralPath $work).Path
    if (($actual -eq $work) -and ((Split-Path -Parent $actual) -eq $build) -and
        ((Split-Path -Leaf $actual) -match '^export-[0-9a-f]{8}$') -and
        -not ((Get-Item -LiteralPath $actual).Attributes -band [System.IO.FileAttributes]::ReparsePoint)) {
        Remove-Item -LiteralPath $actual -Recurse -Force
    }
}
