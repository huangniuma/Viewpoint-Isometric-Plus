package viewpoint.addons;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import viewpoint.addons.lua.LuaBindings;
import viewpoint.addons.scan.AllowList;
import viewpoint.platform.AddonsView;
import viewpoint.platform.LiveSettings;
import vpiso.GameAccess;
import vpiso.IsometricControls;

/** Uses shipped VP discovery and manager, with no game or user settings writes. */
public final class Standalone129Probe {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]).resolve("Contents/mods/VPIsometricLighting/42");
        IsometricControls.tick();
        require(enabled(), "startup without addon system disabled renderer");
        var master = (LiveSettings.Toggle) GameAccess.field("vpiso.IsometricControls", "enabledSetting", null);
        var models = (LiveSettings.Toggle) GameAccess.field("vpiso.IsometricControls", "models", null);
        models.set(true);
        ModRoot mod = new ModRoot("VPIsometricLighting", "Viewpoint Isometric Plus", "0.2.48", "42.22", "42.22",
                List.of("Viewpoint", "ZombieBuddy"), root, null);
        Found found = Discovery.survey(List.of(mod));
        require(found.packages().isEmpty(), "addon discovery still exposes an entry: " + found.packages());
        Map<String, String> values = new HashMap<>();
        Choices.Store store = new Choices.Store() {
            public String get(String key) { return values.get(key); }
            public void put(String key, String value) { values.put(key, value); }
        };
        ZbTrust trust = new ZbTrust(ZbTrust.Policy.read("prompt", true),
                (jar, signature, hash) -> new ZbTrust.Result(ZbTrust.Signature.UNSIGNED, "", "fixture unsigned", hash));
        ClassLoader parent = Standalone129Probe.class.getClassLoader();
        AllowList list = AllowListFile.read(parent);
        AddonSystem system = new AddonSystem(store,
                new Release(Version.parse("42.22"), Version.parse("0.1.7"), Version.parse("1.0.0")),
                trust, Runnable::run, () -> List.of(mod), Set::of, () -> found, parent, list, LuaBindings.none());
        GameAccess.set("viewpoint.addons.AddonSystem", "current", null, system);
        AddonsViewPublisher view = new AddonsViewPublisher(system.manager(), system.gate(), system);
        AddonsView.install(view);
        GameAccess.set("viewpoint.addons.AddonSystem", "view", system, view);
        for (int i=0; i<5; i++) { system.frame(); IsometricControls.tick(); }
        require(view.cards().isEmpty(), "addon manager still exposes a card");
        require(enabled() && master.get() && models.get(), "manager startup disabled renderer or changed preferences");
        // An old selection for an absent addon cannot gate this independently loaded game mod.
        view.switchOff("viewpoint-isometric-plus");
        for (int i=0; i<5; i++) { system.frame(); IsometricControls.tick(); }
        require(enabled() && models.get(), "obsolete addon selection gated renderer");
        master.set(false); IsometricControls.tick();
        require(!enabled() && models.get(), "master off failed or erased model preference");
        master.set(true); IsometricControls.tick();
        require(enabled() && models.get(), "master re-enable failed");
        var buttons = (List<?>) GameAccess.field("viewpoint.platform.SettingsWindow", "buttons", null);
        for (Object button : buttons) {
            String place = (String) GameAccess.field("viewpoint.platform.SettingsWindow$Button", "place", button);
            require(!place.startsWith("Addons/"), "addon settings shortcut remains");
        }
        require(view.cards().isEmpty(), "obsolete selection recreated addon card");
        System.out.println("Standalone129 PASS: shipped discovery has no package/card; renderer stays enabled before and after manager startup and obsolete disable; master/model preferences and standalone settings retained.");
    }
    private static boolean enabled() { return (Boolean) GameAccess.field("vpiso.IsometricBridge", "enabled", null); }
    private static void require(boolean ok, String reason) { if (!ok) throw new AssertionError(reason); }
}
