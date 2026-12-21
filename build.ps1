param(
    [string]$SdkRoot = (Join-Path $PSScriptRoot '../megler-w10m/.git/megler-deps/android-sdk'),
    [string]$JschJar = (Join-Path $PSScriptRoot 'lib/jsch-2.27.9.jar'),
    [string]$D8Jar = (Join-Path $PSScriptRoot 'lib/r8-8.3.37.jar')
)

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

function Invoke-Tool([string]$Tool, [string[]]$Arguments) {
    & $Tool @Arguments | Out-Host
    if ($LASTEXITCODE -ne 0) { throw "$Tool exited with code $LASTEXITCODE." }
}

$sdkAndroidJar = (Resolve-Path -LiteralPath "$SdkRoot/platforms/android-29/android.jar").Path
$buildTools = (Resolve-Path -LiteralPath "$SdkRoot/build-tools/29.0.3").Path
if ($env:JAVA_HOME) { $env:Path = "$(Join-Path $env:JAVA_HOME 'bin');$env:Path" }
Get-Command java.exe, javac.exe, jar.exe, keytool.exe | Out-Null

if (!(Test-Path -LiteralPath $JschJar)) {
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent ([IO.Path]::GetFullPath($JschJar))) |
        Out-Null
    $url = 'https://repo.maven.apache.org/maven2/com/github/mwiede/jsch/2.27.9/jsch-2.27.9.jar'
    Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile "$JschJar.download"
    Move-Item -LiteralPath "$JschJar.download" -Destination $JschJar
}
$JschJar = (Resolve-Path -LiteralPath $JschJar).Path
if (!(Test-Path -LiteralPath $D8Jar)) {
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent ([IO.Path]::GetFullPath($D8Jar))) |
        Out-Null
    $url = 'https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.3.37/r8-8.3.37.jar'
    Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile "$D8Jar.download"
    Move-Item -LiteralPath "$D8Jar.download" -Destination $D8Jar
}
$D8Jar = (Resolve-Path -LiteralPath $D8Jar).Path

$work = Join-Path "$PSScriptRoot/build" ([guid]::NewGuid().ToString())
$generated = "$work/generated"
$classes = "$work/classes"
$dex = "$work/dex"
New-Item -ItemType Directory -Force -Path $generated, $classes, $dex | Out-Null
$androidJar = "$work/android.jar"
Copy-Item -LiteralPath $sdkAndroidJar -Destination $androidJar
Copy-Item -LiteralPath "$buildTools/lib/apksigner.jar" -Destination $work
$resources = "$work/resources.zip"
$unsigned = "$work/unsigned.apk"
$aligned = "$work/aligned.apk"
$apk = "$work/XboxSshCompanion.apk"
$keystore = "$PSScriptRoot/build/debug.keystore"

Invoke-Tool "$buildTools/aapt2.exe" @('compile', '--dir', 'res', '-o', $resources)
Invoke-Tool "$buildTools/aapt2.exe" @('link', '-I', $androidJar, '--manifest', 'AndroidManifest.xml',
    '--java', $generated, '-o', $unsigned, $resources)
Add-Type -AssemblyName System.IO.Compression.FileSystem
$package = [IO.Compression.ZipFile]::OpenRead($JschJar)
try {
    foreach ($entry in $package.Entries) {
        if ($entry.FullName -match '^com/jcraft/jsch/(?:[\w$.-]+/)*[\w$.-]+\.class$') {
            $destination = Join-Path $classes $entry.FullName
            [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($destination)) | Out-Null
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $destination, $true)
        }
    }
    $license = $package.Entries | Where-Object { $_.Name -match '^LICENSE(?:\.txt)?$' } |
        Select-Object -First 1
    if (!$license) { throw 'JSch license missing from the dependency archive.' }
    $assets = "$work/assets"
    New-Item -ItemType Directory -Path $assets | Out-Null
    [IO.Compression.ZipFileExtensions]::ExtractToFile($license, "$assets/JSch-LICENSE.txt")
} finally {
    $package.Dispose()
}

$sources = Get-ChildItem -Path 'src', $generated -Recurse -Filter '*.java' |
    Select-Object -ExpandProperty FullName
Invoke-Tool 'javac.exe' (@('-encoding', 'UTF-8', '--release', '8', '-Xlint:-options',
    '-classpath', "$androidJar;$JschJar", '-d', $classes) + @($sources))

Invoke-Tool 'jar.exe' @('cf', "$work/classes.jar", '-C', $classes, '.')
Invoke-Tool 'java.exe' @('-cp', $D8Jar, 'com.android.tools.r8.D8',
    '--min-api', '29', '--lib', $androidJar, '--output', $dex,
    "$work/classes.jar")
$dexFiles = Get-ChildItem -LiteralPath $dex -Filter '*.dex'
if (!$dexFiles) { throw 'D8 produced no DEX files.' }
$dexArguments = foreach ($file in $dexFiles) {
    '-C'
    $dex
    $file.Name
}
Invoke-Tool 'jar.exe' (@('uf', $unsigned, '-C', $work, 'assets') + @($dexArguments))
Invoke-Tool "$buildTools/zipalign.exe" @('-f', '4', $unsigned, $aligned)
if (!(Test-Path -LiteralPath $keystore)) {
    Invoke-Tool 'keytool.exe' @('-genkeypair', '-keystore', $keystore, '-alias', 'androiddebugkey',
        '-storepass', 'android', '-keypass', 'android', '-keyalg', 'RSA', '-keysize', '2048',
        '-validity', '10000', '-dname', 'CN=Android Debug,O=Android,C=US')
}
Invoke-Tool 'java.exe' @('-jar', "$work/apksigner.jar", 'sign', '--ks', $keystore, '--ks-pass', 'pass:android',
    '--key-pass', 'pass:android', '--out', $apk, $aligned)
Invoke-Tool 'java.exe' @('-jar', "$work/apksigner.jar", 'verify', '--verbose', $apk)
$output = Join-Path $PSScriptRoot 'build/XboxSshCompanion.apk'
Copy-Item -LiteralPath $apk -Destination $output -Force
Write-Output $output
