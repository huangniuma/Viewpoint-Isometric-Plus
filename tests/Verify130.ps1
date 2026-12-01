param([string]$GameDirectory='D:/ProgramFiles/Steam/steamapps/common/ProjectZomboid')
$ErrorActionPreference='Stop'
$project=Split-Path $PSScriptRoot -Parent
$out=Join-Path $project 'research/preload130'
$classes=Join-Path $project 'build/tests130'
New-Item -ItemType Directory -Force -Path $classes | Out-Null
$vp='D:/ProgramFiles/Steam/steamapps/workshop/content/108600/3809306528/mods/Viewpoint/42/media/java/client/Viewpoint.jar'
$buddy='D:/ProgramFiles/Steam/steamapps/workshop/content/108600/3619862853/mods/ZombieBuddy/libs/ZombieBuddy.jar'
$runtime="$classes;$project/build/VPIsometricLighting.jar;$project/build/tests;$vp;$buddy;$GameDirectory/projectzomboid.jar;$GameDirectory"
$ecj=Join-Path $project 'build/tools026/ecj-3.44.0.jar'
$sources=@('NativePreload130Probe.java','PreloadCamera115Probe.java','PreloadQueue115Probe.java') | ForEach-Object { Join-Path $PSScriptRoot $_ }
& java -jar $ecj --release 17 -warn:none -encoding UTF-8 -cp $runtime -d $classes @sources *> "$out/probe-compile.log"
if($LASTEXITCODE -ne 0){Get-Content "$out/probe-compile.log" -Tail 25;throw '130 compile failed'}
$java=Join-Path $GameDirectory 'jre64/bin/java.exe'
& $java --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtime NativePreload130Probe "$project/build/patch-verification/woven" *> "$out/native-budget-priority.log"
if($LASTEXITCODE -ne 0){Get-Content "$out/native-budget-priority.log" -Tail 25;throw 'Native budget/priority failed'}
& $java --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtime PreloadCamera115Probe "$project/build/patch-verification/woven" *> "$out/model-camera.log"
if($LASTEXITCODE -ne 0){Get-Content "$out/model-camera.log" -Tail 25;throw 'Model camera regression failed'}
& $java --enable-native-access=ALL-UNNAMED -Xverify:all -cp $runtime PreloadQueue115Probe all "$project/build/patch-verification/woven/viewpoint/game/ChunkQueue.class" *> "$out/queue.log"
if($LASTEXITCODE -ne 0){Get-Content "$out/queue.log" -Tail 25;throw 'Map queue regression failed'}
Get-Content "$out/native-budget-priority.log" -Tail 1
Get-Content "$out/model-camera.log" -Tail 1
Get-Content "$out/queue.log" -Tail 2
Write-Host '130 focused tests passed; offline only.'
