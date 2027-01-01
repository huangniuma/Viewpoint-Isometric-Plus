# 0.3.6

## 中文

- **动态流云阴影与阳光穿透光束（丁达尔效应）**：为经典等距与 3D 模型模式加入实时双层 FBM 动态云影（默认开启，可调强度）与可选阳光穿透云层光束（阴影页可独立开关与调强）；自动匹配原版天气云量，室内与夜晚零误染。
- **水面光影增强与 Real Water 完整兼容**：经典等距水面支持建筑/树木动态投射阴影、流云阴影与阳光光束，并强化 VP 水面反射与高光；安装 **Real Water** 时自动避让不覆盖原水面，且修复**开启旋转视角后 Real Water 水面停留在未旋转位置**的问题（兼容同时启用 `VPIsometricLighting`、`VPIsometric3D` 与 PZO 着色器磁盘缓存）。
- **3D 模型树木与树影彻底对齐**：修复 3D 模式下树木贴图相对 Viewpoint 3D 树影整体下偏与旋转错位的问题，并补齐起伏地形（`FarRelief`）高度同步，任意角度与地形下树干底部均精准落在树影根部。
- **旋转视角枪械弹道修复**：修复开启视角旋转后枪械子弹轨迹与弹道线偏离准星的问题，任意旋转角度下均与准星方向一致。
- **经典等距阴影纯净度与性能优化**：消除经典等距下残影与接影误染；新增太阳/大气 LUT 与天气贴图 GPU 缓存、跳过原版冗余角色阴影准备与重复云层绘制，并提供独立渲染异常隔离保护；同时在创意工坊与 GitHub 补充实机动态封面与功能展示动图。

两个组件请一起更新，按原来的组合启用。只想要经典光影可单开「Viewpoint 等距增强」。两个都启用时，组件之间无需指定先后顺序。完全退出并重启游戏，按 Delete → 选项 → Viewpoint 等距增强。原有偏好会保留。

## English

- **Moving Cloud Shadows & Sunbeams (God Rays)**: Added live dual-layer FBM moving cloud shadows (enabled by default with adjustable intensity) and optional cloud-break sunbeams across both classic isometric and 3D model views, automatically synced to weather cloudiness with zero indoor or night bleed.
- **Water Lighting & Full Real Water Compatibility**: Classic isometric water now receives building/tree cast shadows, cloud shadows, and sunbeams, with enhanced VP water reflections and glints. Automatically yields to **Real Water** when active, and fixes **Real Water staying frozen at its unrotated screen position under camera rotation** (including full compatibility with `VPIsometricLighting` + `VPIsometric3D` + PZO shader cache).
- **3D Model Mode Tree & Shadow Alignment**: Fixed 3D tree billboards sitting offset below and orbiting around their Viewpoint 3D shadows, and propagated `FarRelief` terrain elevation so every tree trunk and root skirt stays locked to its shadow across all yaws and hills.
- **Rotated Camera Weapon Ballistics Fix**: Fixed rotated-camera firearm aim vectors, projectile trajectories, and tracer lines so shots track the crosshair accurately at any rotation angle.
- **Classic Shadow Clarity & Performance**: Eliminated classic isometric shadow ghosting/smearing, added GPU caching for atmosphere/weather LUTs, skipped redundant vanilla shadow-prep and cloud-layer overdraw, added per-pass fault isolation, and added live animated preview GIFs to Steam Workshop and GitHub.

Update both modules together and keep your preferred combination enabled. For classic effects alone, enable Viewpoint Isometric Plus. If you enable both modules, either order works. Restart the game completely, then press Delete → Options → Viewpoint Isometric Plus. Your preferences carry over.

# 0.3.5

## 中文

- **经典等距阴影层级与 VP 着色器对齐**：修复 `Vivid`、`Somber` 等非线性画风在阴影强度低于 1.0 时墙面与地面阴影深浅断层；修复墙面涂鸦、污渍、墙体切片与附墙装饰丢失墙面归属导致的 3D 方块印痕与阴影断裂，为无 3D 模型的附墙 2D 物件提供贴墙接影；消除墙脚亮缝与人物/管线/梯子压墙边缘亮边，修复多层楼板墙压地板解码顺序。
- **兼容性优化**：放行自定义 Viewpoint 光影包（含派生包及异常包安全回退）；支持同时开启 SSR 反射与 Minecraft/Iris 光影包，不再误判拦截或黑屏；支持未固定哈希的 Viewpoint 同版本热更新 ABI 校验；保留鸣朝等角色包的模型与玻璃着色器兼容。
- **两轮零回归性能优化**：优化地表墙体与物件所有权维护（原生表与位集合）、经典积雪与水面纹理增量上传、树木绘制与采集去反射，以及 3D 可见性裁剪、物件渐隐与轻量化阴影热路径。
- 保留 0.3.4 的全部功能与可选 PZO 支持；经典模式下若希望梯子、垃圾桶、家具等小物件也投射阴影，可在阴影设置中关闭「轻量化动态阴影」。

两个组件请一起更新，按原来的组合启用。只想要经典光影可单开「Viewpoint 等距增强」。两个都启用时，组件之间无需指定先后顺序。完全退出并重启游戏，按 Delete → 选项 → Viewpoint 等距增强。原有偏好会保留。

## English

- **Classic isometric shadow layering & shader consistency**: Fixed floor-to-wall shadow darkness cliffs under non-linear packs (`Vivid`, `Somber`) when shadow strength is below 1.0; kept wall graffiti, grime, wall slices, and flat wall overlays on the exact wall plane (eliminating misplaced 3D box stamps and broken shadows across graffiti) and added wall-hugging receiver bounds for 2D wall-mounted props without 3D models; eliminated bright wall-base gaps and foreground-over-wall edge halos, and fixed multi-storey wall-over-floor decoding.
- **Broader compatibility**: Supports custom Viewpoint shader packs (with safe fallback on incompatible custom packs), coexists cleanly with SSR reflections and Minecraft/Iris shader packs without blocking or black-screen conflicts, adds structural ABI verification for unpinned Viewpoint hotfixes, and preserves model/glass shader compatibility with character packs.
- **Performance optimizations**: Reduced CPU allocations and GPU upload bandwidth across native ground wall/source tracking, incremental snow/water texture updates, tree rendering, 3D visibility culling, object fading, and lightweight shadow baking with zero visual regressions.
- Retains all 0.3.4 features and optional PZO support. To let ladders, dumpsters, and furniture cast shadows in classic view, turn off Lightweight dynamic shadows under Shadows.

Update both modules together and keep your preferred combination enabled. For classic effects alone, enable Viewpoint Isometric Plus. If you enable both modules, either order works. Restart the game completely, then press Delete → Options → Viewpoint Isometric Plus. Your preferences carry over.

# 0.3.4

## 中文

- **PZ Optimization（PZO）完全可选。** 修复经典视角下 PPR 反射或区块批量合成导致人物、围栏等物体的地面投影消失。无需改动反射或光照设置。采集地面阴影、草地或积雪时可能增加绘制调用，其他阶段沿用 PZO 原有选择。
- 适配 12 月 20 日更新的 Viewpoint 0.1.7.2，恢复受影响的设置入口。修复退回主菜单再读档时，阴影缓存访问旧地图引发的一种黑屏报错。
- 经典视角可读取画风的调色参数。在「色彩」中开启「VP 色彩画风」，把强度调到大于零。减少区块和物件绘制时的重复查询和临时分配，避免与 PoolPit 重复绘制水面。

两个组件请一起更新，按原来的组合启用。只想要经典光影可单开「Viewpoint 等距增强」。两个都启用时，组件之间无需指定先后顺序。完全退出并重启游戏，按 Delete → 选项 → Viewpoint 等距增强。原有偏好会保留。

## English

- **PZ Optimization (PZO) is optional.** Fixed missing ground shadows from characters, fences and other objects in classic view with PPR reflections or batched chunk compositing. Keep your reflection and lighting settings. Collecting shadow, grass or snow data can add draw calls. Other passes keep PZO’s batching choice.
- Added support for the December 20 build of Viewpoint 0.1.7.2 and restored the settings panel on that build. Fixed one cause of a black screen when reloading a save after returning to the main menu.
- Classic view now uses color settings from the selected shader pack. Enable VP color style under Color and set Style strength above zero. Reduced repeated queries and temporary allocations while drawing chunks and objects. PoolPit users avoid a duplicate water pass.

Update both modules together and keep your preferred combination enabled. For classic effects alone, enable Viewpoint Isometric Plus. If you enable both modules, either order works. Restart the game completely, then press Delete → Options → Viewpoint Isometric Plus. Your preferences carry over.

# 0.3.2

减少等距光照绘制时的重复查询和 3D 物件处理的临时分配，保留地面投影、树冠透明度与鼠标拾取。适配游戏 42.23.0 和 Viewpoint 0.1.7.2 的区块绘制、楼层遮挡与建造光标。请一起更新两个等距组件，按原有选项启用并完全重启游戏。

Reduced repeated lighting queries and temporary allocations while processing 3D objects. Ground shadows, tree fading and mouse selection retain their existing behavior. Updated chunk rendering, floor visibility and the building cursor for game 42.23.0 with Viewpoint 0.1.7.2. Update both isometric modules together, keep your preferred combination enabled and restart the game completely.

# 0.3.1

修复与鸣朝角色包 0.7.52 同时启用时，模型和玻璃着色器编译失败、Viewpoint 无法启动的问题。保留角色发光与眼部流光效果。两个等距组件请一起更新，完全退出游戏后重新启动。

Fixed a model and glass shader conflict with WutheringLily 0.7.52 that prevented Viewpoint from starting. Character glow and animated eye effects are preserved. Update both isometric modules together and restart the game completely.

# 0.3.0

## 中文

**旧版 3D 用户请额外勾选「Viewpoint 等距 3D」，再完全退出并重启游戏。** 原有设置会保留。请同时更新两个模块，使用 Viewpoint 0.1.7 和 ZombieBuddy 2.3.4 或更高版本。本次按《僵尸毁灭工程》42.22.2 验证。

- 一次订阅提供两个可选模组。只开「Viewpoint 等距增强」保留原版外观和增强光影。只开「Viewpoint 等距 3D」即可使用模型与旋转视角，保留基础光照和原版水面。双开时按 Delete，在「选项 → Viewpoint 等距增强」中打开「启用 3D 模型」。
- 原版等距阴影异步读取精灵图集，补处理稍后载入的物件，修复部分家具投影残留。
- 修正 3D 镜头移动时的细微偏移，减少重复的视野与墙体查询。离线单人模式会跳过已确认高于区块最高层的空格。
- 修复重复清空外观缓存引起的僵尸闪烁。密集尸群首次载入仍可能延迟显示。高楼和大群僵尸同时出现时仍可能掉帧，部分街道和新区加载测试出现回退。

本次未完整验证联机、True Weathers 和 Project Reflections。跨区集中生成尸群时曾遇到并行换装异常，移除 Viewpoint 和两项附加模组后也能复现。

## English

**Existing 3D users should also enable Viewpoint Isometric 3D and fully restart the game.** Saved preferences carry over. Update both modules together. Use Viewpoint 0.1.7 and ZombieBuddy 2.3.4 or later. Tested with Project Zomboid 42.22.2.

- One subscription provides two optional entries. Use Isometric Plus for the original appearance with enhanced lighting. Use Isometric 3D alone for models and camera rotation with basic lighting and original water. With both enabled, press Delete and turn on **Enable 3D models** under **Options → Viewpoint Isometric Plus**.
- Original-view shadows now read sprite atlases asynchronously and pick up objects that load later. Fixed lingering shadows on some furniture.
- Corrected small camera shifts during movement and reduced repeated visibility and wall checks. Offline single-player skips empty tiles confirmed to be above a loaded chunk’s highest level.
- Fixed a source of zombie flicker caused by repeatedly clearing character appearances. Crowds may still take time to appear on first load. Dense high-rise areas remain demanding. Some street and first-visit measurements regressed.

Multiplayer, True Weathers and Project Reflections did not receive full coverage. A parallel outfit error during cross-area crowd stress tests also occurred without Viewpoint or either addon.


# 0.2.50–0.2.51 更新说明 / Changes

## 中文

- **0.2.50：隐藏渐隐修正。** 补全 3D 模型下角色、建筑和家具渐隐时的深度与运动数据，让抗锯齿、升采样和插帧获得正确的隐藏表面输入。保留平滑过渡、原版视野判定、墙体透视、点击及物理阴影。
- **0.2.51：阴影提交优化。** 按太阳／月亮每层实际投影范围，减少完全落在阴影贴图之外的普通网格提交；保留屏幕外有效投影、角色、车辆和树木。原版外观与 3D 模型均适用，不需要 PZO。
- 阴影分辨率、距离、柔和度及刷新频率保持原有设置。已有配置继续保留，更新后请完全重启游戏。
- 验证：四套光影包的真实 GPU 阴影深度逐值一致，显隐输入、缓存生命周期及相关交互回归通过。未测量实景 FPS 提升，不保证已经覆盖所有存档场景。

## English

- **0.2.50: Visibility fade repair.** Supply missing depth and motion for fading actors, buildings and furniture in 3D mode so antialiasing, upscaling and frame generation receive the correct fading-surface inputs. Retain smooth transitions, native visibility, wall cutaways, picking and physical shadows.
- **0.2.51: Shadow submission optimization.** Reject ordinary meshes entirely outside each actual sun/moon shadow projection. Retain effective offscreen casters, actors, vehicles and trees. Supports original appearance and 3D models; PZO is not required.
- Retain existing shadow resolution, range, softness, update frequency and preferences. Restart the game completely after updating.
- Validation: matched-input shadow depth is identical across four shader packs; visibility inputs, cache lifetimes and related interaction regressions passed. In-game FPS gains have not been measured, and not every saved-game scene has been validated.

# 0.2.48–0.2.49 更新说明 / Changes

## 中文

- 0.2.48：移除 Viewpoint 附加模组卡片与二次启用要求。游戏主页启用并重启后直接生效，设置仍位于 Delete → 选项 → Viewpoint 等距增强，保留已有配置。
- 0.2.49：优化未启用3D模型时的阴影预载，提前准备实际投影采集范围及外扩一圈区块，覆盖屏幕外投影来源。后台队列构建沿用VP已有预载预算，默认不再随积压升到9ms，而以1ms为目标分帧完成。
- 保留近处即时构建、移动预测、联机最长等待处理、阴影质量和范围。该预算不包含所有游戏与GPU工作，不是完整帧时间上限；积压中的远处数据可能分更多帧完成。
- 已完成离线预算/覆盖检查、155项补丁织入、四包GPU阴影回归及中英文设置检查。尚未测量本轮改动的游戏内FPS或低帧提升。

## English

- 0.2.48 removes the Viewpoint addon card and second activation step. Enable the game mod and restart to use it directly. The dedicated Delete → Options → Viewpoint Isometric Plus page and saved preferences remain.
- 0.2.49 preloads the actual native shadow capture radius plus a chunk margin, including offscreen casters. Queued building follows VP's existing loading-ahead budget. At defaults the backlog budget targets 1ms instead of expanding to 9ms.
- Immediate nearby builds, movement prediction, multiplayer maximum-wait handling, shadow quality and range remain. This queued-build target is not a total frame-time cap; pending distant data may take more frames to finish.
- Offline budget/coverage checks, 155 patch-weaving checks, four-pack GPU shadow regressions and bilingual settings checks passed. In-game FPS and low-frame improvements have not been measured for this update.

# 0.2.45–0.2.47 更新说明 / Changes

## 中文

- 修正3D模型刷新及隐藏过程中，墙体、家具、僵尸等物件透明度异常叠加造成的变淡和闪烁，保留平滑渐隐。
- 减轻3D等距模式下雨天过重的灰色雨幕，改善大缩放下雨线过细、光源之外难以看清的问题，保留正常雾天、雪花、灯光照雨及室内和屋檐遮雨。
- 去除车库门开启、暗室材质逐渐显现时的颗粒过渡，让模型交接更平滑。
- 恢复树根显示；树冠沿用原版逐渐隐藏、恢复的规则，并处理渐隐末尾的白色残留。
- 增加 ProjectViewpointNearVegetation 0.3.17 兼容，保留扩展树木的风动、积雪和落叶效果。
- 0.2.47修正开启3D模型时，PVNV扩展树与原版树同时显示、树冠和树干重叠的问题。

已有设置继续保留，无需重新配置。当前版本已完成离线构建和相关回归检查；新修正的实际游戏画面仍待确认。

## English

- Fix opacity pulses and flickering during 3D model refreshes and visibility transitions for walls, furniture, zombies and other objects, while retaining smooth fades.
- Reduce excessive grey rain haze in isometric 3D and improve thin, hard-to-see rain at broad zoom, including areas away from lights. Preserve normal fog, snow, rain lighting and shelter under roofs and eaves.
- Remove the grainy model transition when opening a garage door reveals a dark room.
- Restore tree roots. Use native gradual crown hiding and recovery, with handling for the white residue at the end of the fade.
- Add compatibility with ProjectViewpointNearVegetation 0.3.17, retaining wind, snow and falling leaves.
- Version0.2.47 fixes native trees rendering together with PVNV replacements in isometric 3D, which caused overlapping crowns and trunks.

Existing settings are retained. Offline builds and focused regressions have passed; in-game visual confirmation of the new fixes remains pending.
