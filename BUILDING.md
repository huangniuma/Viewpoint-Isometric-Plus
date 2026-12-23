# Build and CPU smoke verification

Install Python 3.12. Use Windows PowerShell 5.1 or PowerShell 7 and a JDK with `java` and `jar` on `PATH` (tested with JDK 21). The 0.3.4 release build used Project Zomboid 42.23.0, Viewpoint 0.1.7.2 and ZombieBuddy 2.3.4. Install these dependencies separately. The game runtime in `jre64/bin/java.exe` runs the smoke probes against the game's real dependency classes.

The builder and the add-on check the SHA-256 digest of `Viewpoint.jar`. The December 20 update kept the same Viewpoint version number. Both 0.1.7.2 files below are supported. The 42.22.2 combination passed offline regression checks. PZ Optimization is optional and is not needed to build or run the smoke checks.

| Project Zomboid | Viewpoint | SHA-256 of `Viewpoint.jar` |
| --- | --- | --- |
| 42.23.0 | 0.1.7.2 (December 20) | `2acbefd11a7676c28efa661d440967c75ae992156b6ea52b2b35b38597f7f4bc` |
| 42.23.0 | 0.1.7.2 | `5094c574ec906308dfdad8fbba67c63ba7dbbb2364f1647093fa43772082c485` |
| 42.22.2 | 0.1.7 | `8d0d5a73227d3ba0724cab076f621435ebaed8ed2c73bfaf7d32a90b0a249e1f` |

Set the three required dependency paths for your installation:

```powershell
$buildInputs = @{
    GameDirectory = 'D:\SteamLibrary\steamapps\common\ProjectZomboid'
    ViewpointJar = 'D:\SteamLibrary\steamapps\workshop\content\108600\3809306528\mods\Viewpoint\42\media\java\client\Viewpoint.jar'
    ZombieBuddyJar = 'D:\SteamLibrary\steamapps\workshop\content\108600\3619862853\mods\ZombieBuddy\libs\ZombieBuddy.jar'
}
.\build.ps1 @buildInputs
.\tests\Smoke.ps1 @buildInputs
```

The build uses Eclipse ECJ **3.44.0**, targeting Java 17 bytecode while reading the installed game's newer dependency classes. On the first build it downloads ECJ from [Maven Central](https://repo.maven.apache.org/maven2/org/eclipse/jdt/ecj/3.44.0/ecj-3.44.0.jar) into `build/tools/` and verifies SHA-256:

```text
14C46DDC2E511C46C998DA728F6A80F13A689C920F3832402F7AD150F6A6188D
```

For an offline build, provide that exact compiler with `$buildInputs.CompilerJar = 'C:\Tools\ecj-3.44.0.jar'`. The checksum is checked for supplied compilers too. Dependencies and generated files stay outside version control; the compiler and game/mod JARs are not redistributed with this repository.

Every build creates a fresh `build/pair-*` directory containing `VPIsometricLighting.jar`, `VPIsometric3D.jar`, a manifest, per-module class trees, a source ownership map and a shared-class digest list. The builder checks common classes for byte equality. It leaves the gameplay files under `Contents/` unchanged. For the exact published hashes use the same JDK, ECJ and game dependencies as the release.

`src/vpiso` contains common code and two model-only helpers selected by `dev-tools/build_pair.py`. `src/vpisolight` and `src/vpiso3d` supply the separate entry points. The original lighting ID remains valid. `addon-src/` retains historical SDK source. Compilation stubs stay out of both JARs and the smoke runtime.

Both modules ship the same client script, `src/lua/client/VPISO_BuildEvent.lua`. If you edit it, copy it to `42/media/lua/client/` in each module under `Contents/mods/`. The Java build leaves those copies untouched. For a manual installation, keep each module's `mod.info`, JAR and Lua script together.

`Smoke.ps1` rebuilds both modules and compiles its two probes from source. `CameraProbe` checks camera projection, singular inputs and culling using the game's JOML. `LinkageProbe` runs JVM verification and reflects all classes in each module separately, then checks the supported Viewpoint fingerprint and initial rendering scopes. These checks do not run the Lua script, launch or attach to the game, create a GPU context, or measure game performance.

The CPU smoke check does not initialize the private Viewpoint retirement adapter or exercise its fence, allocation-pressure or GL behavior. Those paths were checked with separate local weaving and GPU regressions; they remain outside this portable smoke suite.

The other files in `tests/` preserve historical investigations and regressions. Many expect local `research/` captures, previous checkpoint JARs, prebuilt/woven fixtures, optional integrations, native libraries or a GPU. Those local dependencies are omitted from this export and the historical scripts still record their original paths. They are source references, not a portable complete test suite. The original development directory retains the full tools and evidence. Full rendering, driver and game-session verification remains a separate check.


The 0.2.50 visibility input adapter and 0.2.51 solar caster culler are included in
the class-linkage smoke check. Their GPU behavior requires the separate local
render regressions; CPU smoke does not validate rendered fades or frame-rate gains.
