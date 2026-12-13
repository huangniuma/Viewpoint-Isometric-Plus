param(
    [Parameter(Mandatory = $true)][string]$GameDirectory,
    [Parameter(Mandatory = $true)][string]$ViewpointJar,
    [Parameter(Mandatory = $true)][string]$ZombieBuddyJar,
    [string]$CompilerJar = ''
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$projectDirectory = Split-Path -Parent $PSScriptRoot
$buildInputs = @{
    GameDirectory = $GameDirectory
    ViewpointJar = $ViewpointJar
    ZombieBuddyJar = $ZombieBuddyJar
    CompilerJar = $CompilerJar
}
$pair = & (Join-Path $projectDirectory 'build.ps1') @buildInputs

$GameDirectory = (Resolve-Path -LiteralPath $GameDirectory).Path
$ViewpointJar = (Resolve-Path -LiteralPath $ViewpointJar).Path
$ZombieBuddyJar = (Resolve-Path -LiteralPath $ZombieBuddyJar).Path
if (!$CompilerJar) { $CompilerJar = Join-Path $projectDirectory 'build/tools/ecj-3.44.0.jar' }
$CompilerJar = (Resolve-Path -LiteralPath $CompilerJar).Path
$java = (Get-Command java -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$javaRuntime = Join-Path $GameDirectory 'jre64/bin/java.exe'
if (!(Test-Path -LiteralPath $javaRuntime -PathType Leaf)) { throw "Missing game runtime: $javaRuntime" }
$gameJar = Join-Path $GameDirectory 'projectzomboid.jar'
$smokeDirectory = Join-Path $pair 'smoke'
New-Item -ItemType Directory -Path $smokeDirectory | Out-Null
$light = Join-Path $pair 'vpisolight'
$model = Join-Path $pair 'vpiso3d'
$deps = "$ViewpointJar;$ZombieBuddyJar;$gameJar;$GameDirectory"
$sources = @((Join-Path $PSScriptRoot 'CameraProbe.java'), (Join-Path $PSScriptRoot 'LinkageProbe.java'))
& $java -jar $CompilerJar --release 17 -encoding UTF-8 -cp "$light;$model;$deps" -d $smokeDirectory @sources
if ($LASTEXITCODE -ne 0) { throw 'Probe compilation failed.' }
foreach ($classes in @($light, $model)) {
    $runtimePath = "$smokeDirectory;$classes;$deps"
    & $javaRuntime -Xverify:all -cp $runtimePath CameraProbe
    if ($LASTEXITCODE -ne 0) { throw "Camera check failed for $classes" }
    & $javaRuntime --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtimePath LinkageProbe $classes
    if ($LASTEXITCODE -ne 0) { throw "Linkage check failed for $classes" }
}
Write-Host 'CPU smoke checks passed for both standalone modules.'
