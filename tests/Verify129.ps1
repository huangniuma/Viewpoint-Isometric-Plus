param([string]$GameDirectory = 'D:\ProgramFiles\Steam\steamapps\common\ProjectZomboid')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$projectDirectory = Split-Path $PSScriptRoot -Parent
$classes = Join-Path $projectDirectory 'build/classes'
$testClasses = Join-Path $projectDirectory 'build/tests129'
$stubs = Join-Path $projectDirectory 'build/compile-stubs'
$gameJar = Join-Path $GameDirectory 'projectzomboid.jar'
$vpJar = 'D:\ProgramFiles\Steam\steamapps\workshop\content\108600\3809306528\mods\Viewpoint\42\media\java\client\Viewpoint.jar'
$buddyJar = 'D:\ProgramFiles\Steam\steamapps\workshop\content\108600\3619862853\mods\ZombieBuddy\libs\ZombieBuddy.jar'
$java = Join-Path $GameDirectory 'jre64/bin/java.exe'
New-Item -ItemType Directory -Force -Path $testClasses | Out-Null
$sources = @('LinkageProbe.java', 'ProfileProbe.java', 'SettingsProbe.java', 'OverlayProbe.java', 'Standalone129Probe.java', 'PatchWeavingProbe.java') | ForEach-Object { Join-Path $PSScriptRoot $_ }
& java -jar (Join-Path $projectDirectory 'build/tools026/ecj-3.44.0.jar') --release 17 -encoding UTF-8 -cp "$stubs;$classes;$vpJar;$buddyJar;$gameJar" -d $testClasses @sources
if ($LASTEXITCODE -ne 0) { throw '129 probe compilation failed' }
$runtimePath = "$testClasses;$classes;$vpJar;$buddyJar;$gameJar"
& $java --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtimePath LinkageProbe $classes
if ($LASTEXITCODE -ne 0) { throw 'Runtime linkage failed' }
& $java --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtimePath viewpoint.addons.Standalone129Probe $projectDirectory
if ($LASTEXITCODE -ne 0) { throw 'Standalone activation failed' }
& $java --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtimePath ProfileProbe
if ($LASTEXITCODE -ne 0) { throw 'Compatible profile regression failed' }
foreach ($scenario in @('write-off', 'read-off', 'read-on')) {
    & $java --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtimePath SettingsProbe (Join-Path $projectDirectory 'build/settings-fixture129') $scenario
    if ($LASTEXITCODE -ne 0) { throw "Settings persistence failed: $scenario" }
}
$weave = Join-Path $projectDirectory 'build/patch-verification'
& (Join-Path $PSScriptRoot 'VerifyWeaving.ps1') -GameDirectory $GameDirectory -ViewpointJar $vpJar -ZombieBuddyJar $buddyJar
$ui = Join-Path $projectDirectory 'build/options129-fixture/viewpoint/platform'
New-Item -ItemType Directory -Force -Path $ui | Out-Null
Copy-Item -LiteralPath (Join-Path $weave 'woven/viewpoint/platform/SettingsPages.class') -Destination $ui -Force
& $java --enable-native-access=ALL-UNNAMED "-Djava.library.path=$GameDirectory" -Xverify:all -cp "$(Split-Path (Split-Path $ui -Parent) -Parent);$runtimePath" OverlayProbe
if ($LASTEXITCODE -ne 0) { throw 'Bilingual Options UI failed' }
Write-Host '129 checks passed: standalone discovery/activation, linkage, compatible profiles, persisted settings, patch weaving and bilingual UI.'
