package vpisolight;
import vpiso.*;
import me.zed_0xff.zombie_buddy.Patch;

/** Both PZO revisions pass the source pair here, before the program cache.
 * The newer revision no longer calls a separate per-stage compile method. */
@Patch(className="pzopt.Shaders",methodName="program",strictMatch=true)
public final class Patch_NativeGroundPZOProgram {
    @Patch.OnEnter
    public static void enter(@Patch.Argument(0) String path,@Patch.Argument(1) String vertex,
                             @Patch.Argument(value=2,readOnly=false) String source) {
        if (!vpiso.Main.compatible || path == null || source == null) return;
        // Keep upscalers, HDR, motion vectors, culling and postprocessing untouched.
        switch (path) {
            case "ground cover", "ground wind leaves", "blood decals", "glass shatter",
                 "pzopt_swChunk", "pzopt_sfChunk", "pzopt_chunkBase", "pzopt_chunkStock" ->
                source = NativeGroundShaders.rewrite(path + ".frag", source);
        }
    }
}
