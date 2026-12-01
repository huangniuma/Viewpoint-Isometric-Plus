param([string]$GameDirectory='D:/ProgramFiles/Steam/steamapps/common/ProjectZomboid')
$ErrorActionPreference='Stop'
$project=Split-Path $PSScriptRoot -Parent
$out=Join-Path $project 'research/preload130'
$classes=Join-Path $project 'build/tests130'
$vp='D:/ProgramFiles/Steam/steamapps/workshop/content/108600/3809306528/mods/Viewpoint/42/media/java/client/Viewpoint.jar'
$buddy='D:/ProgramFiles/Steam/steamapps/workshop/content/108600/3619862853/mods/ZombieBuddy/libs/ZombieBuddy.jar'
$runtime="$classes;$project/build/VPIsometricLighting.jar;$project/build/tests;$vp;$buddy;$GameDirectory/projectzomboid.jar;$GameDirectory"
$sources=@('LinkageProbe.java','ProfileProbe.java','SettingsProbe.java','OverlayProbe.java','Standalone129Probe.java','NativeShadowMapsProbe.java','TestShaderPacks.java') | ForEach-Object { Join-Path $PSScriptRoot $_ }
& java -jar "$project/build/tools026/ecj-3.44.0.jar" --release 17 -warn:none -encoding UTF-8 -cp "$project/build/compile-stubs;$runtime" -d $classes @sources *> "$out/regression-compile.log"
if($LASTEXITCODE -ne 0){Get-Content "$out/regression-compile.log" -Tail 25;throw 'Regression compilation failed'}
$java=Join-Path $GameDirectory 'jre64/bin/java.exe'
foreach($probe in @('LinkageProbe','ProfileProbe','viewpoint.addons.Standalone129Probe')) {
    $argument=if($probe -eq 'LinkageProbe'){"$project/build/classes"}else{$project}
    & $java --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtime $probe $argument *> "$out/$probe.log"
    if($LASTEXITCODE -ne 0){Get-Content "$out/$probe.log" -Tail 25;throw "Regression failed: $probe"}
}
foreach($scenario in @('write-off','read-off','read-on')) {
    & $java --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtime SettingsProbe "$project/build/settings-fixture130" $scenario *> "$out/settings-$scenario.log"
    if($LASTEXITCODE -ne 0){Get-Content "$out/settings-$scenario.log" -Tail 25;throw "Settings failed: $scenario"}
}
foreach($pack in @('default','library','vivid','somber')) {
    & $java --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtime NativeShadowMapsProbe $pack *> "$out/shadow-$pack.log"
    if($LASTEXITCODE -ne 0){Get-Content "$out/shadow-$pack.log" -Tail 25;throw "GPU shadow failed: $pack"}
    Get-Content "$out/shadow-$pack.log" -Tail 1
}
$ui=Join-Path $project 'build/options130-fixture/viewpoint/platform'
New-Item -ItemType Directory -Force -Path $ui | Out-Null
Copy-Item -LiteralPath "$project/build/patch-verification/woven/viewpoint/platform/SettingsPages.class" -Destination $ui -Force
$uiRoot=Split-Path (Split-Path $ui -Parent) -Parent
& $java --enable-native-access=ALL-UNNAMED "-Djava.library.path=$GameDirectory" "-Dvpiso.uiOutput=$out" -Xverify:all -cp "$uiRoot;$runtime" OverlayProbe *> "$out/ui.log"
if($LASTEXITCODE -ne 0){Get-Content "$out/ui.log" -Tail 25;throw 'Bilingual UI failed'}
Write-Host '130 regression passed: linkage, compatible profiles, standalone activation, settings persistence, four-pack GPU shadows, bilingual Options UI. No live FPS measured.'
