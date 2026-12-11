param(
    [Parameter(Mandatory)][string]$ToolsRoot,
    [Parameter(Mandatory)][string]$SigningDir,
    [string]$LogPath,
    [switch]$UseSystemProxy
)

$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$ToolsRoot = (Resolve-Path -LiteralPath $ToolsRoot).Path
$log = if ($LogPath) { $LogPath } else { Join-Path $project 'build.log' }
$jdk = Get-ChildItem -LiteralPath $ToolsRoot -Directory -Filter 'jdk-17*' |
    Sort-Object Name -Descending | Select-Object -First 1
if (!$jdk) { throw 'Temurin 17 is missing from ToolsRoot.' }
$sdk = Join-Path $ToolsRoot 'sdk'
$signing = (Resolve-Path -LiteralPath $SigningDir).Path
foreach ($name in 'release.p12', 'password.txt') {
    if (!(Test-Path -LiteralPath (Join-Path $signing $name) -PathType Leaf)) {
        throw 'Release signing inputs are missing. See README.md.'
    }
}

$processEnvironment = @{
    JAVA_HOME = $jdk.FullName
    ANDROID_HOME = $sdk
    ANDROID_SDK_ROOT = $sdk
    ANDROID_USER_HOME = (Join-Path $ToolsRoot 'android-user')
    GRADLE_USER_HOME = (Join-Path $ToolsRoot 'gradle-home')
    TEMP = (Join-Path $ToolsRoot 'tmp')
    TMP = (Join-Path $ToolsRoot 'tmp')
    JAVA_TOOL_OPTIONS = ('-Duser.home=' + (Join-Path $ToolsRoot 'home'))
}
if ($UseSystemProxy) {
    $repository = [uri]'https://dl.google.com/dl/android/maven2/'
    $proxy = [Net.WebRequest]::GetSystemWebProxy().GetProxy($repository)
    if ($proxy -and $proxy -ne $repository) {
        $processEnvironment.GRADLE_OPTS = "$env:GRADLE_OPTS -Dhttp.proxyHost=$($proxy.Host) -Dhttp.proxyPort=$($proxy.Port) -Dhttps.proxyHost=$($proxy.Host) -Dhttps.proxyPort=$($proxy.Port)".Trim()
    }
}
$original = @{}
foreach ($key in $processEnvironment.Keys) {
    $original[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
}

function Run-Logged([string]$Program, [string[]]$Arguments) {
    ('> ' + (Split-Path $Program -Leaf) + ' ' + ($Arguments -join ' ')) |
        Tee-Object -FilePath $log -Append
    & $Program @Arguments 2>&1 | ForEach-Object { $_.ToString() } |
        Tee-Object -FilePath $log -Append
    $code = $LASTEXITCODE
    "exit=$code" | Tee-Object -FilePath $log -Append
    if ($code -ne 0) { throw "Command exited $code; see build.log." }
}

try {
    foreach ($key in $processEnvironment.Keys) {
        [Environment]::SetEnvironmentVariable($key, $processEnvironment[$key], 'Process')
    }
    New-Item -ItemType Directory -Force $env:TEMP,(Join-Path $project 'dist') | Out-Null
    "Multica Android release build $(Get-Date -Format o)" | Set-Content -LiteralPath $log -Encoding UTF8
    Run-Logged "$env:JAVA_HOME\bin\java.exe" @('-version')
    Run-Logged (Join-Path $PSScriptRoot 'gradlew.bat') @('--project-dir', $PSScriptRoot,
        '--no-daemon', '--info', '--console=plain', '--max-workers=4', 'testReleaseUnitTest', 'lintRelease', 'assembleRelease')

    $unsigned = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release-unsigned.apk'
    $apk = Join-Path $PSScriptRoot 'app\build\app-release-signed.apk'
    $bt = Join-Path $sdk 'build-tools\34.0.0'
    # Let only apksigner read the password file, outside Gradle's logging and caches.
    $passFile = 'file:' + (Join-Path $signing 'password.txt')
    Run-Logged (Join-Path $bt 'apksigner.bat') @('sign', '--ks', (Join-Path $signing 'release.p12'),
        '--ks-type', 'PKCS12', '--ks-key-alias', 'multica-release', '--ks-pass', $passFile,
        '--out', $apk, $unsigned)
    $verification = Run-Logged (Join-Path $bt 'apksigner.bat') @('verify', '--print-certs', $apk)
    $verification
    $aapt = Join-Path $bt 'aapt2.exe'
    Run-Logged $aapt @('dump', 'badging', $apk)
    $badging = & $aapt dump badging $apk
    if ($LASTEXITCODE -ne 0) { throw 'Badging readback failed.' }
    $identity = $badging | Select-String "^package: name='app\.multica\.shell' versionCode='[0-9]+' versionName='([0-9]+\.[0-9]+\.[0-9]+)'"
    $permissions = @($badging | Where-Object { $_ -match '^uses-permission' })
    if (!$identity -or $permissions.Count -ne 1 -or $permissions[0] -ne "uses-permission: name='android.permission.INTERNET'") {
        throw 'Unexpected identity or permissions in signed APK.'
    }
    $version = $identity.Matches[0].Groups[1].Value
    $destination = Join-Path $project "dist\multica-$version.apk"
    if (Test-Path -LiteralPath $destination) {
        $previous = & (Join-Path $bt 'apksigner.bat') verify --print-certs $destination
        $previousSigner = $previous | Where-Object { $_ -match '^Signer #1 certificate SHA-256 digest: [0-9a-f]{64}$' }
        if ($LASTEXITCODE -ne 0 -or !$previousSigner -or $verification -notcontains $previousSigner) {
            throw 'Release certificate mismatch; dist was not replaced.'
        }
    }
    Copy-Item -LiteralPath $apk -Destination $destination -Force
    $hash = (Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash
    "APK SHA-256 $hash  $destination" | Tee-Object -FilePath $log -Append
} finally {
    foreach ($key in $original.Keys) {
        [Environment]::SetEnvironmentVariable($key, $original[$key], 'Process')
    }
}
