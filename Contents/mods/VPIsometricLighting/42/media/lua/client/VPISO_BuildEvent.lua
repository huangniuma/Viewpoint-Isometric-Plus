-- Viewpoint 0.1.7.2 installs its keyboard cursor wrapper during OnGameStart.
-- Build 42.23 renamed that event. Only lend the old name for initialization.
-- Viewpoint registers its own callbacks. The joypad event is independent.
if Events.OnDoTileBuilding2 or not Events.OnDoTileBuilding_Keyboard then return end

local borrowed
local function prepare()
    if not ViewpointBuild or not DoTileBuilding or Events.OnDoTileBuilding2 then return end
    local mod = getModInfoByID("Viewpoint")
    if not mod or mod:getModVersion() ~= "0.1.7.2" then return end
    borrowed = Events.OnDoTileBuilding_Keyboard
    Events.OnDoTileBuilding2 = borrowed
end

local function release()
    if borrowed and Events.OnDoTileBuilding2 == borrowed then
        Events.OnDoTileBuilding2 = nil
    end
    borrowed = nil
end

Events.OnInitWorld.Add(prepare)
-- The required Viewpoint mod has registered its handler before this add-on.
Events.OnGameStart.Add(release)
Events.OnMainMenuEnter.Add(release)
