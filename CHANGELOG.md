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
