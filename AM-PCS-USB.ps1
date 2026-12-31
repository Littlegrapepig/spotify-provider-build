# Windows PowerShell 5.1+ or PowerShell 7. Read-only unless -Deploy is explicit.
[CmdletBinding()]
param(
    [string] $AdbPath,
    [string] $Downloads = (Join-Path $HOME 'Downloads'),
    [switch] $Deploy
)
$ErrorActionPreference = 'Stop'
if (-not $AdbPath) {
    $found = Get-Command adb.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($found) { $AdbPath = $found.Source }
    elseif ($env:ANDROID_HOME) { $AdbPath = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe' }
    elseif ($env:LOCALAPPDATA) { $AdbPath = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe' }
}
if (-not $AdbPath -or -not (Test-Path -LiteralPath $AdbPath -PathType Leaf)) { throw 'Provide -AdbPath with the installed platform-tools adb.exe path.' }
function Invoke-PcsAdb {
    param([string[]] $CommandArgs)
    $value = & $AdbPath @CommandArgs
    if ($LASTEXITCODE -ne 0) { throw "ADB command failed ($LASTEXITCODE)." }
    return $value
}
$devices = @(Invoke-PcsAdb -CommandArgs @('devices','-l') | Where-Object {$_ -match '^\S+\s+(device|offline|unauthorized|recovery|sideload)\b'})
if ($devices.Length -ne 1) { throw 'Keep exactly one authorized phone connected. No action taken.' }
if ($devices[0] -notmatch '^\S+\s+device\b') { throw 'Unlock the phone and confirm its USB debugging authorization.' }
# -d targets USB transport only and refuses multiple USB devices.
$model = Invoke-PcsAdb -CommandArgs @('-d','shell','getprop','ro.product.model')
$android = Invoke-PcsAdb -CommandArgs @('-d','shell','getprop','ro.build.version.release')
Write-Output "Device model $model, Android $android"
$amOk = $false
foreach ($id in @('com.apple.android.music','dev.piggy.pcsort','org.pcs.ambridge')) {
    $lines = @(Invoke-PcsAdb -CommandArgs @('-d','shell','dumpsys','package',$id) | Where-Object {$_ -match '^\s*(versionName|versionCode)='} | Select-Object -First 2)
    if ($id -eq 'com.apple.android.music') { $amOk = [bool]($lines -match 'versionCode=1635\b') }
    Write-Output "$id $($lines -join ' ')"
}
if (-not $Deploy) { Write-Output 'Read-only preflight complete. No APK or playlist changed.'; return }
if (-not $amOk) { throw 'This build requires Apple Music 1635.' }
$files = @{
    'PCS-Bridge.apk' = 'c18987624efeccf7b04ad7b84952ce294a635336296b909ddfa2a4e07c9e56f9'
    'AM-PCS.zip' = 'cef72e5211ad467a3dd6ad9789d34280e483a72a53f7828e6cabcbbf7999371d'
}
foreach ($name in $files.Keys) {
    $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $Downloads $name)).Hash
    if ($hash -ne $files[$name]) { throw "Unexpected build of $name. No action taken." }
}
$dest = '/sdcard/Download/AM-PCS-preview-1635.zip'
$exists = & $AdbPath -d shell "if [ -e $dest ]; then echo yes; else echo no; fi"
if ($LASTEXITCODE -ne 0 -or $exists -ne 'no') { throw 'Destination exists or is unavailable. Nothing overwritten.' }
$old = & $AdbPath -d shell pm path org.pcs.ambridge
if ($old -match '^package:') { throw 'Bridge already installed. This script never replaces an installed app.' }
Invoke-PcsAdb -CommandArgs @('-d','install',(Join-Path $Downloads 'PCS-Bridge.apk'))
Invoke-PcsAdb -CommandArgs @('-d','push',(Join-Path $Downloads 'AM-PCS.zip'),$dest)
Write-Output 'Import Download/AM-PCS-preview-1635.zip in AM++. Root consent stays on your device.'
