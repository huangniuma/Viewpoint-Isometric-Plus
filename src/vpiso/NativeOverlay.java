package vpiso;

import java.util.List;
import java.util.Map;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL43;
import viewpoint.platform.GlProgram;

/** Samples only original color/depth and VP shadow maps; never VP world color. */
public final class NativeOverlay {
    public static final String VERTEX = NativeVision.VERTEX;
    public static final String FRAGMENT = """
        #version 330
        in vec2 uv;
        out vec4 outputColor;
        uniform sampler2D nativeColor;
        uniform sampler2D nativeDepth;
        uniform sampler2D nativeGround;
        uniform sampler2D nativeSurfaces;
        uniform sampler2D nativeNormals;
        uniform sampler2D nativeSolar;
        uniform sampler2D nativeMetadata;
        uniform sampler2D nativeFloor;
        uniform int floorOn;
        uniform sampler2D nativeRelight, nativeRelightValidity, nativeVisible;
        uniform sampler2D vpIsoNativeWalls;
        uniform int relightOn;
        uniform ivec2 nativeVisibleOrigin;
        uniform int nativeVisibleLevel;
        uniform int metadataOn;
        uniform float nativeWorldZ;
        uniform int surfacesOn;
        uniform mat4 inverseNative;
        uniform vec3 nativeOrigin;
        uniform float shadowDistance;
        uniform float shadowStrength;
        uniform int shadowsOn;
        #define VPISO_CLASSIC_STYLE
        """ + NativeStyle.GLSL + NativeSunbeams.GLSL + NativeOwnerMetadata.GLSL + NativeSourceSurface.GLSL + """
        // Resolve the receiver before evaluating the pack. Keeping a single
        // foreground lighting call also avoids inlining the whole pack for each
        // possible wall, mesh, canopy and tabletop branch.
        bool vpIsoProxyReceiver(vec4 surface,vec4 normal,out vec3 at,out vec3 n,out vec3 solar,
                                out float base,out float outdoors) {
          at=surface.xyz;n=normal.xyz;solar=at;
          base=normal.a*2.4494896-uSceneOrigin.y;outdoors=step(0.0,surface.a);
          if(abs(abs(surface.a)-6.0)<.1) {
            vec2 travel=texture(nativeSolar,uv).rg;
            vec3 ray=normalize(vec3(-inverseNative[2].x,inverseNative[2].z*2.4494896,-inverseNative[2].y));
            solar=at+ray*travel.x+normalize(uSunDir)*travel.y;
            return true;
          }
          if(abs(abs(surface.a)-7.0)<.1) {
            n=vec3(0,1,0);solar=at;return true;
          }
          if(abs(abs(surface.a)-5.0)<.1) {
            n=vec3(0,1,0);solar=at+normal.xyz;return true;
          }
          return dot(n,n)>.5;
        }
        bool vpIsoTableReceiver(vec3 pixel,vec3 ray,vec2 key,vec3 lo,vec3 hi,float base,out vec3 at) {
          at=vec3(0.0);
          if(key.y<=0.0 || abs(ray.y)<1.0e-6)return false;
          vec2 size=vec2(textureSize(nativeSurfaces,0));
          vec4 current=texture(nativeSurfaces,uv),currentNormal=texture(nativeNormals,uv);
          if(abs(current.a)>.5 && abs(current.a)<1.5 && currentNormal.y>.99
              && abs(current.y-hi.y)<.002
              && abs(currentNormal.a*2.4494896-uSceneOrigin.y-base)<.002
              && all(equal(texture(nativeSolar,uv).zw,key))) {at=current.xyz;return true;}
          // Extend a table's own horizontal face over small differences between
          // the native illustration and its replacement geometry. Identity,
          // level and volume checks prevent borrowing another object's surface.
          float radius=clamp(.16*size.x/max(length(inverseNative[0].xy),1.0e-5),1.0,40.0);
          float best=1.0e20;bool found=false;
          for(int ring=0;ring<5;ring++)for(int direction=0;direction<8;direction++) {
            if(ring==0 && direction>0)continue;
            float angle=float(direction)*.785398163;
            vec2 offset=ring==0?vec2(0):vec2(cos(angle),sin(angle))*radius*float(ring)/4.0;
            vec2 sampleUv=uv+offset/size;
            if(any(lessThan(sampleUv,vec2(0))) || any(greaterThanEqual(sampleUv,vec2(1))))continue;
            vec4 point=texture(nativeSurfaces,sampleUv),normal=texture(nativeNormals,sampleUv);
            if(abs(point.a)<.5 || abs(point.a)>1.5 || normal.y<.99
                || abs(normal.a*2.4494896-uSceneOrigin.y-base)>.002
                || any(notEqual(texture(nativeSolar,sampleUv).zw,key)))continue;
            vec3 candidate=pixel+ray*((point.y-pixel.y)/ray.y);
            if(any(lessThan(candidate,lo-vec3(.20))) || any(greaterThan(candidate,hi+vec3(.20))))continue;
            float score=dot(offset,offset);
            // At an illustrated lip the closer model pixel may be the lower
            // bench. The nearest upward layer toward the orthographic eye is
            // the foreground surface; distance breaks ties within that plane.
            if(!found || candidate.y>at.y+.002 || abs(candidate.y-at.y)<=.002 && score<best)
              {at=candidate;best=score;found=true;}
          }
          return found;
        }
        bool vpIsoWallReceiver(int id,vec3 pos,out vec3 at,out vec3 n,out vec3 solar,out float base) {
          at=vec3(0.0);n=vec3(0.0,1.0,0.0);solar=vec3(0.0);base=0.0;
          if(id<2 || id>=1024)return false;
          vec4 wall=texelFetch(vpIsoNativeWalls,ivec2(id,0),0);
          if(wall.w!=1.0 && wall.w!=2.0)return false;
          int axis=wall.w==1.0?0:2;
          vec3 ray=vec3(-inverseNative[2].x,inverseNative[2].z*2.4494896,-inverseNative[2].y);
          float plane=-(axis==0?wall.x:wall.y)-uSceneOrigin[axis];
          if(abs(ray[axis])<=1.0e-6)return false;
          at=pos+ray*((plane-pos[axis])/ray[axis]);
          base=wall.z*2.4494896-uSceneOrigin.y;
          float height=at.y-base;
          // The native wall mask supplies the finite visible extent. Cover the
          // 2D sprite's base lip/top trim without crossing storeys, and clamp
          // shadow coordinates above the floor plane to avoid underground leaks.
          if(height<-.22 || height>2.6694896)return false;
          at.y=clamp(at.y,base+.002,base+2.4475);
          n=axis==0?vec3(-1,0,0):vec3(0,0,-1);
          if(dot(n,vpIsoLightingEye-at)<0.0)n=-n;
          solar=at;
          return true;
        }
        void main() {
          vec4 color=texture(nativeColor,uv);
          bool anyShadow=shadowsOn!=0;
          anyShadow=anyShadow || vpIsoLampsOn!=0;
          anyShadow=anyShadow || vpIsoSpotsOn!=0;
          if (anyShadow) {
            float d=texture(nativeDepth,uv).r;
            vec3 delta=(inverseNative*vec4(vec3(uv,d)-nativeOrigin,0.0)).xyz;
            vec3 pos=vec3(-delta.x,delta.z*2.4494896,-delta.y);
            float fade=1.0-smoothstep(shadowDistance*.85,shadowDistance,length(pos.xz));
            // Reuse the existing depth gate rather than nesting/duplicating the
            // selected pack's complete lighting graph on large shader packs.
            if (d>0.0 && d<1.0 && fade>0.0) {
              vec3 ground=clamp(texture(nativeGround,uv).rgb,vec3(0.0),color.rgb);
              vec4 surface=surfacesOn!=0?texture(nativeSurfaces,uv):vec4(0.0);
              vec3 floorPos=pos;
              bool floorValid=false;
              vec4 nativeOwner=metadataOn!=0?texture(nativeMetadata,uv):vec4(0.0);
              ivec2 ownerCode=ivec2(1,0);float floorLevel=nativeWorldZ;
              // Decode floor moments first so multi-storey wall/object-over-floor
              // mixtures test the actual visible floor level, not only floor(nativeWorldZ).
              float knownFloorLevel=nativeWorldZ;
              bool knownFloorValid=floorOn!=0 && vpIsoDecodeFloor(texture(nativeFloor,uv),knownFloorLevel);
              bool decoded=metadataOn!=0 && vpIsoDecodeOwner(nativeOwner,knownFloorValid,knownFloorLevel,ownerCode,floorLevel,floorValid);
              if(floorOn!=0) { floorValid=knownFloorValid; if(knownFloorValid)floorLevel=knownFloorLevel; }
              if(metadataOn==0)ownerCode=ivec2(1,0);
              bool bladePixel=decoded && ownerCode==ivec2(-1,0);
              bool wallPixel=decoded && ownerCode.x== -1 && ownerCode.y!=0;
              int sourceId=decoded?vpIsoSourceId(ownerCode):0;
              // Recover moment-verified 2-component wall + foreground/source edges
              // so anti-aliased pipe/ladder/character edges over walls do not form
              // bright unshadowed halos. Ambiguous/corrupted pixels stay rejected.
              int fallbackWallId=0;
              if(metadataOn!=0 && !decoded) {
                ivec2 mixWall,mixSrc;float mixWallShare;
                if(vpIsoWallForegroundMixture(nativeOwner,mixWall,mixWallShare)) {
                  if(mixWallShare>=0.5) { ownerCode=mixWall;wallPixel=true;decoded=true; }
                  else fallbackWallId=mixWall.y;
                } else if(vpIsoWallSourceMixture(nativeOwner,mixWall,mixSrc,mixWallShare)) {
                  if(mixWallShare>=0.5) { ownerCode=mixWall;wallPixel=true;decoded=true; }
                  else { ownerCode=mixSrc;sourceId=vpIsoSourceId(mixSrc);decoded=true; }
                }
              }
              if(metadataOn!=0) {
                if(bladePixel)floorValid=true; // actual VP blade depth
                else if(floorValid) {
                  vec3 ray=(inverseNative*vec4(0,0,1,0)).xyz;
                  floorValid=abs(ray.z)>1e-6;
                  if(floorValid) {
                    vec3 floorDelta=delta+ray*((floorLevel-nativeWorldZ-delta.z)/ray.z);
                    floorPos=vec3(-floorDelta.x,floorDelta.z*2.4494896,-floorDelta.y);
                  }
                }
              } else if(abs(abs(surface.a)-2.0)<.1) { floorPos=surface.xyz;floorValid=true; }
              // Change each native contribution once, using the selected pack's
              // light ratio. A foreground model can never relocate a native floor.
              vpIsoLastOutdoors=0.0;
              vpIsoLastSunLit=1.0;
              vec3 vpIsoBeamPos=floorValid?floorPos:pos;
              bool waterSurface=surfacesOn!=0 && abs(abs(surface.a)-7.0)<.1;
              vec3 floorColor=ground;
              bool floorRelit=false;
              if(floorValid && relightOn!=0 && !waterSurface) {
                ivec2 square=ivec2(floor(-uSceneOrigin.xz-floorPos.xz))-nativeVisibleOrigin;
                bool inside=all(greaterThanEqual(square,ivec2(0))) && all(lessThan(square,ivec2(64)));
                vec4 owner=metadataOn!=0?nativeOwner:texture(nativeMetadata,uv);
                bool pureFloor=owner.b>=0.0 && owner.a>.999 && owner.r<.001 && abs((floorPos.y+uSceneOrigin.y)/2.4494896-float(nativeVisibleLevel))<.002;
                if(inside && pureFloor && texelFetch(nativeVisible,square,0).r>.5
                    && texture(nativeRelightValidity,uv).r>.999) {
                  floorColor=vpIsoRelightFloor(ground,texture(nativeRelight,uv).rgb,floorPos);
                  floorRelit=true;
                }
              }
              if(floorValid && !floorRelit && any(notEqual(ground,vec3(0))))
                floorColor=ground*vpIsoLightingRatio(floorPos,vec3(0,1,0),metadataOn!=0?-1.0:step(0.0,surface.a));
              vec3 body=color.rgb-ground;
              vec3 bodyRatio=vec3(1);
              if(any(notEqual(body,vec3(0)))) {
                bool physical=abs(surface.a)>.5 && (abs(surface.a)<1.5 || abs(surface.a)>2.5);
                bool uncertainWall=metadataOn!=0 && !decoded && nativeOwner.r<0.0 && nativeOwner.r>=-1.002*nativeOwner.a;
                bool resolved=false,useProxy=physical && !wallPixel && !uncertainWall,hasProxyNormal=false;
                vec4 proxyNormal=vec4(0.0);
                vec3 at,n,solar;float base,outdoors=-1.0;
                if(sourceId>=2) {
                  vec2 key;
                  vec3 ray=normalize(vec3(-inverseNative[2].x,inverseNative[2].z*2.4494896,-inverseNative[2].y));
                  vec3 lo,hi;float kind;
                  if(vpIsoSourceReceiver(sourceId,pos,ray,at,n,solar,base,key,lo,hi,kind)) {
                    vec2 proxyKey=texture(nativeSolar,uv).zw;
                    bool keyed=key.y>0.0 && all(equal(key,proxyKey));
                    // Procedural ordinary meshes have no packed key. Retain their
                    // real side normals and position only inside this source's bounds.
                    bool procedural=(kind==3.0 || kind==5.0) && proxyKey.y==0.0 && abs(surface.a)<1.5
                        && all(greaterThanEqual(surface.xyz,lo-vec3(.025))) && all(lessThanEqual(surface.xyz,hi+vec3(.025)));
                    // A multi-tile tabletop's illustration can cross its model-part
                    // boundary. A real upward face at this owner's exact top/level
                    // corroborates the same plane even when the adjacent part owns
                    // that face. Keep its physical point instead of snapping down
                    // to the current part's bounding-box side.
                    bool continuousTop=false;
                    if((kind==3.0 || kind==5.0) && proxyKey.y>0.0 && abs(surface.a)<1.5 && abs(surface.y-hi.y)<.002) {
                      proxyNormal=texture(nativeNormals,uv);hasProxyNormal=true;
                      continuousTop=proxyNormal.y>.99 && abs(proxyNormal.a*2.4494896-uSceneOrigin.y-base)<.002;
                    }
                    vec3 tableAt=vec3(0.0);
                    if(kind==5.0 && vpIsoTableReceiver(pos,ray,key,lo,hi,base,tableAt)) {
                      at=solar=tableAt;n=vec3(0,1,0);useProxy=false;
                    } else useProxy=physical && (keyed || procedural || continuousTop);
                    resolved=true;
                  }
                } else if(wallPixel) {
                  // Source wall IDs and two moments travel through the exact native
                  // artwork draw/filter. A different foreground cannot borrow the
                  // nearest plant proxy; mixed/fading/unknown walls stay native.
                  resolved=vpIsoWallReceiver(ownerCode.y,pos,at,n,solar,base);
                }
                if(useProxy)
                  resolved=vpIsoProxyReceiver(surface,hasProxyNormal?proxyNormal:texture(nativeNormals,uv),at,n,solar,base,outdoors);
                if(!resolved && fallbackWallId>=2)
                  resolved=vpIsoWallReceiver(fallbackWallId,pos,at,n,solar,base);
                if(resolved) {
                  bodyRatio=vpIsoLightingRatio(at,n,outdoors,base,solar);
                  vpIsoBeamPos=at;
                }
              }
              color.rgb=mix(ground,floorColor,fade)+body*mix(vec3(1),bodyRatio,fade);
              if(vpIsoSunbeamsOn!=0 && vpIsoLastOutdoors>0.5) {
                vec3 rayInto=normalize(vec3(-inverseNative[2].x,inverseNative[2].z*2.4494896,-inverseNative[2].y));
                vec3 toEye=rayInto.y<0.0?-rayInto:rayInto;
                float vis=smoothstep(0.01,0.08,dot(color.rgb,vec3(0.2126,0.7152,0.0722)));
                vec3 beam=vpIsoSunbeam(vpIsoBeamPos,toEye,vpIsoLastOutdoors*vis,vpIsoLastSunLit);
                color.rgb+=beam*(1.0-min(color.rgb,vec3(1.0))*0.45)*fade;
              }
            }
          }
          outputColor=vpIsoStyle(color);
        }
        """;

    /** Local units outside Viewpoint's game-reserved range (1..2) to eliminate D70 sampler warnings. */
    static final int UNIT_DEPTH = 20;
    static final int UNIT_SHADOW_MAP = 31;
    private static final int[] OVERLAY_UNITS = { 0, 3, 4, 7, 8, 9, 10, 11, 12, 13, 16, UNIT_DEPTH, UNIT_SHADOW_MAP };
    private static final Object UNKNOWN_PACK = new Object();
    private static volatile Object cloudSunbeamFailedPack;

    public static void resetFaults() { cloudSunbeamFailedPack = null; }

    private GlProgram program;
    private Object programPack;
    private int regionOriginLoc=-1, visibleOriginLoc=-1;
    private NativeStyle.Grade grade = NativeStyle.NEUTRAL;
    public void grade(NativeStyle.Grade value) { grade = value; }
    private final NativeSurfaces surfaces=new NativeSurfaces();
    private int vao, color, depth, width, height, output;
    private final int[] viewport = new int[4];
    private final int[] savedTextures = new int[OVERLAY_UNITS.length], savedSamplers = new int[OVERLAY_UNITS.length];
    private boolean copiedDepth;
    private boolean reportedReadSource;
    private int ground, groundCopy;
    private int metadata,metadataCopy,floor,floorCopy;
    private int relight,validity,relightCopy,validityCopy,visible;
    private int wallOwners;
    private long wallRevision=-1;
    private final long[] ownerRevisions=new long[193];
    private final java.nio.FloatBuffer wallPixels=org.lwjgl.BufferUtils.createFloatBuffer(NativeGround.WALL_OWNERS*4+NativeGround.SOURCE_OWNERS*12);
    private NativeRelightMask relightMask;
    private final java.nio.ByteBuffer visiblePixels=org.lwjgl.BufferUtils.createByteBuffer(64*64*2);
    private final byte[] lastRelightPixels=new byte[64*64], lastRelightExterior=new byte[64*64];
    private boolean relightUploaded;
    private int lastRelightX, lastRelightY, lastRelightZ;
    private NativeCloudShadows.State cloudShadows;
    private final NativeCloudShadows.State cloudScratch=new NativeCloudShadows.State();
    private NativeSunbeams.State sunbeams;
    private final NativeSunbeams.State sunbeamScratch=new NativeSunbeams.State();
    public void relight(int base,int valid,NativeRelightMask mask) {relight=base;validity=valid;relightMask=mask;}
    public void cloudShadows(NativeCloudShadows.State state) {cloudShadows=state;}
    public void sunbeams(NativeSunbeams.State state) {sunbeams=state;}
    public void ground(int texture) { ground=texture; }
    public void metadata(int texture) { metadata=texture; }
    public void floor(int texture) {floor=texture;}
    public NativeSurfaces surfaces(NativeReceiver receiver) {
        surfaces.prepare(receiver,depth,width,height);return surfaces;
    }

    public void capture(boolean needsDepth) {
        surfaces.reset();
        output = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int sourceReadBuffer=-1;
        try {
            ensure(viewport[2], viewport[3]);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, output);
            sourceReadBuffer=GL11.glGetInteger(GL11.GL_READ_BUFFER);
            // The final image is attachment0. Never inherit an auxiliary MRT source
            // for the displayed native color (foreground RGB is zero in attachment7).
            if(output!=0) {
                if(sourceReadBuffer!=GL30.GL_COLOR_ATTACHMENT0 && !reportedReadSource) {
                    reportedReadSource=true;
                    System.out.println("[VPISO] native color capture corrected read buffer="+sourceReadBuffer+" to attachment0; framebuffer="+output);
                }
                GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            }
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, color);
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, viewport[0], viewport[1], width, height);
            copiedDepth = needsDepth && GL11.glGetInteger(GL11.GL_DEPTH_BITS) > 0;
            if (copiedDepth) {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, depth);
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, viewport[0], viewport[1], width, height);
            }
            if (ground!=0) {
                GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0+7);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D,groundCopy);
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,viewport[0],viewport[1],width,height);
            }
            if(metadata!=0) {
                GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0+6);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D,metadataCopy);
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,viewport[0],viewport[1],width,height);
            }
            if(floor!=0) {
                if(floorCopy==0)floorCopy=texture(GL30.GL_RGBA32F,GL11.GL_RGBA,GL11.GL_FLOAT);
                GL43.glCopyImageSubData(floor,GL11.GL_TEXTURE_2D,0,viewport[0],viewport[1],0,
                        floorCopy,GL11.GL_TEXTURE_2D,0,0,0,0,width,height,1);
            }
            if(relight!=0 && validity!=0) {
                if(relightCopy==0) {
                    relightCopy=texture(GL30.GL_RGBA16F,GL11.GL_RGBA,GL11.GL_FLOAT);
                    validityCopy=texture(GL30.GL_R16F,GL11.GL_RED,GL11.GL_FLOAT);
                }
                GL43.glCopyImageSubData(relight,GL11.GL_TEXTURE_2D,0,viewport[0],viewport[1],0,
                        relightCopy,GL11.GL_TEXTURE_2D,0,0,0,0,width,height,1);
                GL43.glCopyImageSubData(validity,GL11.GL_TEXTURE_2D,0,viewport[0],viewport[1],0,
                        validityCopy,GL11.GL_TEXTURE_2D,0,0,0,0,width,height,1);
            }
        } finally {
            if(sourceReadBuffer>=0) GL11.glReadBuffer(sourceReadBuffer);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, binding);
            GL13.glActiveTexture(active);
        }
    }

    public boolean hasDepth() { return copiedDepth; }

    public void draw(NativeReceiver receiver, IsometricEffects effects, int map,
                     Matrix4f[] matrices, float[] texels, float range, int mapSize, int count, float daylight) {
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int[] lampState=NativeLampShadows.save();
        int[] textures = savedTextures, samplers = savedSamplers;
        for (int idx = 0; idx < OVERLAY_UNITS.length; idx++) {
            int unit = OVERLAY_UNITS[idx];
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            textures[idx] = GL11.glGetInteger(unit == UNIT_SHADOW_MAP ? GL30.GL_TEXTURE_BINDING_2D_ARRAY : GL11.GL_TEXTURE_BINDING_2D);
            samplers[idx] = GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, unit);
        }
        try (NativeLighting.Scope lighting=NativeLighting.open(effects.needsShadows()?NativeShadowMaps.scene():null,receiver)) {
            if (program == null || programPack!=GlProgram.pack()) {
                GlProgram next = compileOverlayProgram();
                if(program!=null)program.delete();
                program=next;programPack=GlProgram.pack();
                regionOriginLoc=org.lwjgl.opengl.GL20.glGetUniformLocation(program.id(),"vpIsoNativeRegionOrigin");
                visibleOriginLoc=org.lwjgl.opengl.GL20.glGetUniformLocation(program.id(),"nativeVisibleOrigin");
                if(vao==0)vao = GL30.glGenVertexArrays();
            }
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, output);
            GL11.glViewport(viewport[0], viewport[1], width, height);
            GL11.glDisable(GL11.GL_SCISSOR_TEST); GL11.glDisable(GL11.GL_STENCIL_TEST);
            GL11.glDisable(GL11.GL_DEPTH_TEST); GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_BLEND); GL11.glDisable(GL11.GL_ALPHA_TEST); GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glColorMask(true, true, true, true);
            for (int unit : OVERLAY_UNITS) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit); GL33.glBindSampler(unit, 0);
                if (unit == UNIT_SHADOW_MAP) {
                    GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, map);
                } else {
                    int tex = switch (unit) {
                        case 0 -> color;
                        case UNIT_DEPTH -> depth;
                        case 3 -> groundCopy;
                        case 4 -> surfaces.texture();
                        case 7 -> surfaces.normals();
                        case 8 -> metadataCopy;
                        case 9 -> relightCopy;
                        case 10 -> validityCopy;
                        case 11 -> visible;
                        case 12 -> wallOwners;
                        case 13 -> surfaces.solar();
                        case 16 -> floorCopy;
                        default -> 0;
                    };
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
                }
            }
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + 5); GL33.glBindSampler(5, 0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + 6); GL33.glBindSampler(6, 0);
            boolean rebase=relight!=0 && validity!=0 && relightMask!=null;
            if(relightMask!=null && (!relightUploaded || lastRelightX!=relightMask.x || lastRelightY!=relightMask.y
                    || lastRelightZ!=relightMask.z || !java.util.Arrays.equals(lastRelightPixels,relightMask.pixels)
                    || !java.util.Arrays.equals(lastRelightExterior,relightMask.exterior))) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0+11);
                int unpack=GL11.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
                GL11.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT);
                try {
                    resetUnpack();
                    visiblePixels.clear();
                    for(int i=0;i<64*64;i++)visiblePixels.put(relightMask.pixels[i]).put(relightMask.exterior[i]);
                    visiblePixels.flip();
                    GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,64,64,GL30.GL_RG,GL11.GL_UNSIGNED_BYTE,visiblePixels);
                    System.arraycopy(relightMask.pixels,0,lastRelightPixels,0,64*64);
                    System.arraycopy(relightMask.exterior,0,lastRelightExterior,0,64*64);
                    lastRelightX=relightMask.x;lastRelightY=relightMask.y;lastRelightZ=relightMask.z;
                    relightUploaded=true;
                } finally {
                    GL11.glPopClientAttrib();org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER,unpack);
                }
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
            }
            if(wallOwners==0 || wallRevision!=NativeGround.wallRevision()) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0+12);
                int unpack=GL11.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
                GL11.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT);
                try {
                    resetUnpack();
                    boolean initial=wallOwners==0;
                    if(initial) {
                        wallOwners=GL11.glGenTextures();GL11.glBindTexture(GL11.GL_TEXTURE_2D,wallOwners);
                        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL30.GL_RGBA32F,NativeGround.WALL_OWNERS,193,0,GL11.GL_RGBA,GL11.GL_FLOAT,0L);
                        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST);
                        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST);
                    }
                    // Moving into new chunks changes only a few source rows.
                    // Initialise every texel once, then upload all changed rows,
                    // including cleared/recycled identities, before this draw.
                    for(int row=0;row<ownerRevisions.length;) {
                        if(!initial && ownerRevisions[row]==NativeGround.ownerRevision(row)){row++;continue;}
                        int first=row++;
                        while(row<ownerRevisions.length && (initial || ownerRevisions[row]!=NativeGround.ownerRevision(row)))row++;
                        wallPixels.clear();NativeGround.ownerRows(wallPixels,first,row-first);
                        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,first,NativeGround.WALL_OWNERS,row-first,GL11.GL_RGBA,GL11.GL_FLOAT,wallPixels);
                        for(int changed=first;changed<row;changed++)ownerRevisions[changed]=NativeGround.ownerRevision(changed);
                    }
                    wallRevision=NativeGround.wallRevision();
                } finally {
                    GL11.glPopClientAttrib();org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER,unpack);
                }
            }
            program.use();
            lighting.uniforms(program,map,count);
            program.setInt("nativeColor", 0); program.setInt("nativeDepth", UNIT_DEPTH);
            if (program.has("shadowMap")) program.setInt("shadowMap", UNIT_SHADOW_MAP);
            program.setInt("nativeGround",3);
            program.setInt("nativeSurfaces",4);program.setInt("surfacesOn",surfaces.texture()!=0?1:0);
            program.setInt("nativeNormals",7);program.setInt("nativeMetadata",8);
            program.setInt("nativeSolar",13);
            program.setInt("nativeFloor",16);program.setInt("floorOn",floor!=0?1:0);
            program.setInt("vpIsoNativeWalls",12);
            program.setInt("metadataOn",metadata!=0?1:0);program.set("nativeWorldZ",receiver.worldZ);
            program.setInt("nativeRelight",9);program.setInt("nativeRelightValidity",10);program.setInt("nativeVisible",11);
            program.setInt("relightOn",rebase && lighting.ready()?1:0);
            program.setInt("vpIsoNativeRegions",11);
            program.setInt("vpIsoNativeRegionsOn",relightMask!=null?1:0);
            if(relightMask!=null) {
                if(regionOriginLoc>=0)org.lwjgl.opengl.GL20.glUniform2i(regionOriginLoc,relightMask.x,relightMask.y);
                program.setInt("vpIsoNativeRegionLevel",relightMask.z);
            }
            if(rebase) {
                if(visibleOriginLoc>=0)org.lwjgl.opengl.GL20.glUniform2i(visibleOriginLoc,relightMask.x,relightMask.y);
                program.setInt("nativeVisibleLevel",relightMask.z);
            }
            boolean shadowReady=effects.needsShadows() && copiedDepth && ground!=0 && lighting.ready();
            boolean sun=map!=0 && count>0;
            boolean lamps=NativeLampShadows.ready(),spots=NativeSpotShadows.ready();
            if (effects.needsShadows()) IsometricBridge.nativeShadowStatus(copiedDepth, ground!=0, lighting.ready() && (sun || lamps || spots));
            program.setInt("shadowsOn",shadowReady && sun?1:0);
            program.set("inverseNative", receiver.inverse);
            program.set("nativeOrigin", receiver.origin[0], receiver.origin[1], receiver.origin[2]);
            program.set("shadowDistance", effects.distance());
            program.set("shadowStrength", effects.shadowStrength());
            program.set("vpIsoNativeShadowSoftness",effects.softness());
            viewpoint.render.SceneData activeScene=NativeShadowMaps.scene();
            Object packKey = programPack != null ? programPack : UNKNOWN_PACK;
            if (cloudSunbeamFailedPack != packKey) {
                try {
                    NativeCloudShadows.State activeClouds=null;
                    if(shadowReady && sun && (effects.needsCloudShadows() || effects.needsSunbeams())) {
                        activeClouds=cloudShadows!=null?cloudShadows:NativeCloudShadows.resolveForRender(activeScene,effects,true,cloudScratch);
                        if(activeClouds.active || activeClouds.fieldReady) NativeCloudShadows.bind();
                    }
                    NativeCloudShadows.applyUniforms(program,activeClouds);
                    NativeSunbeams.State activeBeams=null;
                    if(shadowReady && sun && effects.needsSunbeams()) {
                        activeBeams=sunbeams!=null?sunbeams:NativeSunbeams.resolveForRender(activeScene,effects,activeClouds,false,sunbeamScratch);
                    }
                    NativeSunbeams.applyUniforms(program,activeBeams);
                } catch (Throwable error) {
                    cloudSunbeamFailedPack = packKey;
                    NativeCloudShadows.applyUniforms(program, null);
                    NativeSunbeams.applyUniforms(program, null);
                    System.out.println("[VPISO] cloud shadows/sunbeams disabled for current shader pack after error; core shadows remain active:");
                    error.printStackTrace(System.out);
                }
            } else {
                NativeCloudShadows.applyUniforms(program, null);
                NativeSunbeams.applyUniforms(program, null);
            }
            NativeLampShadows.uniforms(program);
            program.setInt("vpIsoLampsOn",shadowReady && lamps?1:0);
            program.set("vpIsoLampStrength",effects.shadowStrength());
            program.setInt("vpIsoSpotsOn",shadowReady && spots?1:0);
            program.set("vpIsoStyleOn", effects.style() ? 1f : 0f);
            program.set("vpIsoPackGrade", grade.exposure(), grade.contrast(), grade.saturation(), grade.vibrance());
            program.set("vpIsoStyleStrength", effects.styleStrength()); program.set("vpIsoStyleExposure", effects.exposure());
            program.set("vpIsoStyleSaturation", effects.saturation()); program.set("vpIsoStyleContrast", effects.contrast());
            GL30.glBindVertexArray(vao); GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            NativeLampShadows.restore(lampState);
            for (int idx = 0; idx < OVERLAY_UNITS.length; idx++) {
                int unit = OVERLAY_UNITS[idx];
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
                GL11.glBindTexture(unit == UNIT_SHADOW_MAP ? GL30.GL_TEXTURE_2D_ARRAY : GL11.GL_TEXTURE_2D, textures[idx]);
                GL33.glBindSampler(unit, samplers[idx]);
            }
            GL13.glActiveTexture(active);
        }
    }

    private static GlProgram compileOverlayProgram() {
        try {
            return GlProgram.fromSources("VPISO native effects",
                    new GlProgram.Sources(VERTEX, null, null, null, NativeLighting.fragment(FRAGMENT)),
                    Map.of(), Map.of(), List.of("VPISO native effects"));
        } catch (IllegalStateException error) {
            var active = GlProgram.pack();
            if (active == null || active.pack == null || active.pack.builtIn) throw error;
            var fallback = IsometricShaders.builtInBase(active.pack);
            if (fallback != null && fallback != active.pack) {
                try {
                    System.out.println("[VPISO] custom shader pack '" + active.pack.id
                            + "' native overlay shader fell back to '" + fallback.id + "' (" + error.getMessage() + ").");
                    return GlProgram.fromSources("VPISO native effects",
                            new GlProgram.Sources(VERTEX, null, null, null, NativeLighting.fragment(FRAGMENT, fallback)),
                            Map.of(), Map.of(), List.of("VPISO native effects"));
                } catch (IllegalStateException baseError) {
                    error = baseError;
                }
            }
            var library = (viewpoint.platform.ShaderPack) GameAccess.call("viewpoint.platform.ShaderPacks", "find", null,
                    new Class<?>[] { String.class }, "library");
            if (library == null || library == active.pack || library == fallback) throw error;
            System.out.println("[VPISO] custom shader pack '" + active.pack.id
                    + "' native overlay shader fell back to 'library' (" + error.getMessage() + ").");
            return GlProgram.fromSources("VPISO native effects",
                    new GlProgram.Sources(VERTEX, null, null, null, NativeLighting.fragment(FRAGMENT, library)),
                    Map.of(), Map.of(), List.of("VPISO native effects"));
        }
    }

    private void ensure(int w, int h) {
        if (width == w && height == h && color != 0) return;
        if (color != 0) { GL11.glDeleteTextures(color); GL11.glDeleteTextures(depth); GL11.glDeleteTextures(groundCopy); GL11.glDeleteTextures(metadataCopy); }
        GL11.glDeleteTextures(relightCopy);GL11.glDeleteTextures(validityCopy);
        GL11.glDeleteTextures(floorCopy);floorCopy=0;
        relightCopy=validityCopy=0;
        width = w; height = h;
        color = texture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        depth = texture(GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
        groundCopy = texture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        metadataCopy = texture(GL30.GL_RGBA32F,GL11.GL_RGBA,GL11.GL_FLOAT);
        if(visible==0) {
            visible=GL11.glGenTextures();GL11.glBindTexture(GL11.GL_TEXTURE_2D,visible);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL30.GL_RG8,64,64,0,GL30.GL_RG,GL11.GL_UNSIGNED_BYTE,0L);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST);
        }
    }
    private int texture(int internal, int format, int type) {
        int name = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, name);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internal, width, height, 0, format, type, 0L);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        return name;
    }

    private static final int[] UNPACK_STATES={GL11.GL_UNPACK_ROW_LENGTH,GL11.GL_UNPACK_SKIP_ROWS,GL11.GL_UNPACK_SKIP_PIXELS,
            GL11.GL_UNPACK_SWAP_BYTES,GL11.GL_UNPACK_LSB_FIRST,GL12.GL_UNPACK_IMAGE_HEIGHT,GL12.GL_UNPACK_SKIP_IMAGES};

    private static void resetUnpack() {
        org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER,0);
        for(int state:UNPACK_STATES)GL11.glPixelStorei(state,0);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT,1);
    }
}
