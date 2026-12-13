param(
    [Parameter(Mandatory = $true)][string]$GameDirectory,
    [Parameter(Mandatory = $true)][string]$ViewpointJar,
    [Parameter(Mandatory = $true)][string]$ZombieBuddyJar,
    [string]$CompilerJar = ''
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$projectDirectory = $PSScriptRoot
$buildDirectory = Join-Path $projectDirectory 'build'
$compilerVersion = '3.44.0'
$compilerSHA256 = '14C46DDC2E511C46C998DA728F6A80F13A689C920F3832402F7AD150F6A6188D'
$java = (Get-Command java -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$jar = (Get-Command jar -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source

if (!(Test-Path -LiteralPath $GameDirectory -PathType Container)) { throw "Missing game directory: $GameDirectory" }
$GameDirectory = (Resolve-Path -LiteralPath $GameDirectory).Path
$gameJar = Join-Path $GameDirectory 'projectzomboid.jar'
foreach ($file in @($gameJar, $ViewpointJar, $ZombieBuddyJar)) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing input: $file" }
}
$ViewpointJar = (Resolve-Path -LiteralPath $ViewpointJar).Path
$ZombieBuddyJar = (Resolve-Path -LiteralPath $ZombieBuddyJar).Path

if ((Test-Path -LiteralPath $buildDirectory) -and
    ((Get-Item -LiteralPath $buildDirectory -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
    throw 'The generated build directory must not be a link or junction.'
}
New-Item -ItemType Directory -Force -Path $buildDirectory | Out-Null

if (!$CompilerJar) {
    $toolDirectory = Join-Path $buildDirectory 'tools'
    New-Item -ItemType Directory -Force -Path $toolDirectory | Out-Null
    $CompilerJar = Join-Path $toolDirectory "ecj-$compilerVersion.jar"
    if (!(Test-Path -LiteralPath $CompilerJar -PathType Leaf)) {
        $download = "$CompilerJar.download"
        $uri = "https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/$compilerVersion/ecj-$compilerVersion.jar"
        Invoke-WebRequest -Uri $uri -OutFile $download -UseBasicParsing
        if ((Get-FileHash -LiteralPath $download -Algorithm SHA256).Hash -ne $compilerSHA256) {
            throw 'Downloaded ECJ checksum does not match the pinned compiler.'
        }
        Move-Item -LiteralPath $download -Destination $CompilerJar -Force
    }
}
if (!(Test-Path -LiteralPath $CompilerJar -PathType Leaf)) { throw "Missing compiler: $CompilerJar" }
$CompilerJar = (Resolve-Path -LiteralPath $CompilerJar).Path
if ((Get-FileHash -LiteralPath $CompilerJar -Algorithm SHA256).Hash -ne $compilerSHA256) {
    throw "Use ECJ $compilerVersion with SHA-256 $compilerSHA256."
}

$builder = Join-Path $projectDirectory 'dev-tools/build_pair.py'
$log = @(& python -B -X utf8 $builder $GameDirectory $ViewpointJar $ZombieBuddyJar $CompilerJar)
if ($LASTEXITCODE -ne 0) { throw 'Module compilation failed. Inspect the newest build/pair-* logs.' }
$log | ForEach-Object { Write-Host $_ }
$pair = Join-Path $buildDirectory $log[0]
if (!(Test-Path -LiteralPath (Join-Path $pair 'manifest.json') -PathType Leaf)) { throw 'Build manifest missing' }
Write-Output $pair
