/*
Luminary's shader library, the same file in every patched pack at shaders/luminary/luminary_core.glsl.

Luminary fills a buffer at binding 4 every frame while a patched pack is in use. This file reads it
and works out what each light does: the light on a surface, shadows and coloured glass shadows from
the light's own maps, a projector's picture, light through thin surfaces, the ambient override, and
light in the air (glow and beams). It uses nothing from the pack it sits in; a pack's hunks choose
what they need with the defines below and call the functions they want.

Positions and normals are world space throughout: a pack's player or scene space position plus its
cameraPosition, and normals with the same axes. camera_pos is always the pack's cameraPosition.

Defines a program may set before including this file:
  LUMINARY_BUFFERS        the program may declare Luminary's buffer: GLSL 4.30 or later, or 4.00 with
                          GL_ARB_shader_storage_buffer_object and GL_ARB_shading_language_420pack
                          turned on. Without it every function below returns no light.
  LUMINARY_READONLY       set to readonly from GLSL 4.30; left empty below that, where a strict
                          compiler refuses the word
  LUMINARY_MAPS           declare and read the shadow and glass maps (seven samplers, see below). A map
                          with nothing bound, as Luminary leaves them in a program short of texture
                          units, reads as no shadow and no glass.
  LUMINARY_NO_GLASS       with LUMINARY_MAPS: leave the four glass maps out (no coloured shadows)
  LUMINARY_NO_GOBO        with LUMINARY_MAPS: leave the projector picture out
  LUMINARY_GOBO           declare only the projector picture, so a program can show it with one
                          sampler and no shadows. With it, the projector's light in the air also
                          stops at the picture's frame, as on surfaces (luminary_projector_air)
  LUMINARY_ENERGY_SCALE   1.0 unless set: a brightness 1 white light gives about 1.0 on a surface
                          right next to it. Photon sets 8.0, its light volume's scale.
  LUMINARY_HAS_CAMERA_POSITION_INT  the program already declares cameraPositionInt and
                          cameraPositionFract
  LUMINARY_NO_NORMAL      the surfaces have no real normal (particles): lit from every side
  LUMINARY_DERIVATIVE_NORMAL  fragment programs only: a surface handed to luminary_surface with a zero
                          normal takes the normal of the triangle under the pixel, worked out from the
                          screen derivatives of world_pos and turned towards the camera. Call
                          luminary_surface outside branches that differ between neighbouring pixels.
                          Thousands of blocks from the world origin world_pos is too coarse for this on
                          a held item, so a pack that has the real normal passes that instead.
  LUMINARY_SEED           per-pixel seed for the shadow noise, gl_FragCoord.xy unless set. A compute
                          or vertex program that defines LUMINARY_MAPS must set it.
  LUMINARY_FRAME          frame number that moves the shadow noise each frame, 0 unless set. Only
                          worth setting where a temporal filter follows.
  LUMINARY_SHADOW_TAPS    shadow taps per light and pixel, 8 unless set, at most 16
  LUMINARY_SHADOW_SOFTNESS  radius of the soft shadow edge in map texels, 1.0 unless set
  LUMINARY_NO_GATHER      read the four depths of each shadow tap with four texelFetch calls instead of
                          one textureGather
  LUMINARY_SSS_GAIN       strength of light through thin surfaces, 1.0 unless set
  LUMINARY_AMBIENT_SCALE  strength of the ambient override, 1.0 unless set
  LUMINARY_VOL_STEPS      most samples one light takes along a view ray in luminary_volume, 12 unless set
  LUMINARY_VOL_DENSITY    how much light the air scatters, per block, 0.25 unless set
  LUMINARY_VOL_SCALE      a last multiplier on luminary_volume, 1.0 unless set
  LUMINARY_VOL_ANISO      forward scattering of the air, -0.9 to 0.9, 0 (even) unless set
  LUMINARY_VOL_NEAR_FADE  blocks from the camera over which light in the air fades in, 0 unless set
  LUMINARY_VOL_BUDGET     samples one view ray takes in all in luminary_volume, 64 unless set. Each
                          light the ray passes gets LUMINARY_VOL_STEPS while they last; past that the
                          lights share them out evenly, at least one each, and none is left out.
  LUMINARY_VOL_SHADOWS    with LUMINARY_MAPS: beams take hard shadows and glass colour
  LUMINARY_VOL_GOBO       share of the projector's light it puts in the air, 0.1 unless set. Its
                          picture shows in that light wherever the program has it (LUMINARY_MAPS
                          or LUMINARY_GOBO), in luminary_volume and luminary_volume_at alike
  LUMINARY_VOL_DENSITY_AT(p)  the pack's own fog density at world position p, as a multiplier
  LUMINARY_POST           also declare the post-processing buffer at binding 5 and luminary_grade

Functions (all return linear colour; multiply surface light by the surface colour):
  vec3  luminary_surface(world_pos, camera_pos, normal, geom_normal)
  vec3  luminary_ambient(world_pos, camera_pos, normal, geom_normal, ao)
  vec3  luminary_sss(world_pos, camera_pos, normal, view_dir, thin)
  vec3  luminary_volume(ray_start_world, ray_end_world, camera_pos, dither)
  void  luminary_volume_begin(ray_origin_world, ray_dir, ray_length, camera_pos)
  vec3  luminary_volume_at(world_pos)
  float luminary_ign(pixel, frame)
  vec3  luminary_sss_tint(albedo)
  vec3  luminary_grade(rgb)                        with LUMINARY_POST
normal may carry normal-map detail; geom_normal is the geometry's own normal. Pass the same vector
for both when there is only one. view_dir points from the camera to the surface, and thin is the
pack's own measure of how thin the surface is (leaves 1, solid 0).

Samplers, by Iris name: luminary_spotShadow, luminary_pointShadow, luminary_spotTransDepth,
luminary_spotTransColor, luminary_pointTransDepth, luminary_pointTransColor (2D arrays) and
luminary_gobo (2D). Map sizes come from the textures themselves. Luminary also offers
luminary_glassShare (2D, read with texelFetch) for a pack's own light volume: the share of light each
block texture lets through. This file doesn't read it; docs/SHADERPACK-MANIFEST.md in Luminary's
repository says how a pack does.
*/

#if !defined INCLUDE_LUMINARY_CORE
#define INCLUDE_LUMINARY_CORE

// The patch version of Luminary's GLSL, the same in every Luminary file. Luminary reads it from a
// pack to tell whether this build patched it.
#ifndef LUMINARY_PATCH_GEN
#define LUMINARY_PATCH_GEN 38
#endif
// The level of the functions and defines above. A patch list release says which level its hunks
// call, and a Luminary build only applies releases it has the level for.
#define LUMINARY_LIBRARY 1

#ifndef LUMINARY_ENERGY_SCALE
#define LUMINARY_ENERGY_SCALE 1.0
#endif
#ifndef LUMINARY_SHADOW_TAPS
#define LUMINARY_SHADOW_TAPS 8
#endif
#if LUMINARY_SHADOW_TAPS > 16
#define LUMINARY_SHADOW_TAP_COUNT 16
#else
#define LUMINARY_SHADOW_TAP_COUNT LUMINARY_SHADOW_TAPS
#endif
#ifndef LUMINARY_SHADOW_SOFTNESS
#define LUMINARY_SHADOW_SOFTNESS 1.0
#endif
#ifndef LUMINARY_SEED
#define LUMINARY_SEED gl_FragCoord.xy
#endif
#ifndef LUMINARY_FRAME
#define LUMINARY_FRAME 0
#endif
#ifndef LUMINARY_SSS_GAIN
#define LUMINARY_SSS_GAIN 1.0
#endif
#ifndef LUMINARY_AMBIENT_SCALE
#define LUMINARY_AMBIENT_SCALE 1.0   // an ambient of 1 lights the night about as brightly as a plain noon
#endif
#ifndef LUMINARY_VOL_STEPS
#define LUMINARY_VOL_STEPS 12
#endif
#ifndef LUMINARY_VOL_DENSITY
#define LUMINARY_VOL_DENSITY 0.25
#endif
#ifndef LUMINARY_VOL_SCALE
#define LUMINARY_VOL_SCALE 1.0
#endif
#ifndef LUMINARY_VOL_ANISO
#define LUMINARY_VOL_ANISO 0.0
#endif
#ifndef LUMINARY_VOL_NEAR_FADE
#define LUMINARY_VOL_NEAR_FADE 0.0
#endif
#ifndef LUMINARY_VOL_BUDGET
#define LUMINARY_VOL_BUDGET 64
#endif
#ifndef LUMINARY_VOL_DENSITY_AT
#define LUMINARY_VOL_DENSITY_AT(p) 1.0
#endif
#ifndef LUMINARY_VOL_GOBO
#define LUMINARY_VOL_GOBO 0.1
#endif

#define LUMINARY_SHADOW_NEAR          0.05    // near plane of every caster's projection, as in the baker
#define LUMINARY_SHADOW_BIAS          0.003   // depth bias in blocks for every shadow test
#define LUMINARY_SHADOW_BIAS_SLOPE    0.6     // plus this many map texels times the tangent of the light's incidence
#define LUMINARY_SHADOW_BIAS_MAX      0.08    // the most that slope part adds, in blocks
#define LUMINARY_SHADOW_NORMAL_OFFSET 0.003   // receiver moved this far off its face, towards the light
#define LUMINARY_GLASS_BIAS           0.04    // glass this close in front of a receiver doesn't colour it
#define LUMINARY_VOL_SHADOW_BIAS      0.05    // depth bias of the one-tap shadow test in the air
#define LUMINARY_SURFACE_LIGHT_RADIUS 0.125   // size of the ball a light counts as for facing
#define LUMINARY_SSS_LOBE             4.0     // extra light looking through a thin surface at the light
#define LUMINARY_SSS_LOBE_G           0.65    // how tightly that extra light gathers round the light
#define LUMINARY_SEED_REF_RADIUS      2.0     // see luminary_seed_norm
#define LUMINARY_VOL_MASK_LIGHTS      128     // see luminary_volume_begin; must stay at 128 or below

// Plain maths, with or without the buffers.

float luminary_sq(float x) { return x * x; }
vec3  luminary_sq(vec3 x)  { return x * x; }

// The brightness curve every surface and air sample goes through: raw^0.625, worked out the way
// Photon's light volume reads its own light back (a square root, then times its fourth root), so a
// light on a surface and the same light in Photon's volume match.
vec3 luminary_curve(vec3 raw) {
    vec3 s = sqrt(raw);
    return s * sqrt(sqrt(s));
}

// Interleaved gradient noise: a value in 0..1 per pixel that differs a lot between neighbours and
// spreads evenly over a few pixels. frame moves the pattern each frame.
float luminary_ign(vec2 pixel, int frame) {
    pixel += 5.588238 * float(frame & 63);
    return fract(52.9829189 * fract(dot(pixel, vec2(0.06711056, 0.00583715))));
}

// Henyey-Greenstein phase for cosine c, divided by its value straight ahead, so 1 at c = 1.
float luminary_hg_ratio(float c, float g) {
    float a = 1.0 + g * g;
    return pow(luminary_sq(1.0 - g) / max(a - 2.0 * g * c, 1e-6), 1.5);
}

// Henyey-Greenstein phase for cosine c, the share of light per unit solid angle (even is 1/4pi).
float luminary_hg(float c, float g) {
    float a = 1.0 + g * g;
    return (1.0 - g * g) / (12.5663706 * pow(max(a - 2.0 * g * c, 1e-6), 1.5));
}

// A deeper version of a surface colour, for the light that comes through a thin surface: light
// passed through a leaf has taken its colour twice, so it reads as transmitted rather than as more of
// the same light.
vec3 luminary_sss_tint(vec3 albedo) {
    float peak = max(max(albedo.r, albedo.g), max(albedo.b, 1e-4));
    return albedo * mix(vec3(1.0), albedo / peak, 0.5);
}

// A position rebuilt from depth sits a little off the block face, and the normal of a block face can
// arrive a fraction of a degree off its axis (Photon stores normals in 8 bits per axis). Both are put
// back first for block faces, which geom_normal decides: its normal back on the axis and its position
// back on the 1/16-block model grid along that axis. Block faces arrive within a third of a degree of
// an axis; both corrections fade out over the next two degrees, so a surface that really is tilted is
// left alone. A normal-map normal is snapped by its own angle, so real bump detail keeps its tilt.
void luminary_on_face(vec3 world_pos, vec3 normal, vec3 geom_normal, out vec3 face_pos, out vec3 face_normal) {
    face_pos    = world_pos;
    face_normal = normal;
    vec3  a = abs(geom_normal);
    float m = max(a.x, max(a.y, a.z));
    float w = smoothstep(0.9990, 0.99995, m);
    if (w <= 0.0) return;
    vec3  axis   = a.x == m ? vec3(1.0, 0.0, 0.0) : a.y == m ? vec3(0.0, 1.0, 0.0) : vec3(0.0, 0.0, 1.0);
    vec3  n_axis = axis * sign(dot(geom_normal, axis));
    face_normal = normalize(mix(normal, n_axis, w * smoothstep(0.9990, 0.99995, dot(normal, n_axis))));
    float k = dot(world_pos, axis);
    face_pos += axis * (w * (round(k * 16.0) / 16.0 - k));
}

// The geometry's own normal with the same block-face correction: the plane shadows are tested on.
// Normal-map detail is left out, since the shadow maps only hold the real geometry.
vec3 luminary_plane_normal(vec3 geom_normal) {
    vec3  a = abs(geom_normal);
    float m = max(a.x, max(a.y, a.z));
    float w = smoothstep(0.9990, 0.99995, m);
    vec3  axis = a.x == m ? vec3(1.0, 0.0, 0.0) : a.y == m ? vec3(0.0, 1.0, 0.0) : vec3(0.0, 0.0, 1.0);
    return normalize(mix(geom_normal, axis * sign(dot(geom_normal, axis)), w));
}

// How squarely a surface faces a light: 1 straight on, 0 side on or facing away. The light counts as
// a small ball of LUMINARY_SURFACE_LIGHT_RADIUS, so a surface level with it gets the same small,
// smooth share of its light every time instead of a hard edge. A surface the light is further in
// front of than that is lit exactly as a point light would light it.
float luminary_facing(vec3 to_face, vec3 face_normal) {
#ifdef LUMINARY_NO_NORMAL
    return 1.0;   // no real normal: lit from every side
#endif
    float d2  = max(dot(to_face, to_face), 1e-8);
    float NoL = -dot(to_face, face_normal) * inversesqrt(d2);
    float r   = LUMINARY_SURFACE_LIGHT_RADIUS;
    float s   = r * inversesqrt(d2 + r * r);   // sine of the ball's angular radius, never above 1
    if (NoL >= s)  return NoL;
    if (NoL <= -s) return 0.0;
    return (NoL + s) * (NoL + s) / (4.0 * s);
}

#ifdef LUMINARY_BUFFERS
#ifndef LUMINARY_READONLY
#define LUMINARY_READONLY
#endif

// Matches SsboUploader's std430 packing exactly: 112 bytes per light, 7 rows of 4 floats.
struct LuminaryLight {
    float px, py, pz, radius;      // row 0: position, radius
    float cx, cy, cz, brightness;  // row 1: colour, brightness (below 0 takes light away)
    int   type;                    // row 2: 0 point, 1 area panel, 2 spot
    float dx, dy, dz;              // row 2: spot direction or panel normal, unit length
    float angle;                   // row 3: spot outer cone half angle, radians
    float falloffExp;              // row 3: falloff exponent (above 1 a harder edge, below 1 softer)
    float seedSpread;              // row 3: blocks the full brightness reaches out before falling off
    float innerAngle;              // row 3: spot inner cone half angle, radians; 0 = soft default edge
    float surfaceMul;              // row 4: light on surfaces (0 = none)
    float width;                   // row 4: panel width in blocks (0 = from the radius)
    float height;                  // row 4: panel height in blocks (0 = from the radius)
    float roll;                    // row 4: panel roll about its normal, radians
    float fogMul;                  // row 5: light in the air (0 = none)
    float absoluteMul;             // row 5: 0 = normal falloff, 1 = the same brightness everywhere in range
    float blockShadows;            // row 5: 1 = Photon's light volume stops it at solid blocks
    float shadowIndex;             // row 5: -1 = no maps; spot or panel: its layer; point: slot s, faces 6s..6s+5
    float glassTint;               // row 6: this light's Glass Tint (1 = the glass as it is)
    float sssAmount;               // row 6: light through thin surfaces, 0 = off
    float lpvClear;                // row 6: above 0 only for a light that just went away; it has brightness 0
    float lpad2;                   // row 6: in the first light only, where the lights below 0 end (see luminary_dark_end)
};

layout(std430, binding = 4) LUMINARY_READONLY buffer LuminaryLightBuffer {
    int   luminary_count;          // lights, the ones that just went away included
    float luminary_ambientLevel;   // ambient override, 0 = none
    int   luminary_goboOwner;      // index of the light whose picture luminary_gobo holds, -1 = none
    float luminary_glassTint;      // the global Glass Tint (1 = the glass as it is)
    LuminaryLight luminary_lights[];
};

#ifndef LUMINARY_HAS_CAMERA_POSITION_INT
uniform ivec3 cameraPositionInt;
uniform vec3  cameraPositionFract;
#endif

// Iris moves cameraPosition back by a multiple of 30000 on x and z once the camera is that far from
// the origin (it keeps float precision), and with it every world position a shader rebuilds. Which
// multiple depends on where the camera has been, but cameraPositionInt and cameraPositionFract are
// never moved, so the difference between them gives it. Light positions arrive as real world
// positions and get the same move whenever a light is read.
vec3 luminary_world_shift(vec3 camera_pos) {
    vec3 moved = camera_pos - (vec3(cameraPositionInt) + cameraPositionFract);
    return vec3(round(moved.x / 30000.0) * 30000.0, 0.0, round(moved.z / 30000.0) * 30000.0);
}

// Where a loop that looks for lights below 0 can stop: one past the last of them, so 0 with none. Luminary
// puts it, plus 1, in the first light's spare value. An older Luminary leaves 0 there, and every light is
// looked at.
int luminary_dark_end() {
    if (luminary_count <= 0) return 0;
    int told = int(luminary_lights[0].lpad2);
    return told > 0 ? min(told - 1, luminary_count) : luminary_count;
}

vec3 luminary_light_pos(int i, vec3 shift) {
    return vec3(luminary_lights[i].px, luminary_lights[i].py, luminary_lights[i].pz) + shift;
}

LuminaryLight luminary_light(int i, vec3 shift) {
    LuminaryLight light = luminary_lights[i];
    light.px += shift.x;
    light.pz += shift.z;
    return light;
}

// Furthest a light can reach from its position, in blocks: a sphere for point and spot lights, the
// lit box for an area panel. Rejecting a light on it never changes what gets drawn; it lets each loop
// skip a light that can't touch this pixel, voxel or ray before reading the rest of its data.
float luminary_reach(int i) {
    float spread = max(0.0, luminary_lights[i].seedSpread);
    float reach  = luminary_lights[i].radius + spread;
    int   type   = luminary_lights[i].type;
    if (type != 0 && type != 2) {
        float r  = luminary_lights[i].radius;
        float hw = (luminary_lights[i].width  > 0.001) ? luminary_lights[i].width  * 0.5 : r * 0.5;
        float hh = (luminary_lights[i].height > 0.001) ? luminary_lights[i].height * 0.5 : r * 0.5;
        reach = length(vec3(reach, hw + spread, hh + spread));
    }
    if (isnan(reach)) return 3.0e38;   // corrupt data: never cull, exactly as the range tests behave
    return max(reach, 0.0) + 0.01;
}

// Squared colour energy, the scale every curve below works on. LUMINARY_ENERGY_SCALE sets what
// brightness 1 means. A negative brightness gives negative energy: an absorber.
vec3 luminary_energy(vec3 color, float brightness) {
    return sign(brightness) * luminary_sq(max(color, vec3(0.0)) * (abs(brightness) * LUMINARY_ENERGY_SCALE));
}

// Distance falloff, 0 to 1: full brightness out to seedSpread, then down to 0 at radius + seedSpread
// with the light's falloff exponent. absoluteMul 1 keeps the full brightness all the way.
float luminary_falloff(LuminaryLight light, float dist) {
    float fade = pow(max(0.0, 1.0 - max(0.0, dist - max(0.0, light.seedSpread)) / max(light.radius, 0.001)),
                     max(0.1, light.falloffExp));
    return mix(fade, 1.0, light.absoluteMul);
}

// Every light's shape, 0 to 1, at a point seen from the light (from_light): distance falloff for a
// point light, that and the cone for a spot, and for an area panel the falloff out along its normal
// and past its edges. A panel lights only points more than min_along in front of it: surfaces use
// 1e-4, so float leftovers can't light half of a surface the panel lies flat in, while the air and
// the light volume use 0.
float luminary_shape(LuminaryLight light, vec3 from_light, float min_along) {
    float falloff = max(0.1, light.falloffExp);
    float spread  = max(0.0, light.seedSpread);

    if (light.type == 0 || light.type == 2) {
        float dist = length(from_light);
        if (dist > light.radius + spread) return 0.0;
        float edge = 1.0;
        if (light.type == 2) {
            if (dist < 0.001) return 0.0;
            float cos_angle = dot(from_light / dist, vec3(light.dx, light.dy, light.dz));
            float cos_outer = cos(light.angle);
            if (cos_angle < cos_outer) return 0.0;
            float cos_inner = light.innerAngle < 0.001
                ? mix(cos_outer, 1.0, 0.15)
                : max(cos(light.innerAngle), cos_outer + 0.001);
            edge = smoothstep(cos_outer, cos_inner, cos_angle);
        }
        return luminary_falloff(light, dist) * edge;
    }

    vec3  normal_l   = vec3(light.dx, light.dy, light.dz);
    float dist_along = dot(from_light, normal_l);
    if (dist_along <= min_along || dist_along > light.radius + spread) return 0.0;
    vec3  up          = abs(normal_l.y) < 0.999 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3  tangent_raw = normalize(cross(up, normal_l));
    vec3  bitan_raw   = cross(normal_l, tangent_raw);
    float cr = cos(light.roll), sr = sin(light.roll);
    vec3  tangent   = cr * tangent_raw + sr * bitan_raw;
    vec3  bitangent = cr * bitan_raw   - sr * tangent_raw;
    float hw = (light.width  > 0.001) ? light.width  * 0.5 : light.radius * 0.5;
    float hh = (light.height > 0.001) ? light.height * 0.5 : light.radius * 0.5;
    vec3  in_plane = from_light - dist_along * normal_l;
    float local_x  = abs(dot(in_plane, tangent));
    float local_y  = abs(dot(in_plane, bitangent));
    if (local_x > hw + spread || local_y > hh + spread) return 0.0;
    float eff_x = max(0.0, local_x - hw);
    float eff_y = max(0.0, local_y - hh);
    return luminary_falloff(light, dist_along)
         * mix(pow(max(0.0, 1.0 - eff_x / max(spread, 0.001)), falloff), 1.0, light.absoluteMul)
         * mix(pow(max(0.0, 1.0 - eff_y / max(spread, 0.001)), falloff), 1.0, light.absoluteMul);
}

// The shape with the surface rule for panels.
float luminary_shape(LuminaryLight light, vec3 from_light) {
    return luminary_shape(light, from_light, 1e-4);
}

// A light volume seed is a density written into every voxel a light reaches, so a big light would
// put in far more light than a small one at the same brightness. A light whose seeded volume is
// bigger than a reference light of LUMINARY_SEED_REF_RADIUS is scaled down to put in what the
// reference would; anything that size or smaller is unchanged. The volumes are the closed-form
// integrals of the shape above. Only packs with a light volume (Photon) use this.
float luminary_seed_volume_point(float r, float p, float s, float m) {
    float a = p + 1.0, b = p + 2.0, c = p + 3.0;
    float falloffShell = s * s * r / a + 2.0 * s * r * r / (a * b) + 2.0 * r * r * r / (a * b * c);
    float uniformShell = s * s * r + s * r * r + r * r * r / 3.0;
    return 4.18879 * s * s * s + 12.56637 * mix(falloffShell, uniformShell, m);
}
float luminary_seed_volume_area(float r, float hw, float hh, float p, float s, float m) {
    float k = mix(1.0 / (p + 1.0), 1.0, m);
    return (s + r * k) * (2.0 * hw + 2.0 * s * k) * (2.0 * hh + 2.0 * s * k);
}
float luminary_seed_norm(LuminaryLight light, float p, float s) {
    // An absorber takes light away where it sits. It can't flood, and scaling it down would only
    // weaken it.
    if (light.brightness < 0.0) return 1.0;
    float r  = max(light.radius, 0.001);
    float r0 = LUMINARY_SEED_REF_RADIUS;
    float m  = clamp(light.absoluteMul, 0.0, 1.0);
    float v, v0;
    if (light.type == 0 || light.type == 2) {
        v  = luminary_seed_volume_point(r,  p, s, m);
        v0 = luminary_seed_volume_point(r0, p, s, m);
    } else {
        // The same reference panel whatever size is set, so a big panel can't flood either.
        float hw = light.width  > 0.001 ? light.width  * 0.5 : r * 0.5;
        float hh = light.height > 0.001 ? light.height * 0.5 : r * 0.5;
        v  = luminary_seed_volume_area(r,  hw, hh, p, s, m);
        v0 = luminary_seed_volume_area(r0, r0 * 0.5, r0 * 0.5, p, s, m);
    }
    return clamp(v0 / max(v, 1e-6), 0.0, 1.0);
}

// ---- The frames each light's maps are drawn in ----
// SpotlightShadowBaker renders every map with the same views, so the two change together or shadows
// and pictures drift off whatever casts them.

// A spot light's maps look out along its beam through a square perspective just wide enough to hold
// the outer cone.
struct LuminarySpotFrame {
    vec3  origin;    // the light's position
    vec3  forward;   // beam direction, unit length
    vec3  right;     // horizontal axis of the light's view, unit length
    vec3  up;        // vertical axis of the light's view, unit length
    float focal_scale; // 1 / tan(half angle): scales the edge of the cone to -1..1
};

LuminarySpotFrame luminary_spotFrame(LuminaryLight light) {
    LuminarySpotFrame frame;
    frame.origin  = vec3(light.px, light.py, light.pz);
    frame.forward = normalize(vec3(light.dx, light.dy, light.dz));
    // Held just under 90 degrees, as in the baker. Any wider and the view would pass 180 degrees and
    // the projection would turn inside out.
    frame.focal_scale = 1.0 / tan(clamp(light.angle, 0.01, 1.55));
    // The view's vertical follows world up, or world +Z when the beam points almost straight up or
    // down and world up would be nearly parallel to it.
    vec3 reference = abs(frame.forward.y) > 0.99 ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 1.0, 0.0);
    frame.right = normalize(cross(frame.forward, reference));
    frame.up    = cross(frame.right, frame.forward);
    return frame;
}

// Places world_pos in a spot frame. Returns false when the point is less than min_depth in front of
// the light, or outside the square the cone fits in. Otherwise frame_xy is where it falls in that
// square (-1..1 on both axes) and depth is its distance along the beam.
bool luminary_spotProject(LuminarySpotFrame frame, vec3 world_pos, float min_depth,
                          out vec2 frame_xy, out float depth) {
    vec3 from_light = world_pos - frame.origin;
    depth    = dot(frame.forward, from_light);
    frame_xy = vec2(0.0);
    if (depth < min_depth) return false;
    frame_xy = vec2(frame.focal_scale * dot(frame.right, from_light) / depth,
                    frame.focal_scale * dot(frame.up,    from_light) / depth);
    if (abs(frame_xy.x) > 1.0 || abs(frame_xy.y) > 1.0) return false;
    return true;
}

// An area panel's maps look straight out along its normal through an orthographic box the size of
// the panel, so its rays run parallel.
struct LuminaryPanelFrame {
    vec3 origin;      // centre of the panel
    vec3 normal;      // the side the panel lights, unit length
    vec3 tangent;     // along the panel's width, unit length
    vec3 bitangent;   // along the panel's height, unit length
    vec2 half_size;   // half the width and half the height, in blocks
};

LuminaryPanelFrame luminary_panelFrame(LuminaryLight light) {
    LuminaryPanelFrame frame;
    frame.origin    = vec3(light.px, light.py, light.pz);
    frame.normal    = normalize(vec3(light.dx, light.dy, light.dz));
    // A width or height left at 0 makes that side as long as the radius.
    frame.half_size = vec2((light.width  > 0.001) ? light.width  * 0.5 : light.radius * 0.5,
                           (light.height > 0.001) ? light.height * 0.5 : light.radius * 0.5);
    // The axes before roll take world up as their reference, or world +X for a panel facing straight
    // up or down, the same choice luminary_shape makes.
    vec3  reference  = abs(frame.normal.y) < 0.999 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3  unrolled_x = normalize(cross(reference, frame.normal));
    vec3  unrolled_y = cross(frame.normal, unrolled_x);
    float roll_cos   = cos(light.roll);
    float roll_sin   = sin(light.roll);
    frame.tangent    = roll_cos * unrolled_x + roll_sin * unrolled_y;
    frame.bitangent  = roll_cos * unrolled_y - roll_sin * unrolled_x;
    return frame;
}

// Places world_pos in a panel frame. Returns false when the point is no more than
// LUMINARY_SHADOW_NEAR in front of the panel, or outside its footprint. Otherwise map_uv is where it
// falls on the panel's maps (0..1) and depth is its distance out from the panel.
bool luminary_panelProject(LuminaryPanelFrame frame, vec3 world_pos, out vec2 map_uv, out float depth) {
    vec3 from_light = world_pos - frame.origin;
    depth  = dot(from_light, frame.normal);
    map_uv = vec2(0.0);
    if (depth <= LUMINARY_SHADOW_NEAR) return false;
    float along_width  = dot(from_light, frame.tangent);
    float along_height = dot(from_light, frame.bitangent);
    if (abs(along_width) > frame.half_size.x || abs(along_height) > frame.half_size.y) return false;
    map_uv = vec2(along_width / frame.half_size.x, along_height / frame.half_size.y) * 0.5 + 0.5;
    return true;
}

// Which cube face a direction out of a point light hits, and where on that face, by GL's cube-map
// rules: the largest component picks the face, and the other two divided by it give the position.
// Returns (u, v, face) with the faces numbered +X -X +Y -Y +Z -Z, the order the baker renders them
// in. A point light's faces are six layers of an ordinary 2D array texture, so the face is chosen
// here by hand.
vec3 luminary_cubeFaceCoord(vec3 direction) {
    vec3  extent = abs(direction);
    float major;
    vec2  face_xy;
    float face;
    if (extent.x >= extent.y && extent.x >= extent.z) {
        major   = extent.x;
        face_xy = vec2(direction.x > 0.0 ? -direction.z : direction.z, -direction.y);
        face    = direction.x > 0.0 ? 0.0 : 1.0;
    } else if (extent.y >= extent.z) {
        major   = extent.y;
        face_xy = vec2(direction.x, direction.y > 0.0 ? direction.z : -direction.z);
        face    = direction.y > 0.0 ? 2.0 : 3.0;
    } else {
        major   = extent.z;
        face_xy = vec2(direction.z > 0.0 ? direction.x : -direction.x, -direction.y);
        face    = direction.z > 0.0 ? 4.0 : 5.0;
    }
    return vec3(face_xy / major * 0.5 + 0.5, face);
}

// Far end of a caster's depth range: its radius, kept a little past the near plane.
float luminary_shadowFar(LuminaryLight light) {
    return max(light.radius, LUMINARY_SHADOW_NEAR + 0.01);
}

// Blocks from the light that a stored perspective depth (0..1) stands for.
float luminary_perspectiveDistance(float stored, float clip_far) {
    float clip_near = LUMINARY_SHADOW_NEAR;
    return (2.0 * clip_near * clip_far) / (clip_far + clip_near - (stored * 2.0 - 1.0) * (clip_far - clip_near));
}
vec4 luminary_perspectiveDistance(vec4 stored, float clip_far) {
    float clip_near = LUMINARY_SHADOW_NEAR;
    return (2.0 * clip_near * clip_far) / (clip_far + clip_near - (stored * 2.0 - 1.0) * (clip_far - clip_near));
}

// Blocks from the panel that a stored orthographic depth (0..1) stands for. That depth is already
// linear, so this only rescales it.
float luminary_linearDistance(float stored, float clip_far) {
    return LUMINARY_SHADOW_NEAR + stored * (clip_far - LUMINARY_SHADOW_NEAR);
}
vec4 luminary_linearDistance(vec4 stored, float clip_far) {
    return LUMINARY_SHADOW_NEAR + stored * (clip_far - LUMINARY_SHADOW_NEAR);
}

// ---- Shadow, glass and projector maps ----
#if defined LUMINARY_MAPS
// Iris knows all of these as plain 2D textures; Luminary binds the arrays as 2D arrays. A spot or
// area caster owns one layer of the spot maps and a point caster six layers in a row of the point
// maps, one per cube face. Its shadowIndex says which.
uniform sampler2DArray luminary_spotShadow;        // depth seen from each spot or area light
uniform sampler2DArray luminary_pointShadow;       // depth seen from each point light, six faces each
#ifndef LUMINARY_NO_GLASS
#define LUMINARY_GLASS_MAPS
uniform sampler2DArray luminary_spotTransDepth;    // depth of the nearest glass facing the light, 1 = none
uniform sampler2DArray luminary_spotTransColor;    // light let through by all the glass on the ray
uniform sampler2DArray luminary_pointTransDepth;   // the same for each point light face
uniform sampler2DArray luminary_pointTransColor;
#endif
#endif
#if (defined LUMINARY_MAPS && !defined LUMINARY_NO_GOBO) || defined LUMINARY_GOBO
#define LUMINARY_PICTURE
uniform sampler2D luminary_gobo;                   // the active projector's picture, white when none
#endif

// What glass lets through, raised to the light's Glass Tint times the global Glass Tint: 1 gives the
// glass as it is, 0 no colour at all, above 1 a deeper one.
vec3 luminary_glassFilter(vec3 transmission, LuminaryLight light) {
    float g = light.glassTint * luminary_glassTint;
    if (g == 1.0) return transmission;
    if (!(g > 0.0)) return vec3(1.0);
    return pow(max(transmission, vec3(0.0)), vec3(g));
}

// The light a spot or area light lets through glass to world_pos: white when no glass on its maps is
// in front of world_pos, otherwise what all of that glass lets through. Multiply the light's
// brightness by it (its energy by the square), so a light through glass behaves exactly like an
// unglassed light that much dimmer. White too when the program's glass maps have nothing bound.
vec3 luminary_glass(LuminaryLight light, vec3 world_pos) {
#ifdef LUMINARY_GLASS_MAPS
    if (light.shadowIndex < 0.0) return vec3(1.0);
    float clip_far = luminary_shadowFar(light);
    vec3  map_coord;
    float depth;
    float glass_stored;
    float glass_distance;
    if (light.type == 0) {
        if (textureSize(luminary_pointTransDepth, 0).x < 1 || textureSize(luminary_pointTransColor, 0).x < 1) return vec3(1.0);
        vec3 from_light = world_pos - vec3(light.px, light.py, light.pz);
        depth = max(max(abs(from_light.x), abs(from_light.y)), abs(from_light.z));
        if (depth < LUMINARY_SHADOW_NEAR) return vec3(1.0);
        vec3 coord = luminary_cubeFaceCoord(from_light);
        map_coord = vec3(coord.xy, light.shadowIndex * 6.0 + coord.z);
        glass_stored = textureLod(luminary_pointTransDepth, map_coord, 0.0).r;
        if (glass_stored >= 1.0) return vec3(1.0);   // no glass on this ray
        glass_distance = luminary_perspectiveDistance(glass_stored, clip_far);
        if (!(glass_distance < depth - LUMINARY_GLASS_BIAS)) return vec3(1.0);
        return luminary_glassFilter(textureLod(luminary_pointTransColor, map_coord, 0.0).rgb, light);
    }
    if (textureSize(luminary_spotTransDepth, 0).x < 1 || textureSize(luminary_spotTransColor, 0).x < 1) return vec3(1.0);
    vec2 map_uv;
    if (light.type == 2) {
        vec2 frame_xy;
        if (!luminary_spotProject(luminary_spotFrame(light), world_pos, LUMINARY_SHADOW_NEAR, frame_xy, depth)) return vec3(1.0);
        map_uv = frame_xy * 0.5 + 0.5;
    } else {
        if (!luminary_panelProject(luminary_panelFrame(light), world_pos, map_uv, depth)) return vec3(1.0);
    }
    map_coord = vec3(map_uv, light.shadowIndex);
    glass_stored = textureLod(luminary_spotTransDepth, map_coord, 0.0).r;
    if (glass_stored >= 1.0) return vec3(1.0);
    glass_distance = light.type == 2 ? luminary_perspectiveDistance(glass_stored, clip_far)
                                     : luminary_linearDistance(glass_stored, clip_far);
    // Only glass between the light and this point colours it.
    if (!(glass_distance < depth - LUMINARY_GLASS_BIAS)) return vec3(1.0);
    return luminary_glassFilter(textureLod(luminary_spotTransColor, map_coord, 0.0).rgb, light);
#else
    return vec3(1.0);
#endif
}

// The active projector's picture where it lands on world_pos, as a multiplier on the light's colour:
// white lets the light through, black stops it and colours tint it.
vec3 luminary_projector(LuminaryLight light, vec3 world_pos) {
#ifdef LUMINARY_PICTURE
    vec2  frame_xy;
    float depth;
    if (!luminary_spotProject(luminary_spotFrame(light), world_pos, LUMINARY_SHADOW_NEAR, frame_xy, depth)) return vec3(1.0);
    // The picture is stored top row first, so y is flipped.
    vec3 picture = textureLod(luminary_gobo, vec2(frame_xy.x, -frame_xy.y) * 0.5 + 0.5, 0.0).rgb;
    // Squaring is a cheap stand-in for sRGB to linear, which gives the picture back its own contrast
    // and saturation.
    return picture * picture;
#else
    return vec3(1.0);
#endif
}

// The projector's picture for its light in the air. With LUMINARY_GOBO, air the picture's frame can't
// place is left dark, as surfaces are: behind the light, at its lens, and where a cone set wider than
// 89 degrees spills past the frame's edge. Without it that air keeps the plain light it had.
vec3 luminary_projector_air(LuminaryLight light, vec3 world_pos) {
#ifdef LUMINARY_GOBO
    vec2  frame_xy;
    float depth;
    if (!luminary_spotProject(luminary_spotFrame(light), world_pos, LUMINARY_SHADOW_NEAR, frame_xy, depth)) return vec3(0.0);
#endif
    return luminary_projector(light, world_pos);
}

#if defined LUMINARY_MAPS
// A constant set of points spread evenly over the unit disk, each one as far from the others as it can
// be. Every leading part of the list is spread evenly too, so fewer taps still cover the disk.
const vec2 luminary_shadowDisk[16] = vec2[16](
    vec2( 0.0049, -0.0802), vec2( 0.0077,  0.7478), vec2( 0.1821, -0.7809), vec2(-0.6884,  0.3141),
    vec2( 0.7652,  0.1260), vec2(-0.5955, -0.5254), vec2( 0.7134, -0.4908), vec2(-0.4873,  0.7876),
    vec2( 0.5685,  0.6854), vec2(-0.2960, -0.8902), vec2(-0.9160, -0.1294), vec2( 0.3228,  0.2908),
    vec2(-0.2246,  0.3362), vec2(-0.4453, -0.0979), vec2( 0.4255, -0.1385), vec2(-0.1730, -0.4759)
);

// The four stored depths around map_uv, in textureGather's order: (left, top), (right, top),
// (right, bottom), (left, bottom). corner_uv must be the corner the four texels share.
// One textureGather reads all four. It is part of GLSL from 4.00, which every program with
// LUMINARY_BUFFERS already is (the light loops use findLSB, also 4.00), so it needs no version test:
// Iris's preprocessor, which decides every #if here, knows no __VERSION__. The texelFetch version
// below gives the same four values, edges included, since the maps clamp to their edge.
vec4 luminary_gather(sampler2DArray maps, vec2 corner_uv, float layer, vec2 res) {
#ifndef LUMINARY_NO_GATHER
    return textureGather(maps, vec3(corner_uv, layer));
#else
    ivec2 top_right = ivec2(floor(corner_uv * res + 0.5));
    ivec2 last      = ivec2(res) - 1;
    int   z         = int(layer + 0.5);
    ivec2 lo = clamp(top_right - 1, ivec2(0), last);
    ivec2 hi = clamp(top_right,     ivec2(0), last);
    return vec4(texelFetch(maps, ivec3(lo.x, hi.y, z), 0).r, texelFetch(maps, ivec3(hi.x, hi.y, z), 0).r,
                texelFetch(maps, ivec3(hi.x, lo.y, z), 0).r, texelFetch(maps, ivec3(lo.x, lo.y, z), 0).r);
#endif
}

// One shadow tap with a bilinear compare. The receiver's plane gives the exact depth it has at the
// centre of each of the four texels around map_uv, as depth = dot(num, (1, x, y)) / dot(den, (1, x, y))
// with x and y the texel centre at -1..1 across the map. Each texel is compared with its own depth,
// so a slanted surface never shadows itself, and the four results are blended by how close map_uv
// is to each. fallback is the tap's own depth, used where the plane gives none.
float luminary_shadowTap(sampler2DArray maps, vec2 map_uv, float layer, vec2 res, vec3 num, vec3 den,
                         float fallback, float slack, float bias, float clip_far, bool linear_depth) {
    vec2 st   = map_uv * res - 0.5;
    vec2 base = floor(st);
    vec2 f    = st - base;
    vec4 stored = luminary_gather(maps, (base + 1.0) / res, layer, res);
    vec4 occluder = linear_depth ? luminary_linearDistance(stored, clip_far)
                                 : luminary_perspectiveDistance(stored, clip_far);
    vec2 lo = (base + 0.5) / res * 2.0 - 1.0;
    vec2 hi = lo + 2.0 / res;
    vec4 x  = vec4(lo.x, hi.x, hi.x, lo.x);
    vec4 y  = vec4(hi.y, hi.y, lo.y, lo.y);
    vec4 d  = den.x + den.y * x + den.z * y;
    vec4 receiver = (num.x + num.y * x + num.z * y) / mix(vec4(1.0), d, step(1e-6, abs(d)));
    vec4 usable   = step(1e-6, abs(d)) * step(0.0, receiver);
    receiver = clamp(mix(vec4(fallback), receiver, usable), fallback - slack, fallback + slack);
    vec4 lit = step(receiver - bias, occluder);
    return mix(mix(lit.w, lit.z, f.x), mix(lit.x, lit.y, f.x), f.y);
}

// The depth bias for a receiver depth blocks from the light, whose map texels cover texel_world
// blocks there, with cos_incidence the cosine between its normal and the light's rays. The receiver's
// plane gives each texel its exact depth, so the bias only covers a slightly wrong normal, which
// matters more the more the surface is turned from the light, and the stored depth's precision: a
// 24-bit perspective depth loses it with the square of the distance.
float luminary_shadowBias(float depth, float texel_world, float cos_incidence, bool linear_depth) {
    float c = clamp(abs(cos_incidence), 0.05, 1.0);
    float slope = min(LUMINARY_SHADOW_BIAS_SLOPE * texel_world * sqrt(1.0 - c * c) / c, LUMINARY_SHADOW_BIAS_MAX);
    float precision_loss = linear_depth ? 0.0 : depth * depth * 2.4e-6;
    return LUMINARY_SHADOW_BIAS + slope + precision_loss;
}

// How much of a light reaches a receiver past solid blocks: 1 fully lit, 0 in shadow, in between on a
// soft edge. face_pos is the receiver on its corrected face and plane_normal that face's own normal
// (see luminary_on_face and luminary_plane_normal). The taps lie on the receiver's plane in a disk a
// set number of map texels wide where the receiver is, so the soft edge has the same width in
// blocks however the surface is turned. The disk turns by a different angle in each pixel, so the
// edge breaks into fine grain rather than steps. A map with nothing bound (no size) shadows nothing.
float luminary_shadow(LuminaryLight light, vec3 face_pos, vec3 plane_normal) {
    if (light.shadowIndex < 0.0) return 1.0;
    vec2 res = vec2(light.type == 0 ? textureSize(luminary_pointShadow, 0).xy : textureSize(luminary_spotShadow, 0).xy);
    if (res.x < 1.0 || res.y < 1.0) return 1.0;
    vec3  origin = vec3(light.px, light.py, light.pz);
    float toward = dot(plane_normal, origin - face_pos);
    vec3  n      = plane_normal * (toward < 0.0 ? -1.0 : 1.0);   // the side the light is on
    vec3  receiver = face_pos + n * LUMINARY_SHADOW_NORMAL_OFFSET;
    float clip_far = luminary_shadowFar(light);

    vec3 helper  = abs(n.y) < 0.99 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 disk_x  = normalize(cross(helper, n));
    vec3 disk_y  = cross(n, disk_x);
    float angle  = 6.2831853 * luminary_ign(LUMINARY_SEED, LUMINARY_FRAME);
    vec2  turn   = vec2(cos(angle), sin(angle));
    const int taps = LUMINARY_SHADOW_TAP_COUNT;

    float lit = 0.0;
    if (light.type == 0) {
        vec3  from_light = receiver - origin;
        float face_depth = max(max(abs(from_light.x), abs(from_light.y)), abs(from_light.z));
        if (face_depth < LUMINARY_SHADOW_NEAR) return 1.0;
        float texel_world = 2.0 * face_depth / res.x;
        float radius      = LUMINARY_SHADOW_SOFTNESS * texel_world;
        float bias        = luminary_shadowBias(face_depth, texel_world, dot(n, normalize(-from_light)), false);
        float plane_d     = dot(from_light, n);
        float first_layer = light.shadowIndex * 6.0;
        for (int k = 0; k < taps; k++) {
            vec2 o = luminary_shadowDisk[k];
            o = vec2(o.x * turn.x - o.y * turn.y, o.x * turn.y + o.y * turn.x) * radius;
            vec3  probe = from_light + disk_x * o.x + disk_y * o.y;
            vec3  coord = luminary_cubeFaceCoord(probe);
            float probe_depth = max(max(abs(probe.x), abs(probe.y)), abs(probe.z));
            // Along the ray through face point (x, y), dot(n, direction) is linear in x and y.
            vec3 den;
            if      (coord.z < 0.5) den = vec3( n.x, -n.z, -n.y);
            else if (coord.z < 1.5) den = vec3(-n.x,  n.z, -n.y);
            else if (coord.z < 2.5) den = vec3( n.y,  n.x,  n.z);
            else if (coord.z < 3.5) den = vec3(-n.y,  n.x, -n.z);
            else if (coord.z < 4.5) den = vec3( n.z,  n.x, -n.y);
            else                    den = vec3(-n.z, -n.x, -n.y);
            lit += luminary_shadowTap(luminary_pointShadow, coord.xy, first_layer + coord.z, res,
                                      vec3(plane_d, 0.0, 0.0), den, probe_depth, 64.0 * texel_world,
                                      bias, clip_far, false);
        }
        return lit / float(taps);
    }

    if (light.type == 2) {
        LuminarySpotFrame frame = luminary_spotFrame(light);
        vec2  frame_xy;
        float depth;
        // The map can only shadow what it saw.
        if (!luminary_spotProject(frame, receiver, LUMINARY_SHADOW_NEAR, frame_xy, depth)) return 1.0;
        float texel_world = 2.0 * depth / (frame.focal_scale * res.x);
        float radius      = LUMINARY_SHADOW_SOFTNESS * texel_world;
        float bias        = luminary_shadowBias(depth, texel_world, dot(n, normalize(frame.origin - receiver)), false);
        vec3  num = vec3(dot(receiver - frame.origin, n), 0.0, 0.0);
        vec3  den = vec3(dot(n, frame.forward), dot(n, frame.right) / frame.focal_scale, dot(n, frame.up) / frame.focal_scale);
        for (int k = 0; k < taps; k++) {
            vec2 o = luminary_shadowDisk[k];
            o = vec2(o.x * turn.x - o.y * turn.y, o.x * turn.y + o.y * turn.x) * radius;
            vec2  tap_xy;
            float tap_depth;
            if (!luminary_spotProject(frame, receiver + disk_x * o.x + disk_y * o.y, LUMINARY_SHADOW_NEAR, tap_xy, tap_depth)) {
                lit += 1.0;
                continue;
            }
            lit += luminary_shadowTap(luminary_spotShadow, tap_xy * 0.5 + 0.5, light.shadowIndex, res,
                                      num, den, tap_depth, 64.0 * texel_world, bias, clip_far, false);
        }
        return lit / float(taps);
    }

    LuminaryPanelFrame frame = luminary_panelFrame(light);
    vec2  map_uv;
    float depth;
    if (!luminary_panelProject(frame, receiver, map_uv, depth)) return 1.0;
    float texel_world = 2.0 * max(frame.half_size.x, frame.half_size.y) / res.x;
    float radius      = LUMINARY_SHADOW_SOFTNESS * texel_world;
    float bias        = luminary_shadowBias(depth, texel_world, dot(n, frame.normal), true);
    vec3  num = vec3(dot(receiver - frame.origin, n), -dot(frame.tangent, n) * frame.half_size.x,
                     -dot(frame.bitangent, n) * frame.half_size.y);
    vec3  den = vec3(dot(frame.normal, n), 0.0, 0.0);
    for (int k = 0; k < taps; k++) {
        vec2 o = luminary_shadowDisk[k];
        o = vec2(o.x * turn.x - o.y * turn.y, o.x * turn.y + o.y * turn.x) * radius;
        vec2  tap_uv;
        float tap_depth;
        if (!luminary_panelProject(frame, receiver + disk_x * o.x + disk_y * o.y, tap_uv, tap_depth)) {
            lit += 1.0;
            continue;
        }
        lit += luminary_shadowTap(luminary_spotShadow, tap_uv, light.shadowIndex, res,
                                  num, den, tap_depth, 64.0 * texel_world, bias, clip_far, true);
    }
    return lit / float(taps);
}

// One-tap hard shadow at world_pos, for light in the air, where a soft edge would not show. A map with
// nothing bound shadows nothing.
float luminary_shadowHard(LuminaryLight light, vec3 world_pos) {
    if (light.shadowIndex < 0.0) return 1.0;
    float clip_far = luminary_shadowFar(light);
    if (light.type == 0) {
        if (textureSize(luminary_pointShadow, 0).x < 1) return 1.0;
        vec3  from_light = world_pos - vec3(light.px, light.py, light.pz);
        float face_depth = max(max(abs(from_light.x), abs(from_light.y)), abs(from_light.z));
        if (face_depth < LUMINARY_SHADOW_NEAR) return 1.0;
        vec3  coord  = luminary_cubeFaceCoord(from_light);
        float stored = textureLod(luminary_pointShadow, vec3(coord.xy, light.shadowIndex * 6.0 + coord.z), 0.0).r;
        return face_depth - LUMINARY_VOL_SHADOW_BIAS <= luminary_perspectiveDistance(stored, clip_far) ? 1.0 : 0.0;
    }
    if (textureSize(luminary_spotShadow, 0).x < 1) return 1.0;
    vec2  map_uv;
    float depth;
    if (light.type == 2) {
        vec2 frame_xy;
        if (!luminary_spotProject(luminary_spotFrame(light), world_pos, LUMINARY_SHADOW_NEAR, frame_xy, depth)) return 1.0;
        map_uv = frame_xy * 0.5 + 0.5;
    } else {
        if (!luminary_panelProject(luminary_panelFrame(light), world_pos, map_uv, depth)) return 1.0;
    }
    float stored = textureLod(luminary_spotShadow, vec3(map_uv, light.shadowIndex), 0.0).r;
    float occluder = light.type == 2 ? luminary_perspectiveDistance(stored, clip_far)
                                     : luminary_linearDistance(stored, clip_far);
    return depth - LUMINARY_VOL_SHADOW_BIAS <= occluder ? 1.0 : 0.0;
}
#else
float luminary_shadow(LuminaryLight light, vec3 face_pos, vec3 plane_normal) { return 1.0; }
float luminary_shadowHard(LuminaryLight light, vec3 world_pos) { return 1.0; }
#endif

// ---- Light on surfaces ----

// Direct light from every Luminary light on a surface. Lights with surfaceMul or brightness at 0 or
// below give none here (absorbers act on the ambient override, on a pack's light volume and, through
// the pack's own patch, on all the light on a surface, the sun's and the sky's too). With
// LUMINARY_MAPS a light with maps is shadowed and coloured by glass. The projector whose picture
// luminary_gobo holds lights the square its picture fills, with the picture in it, when the program
// has the picture; a program without it leaves that light out, since a plain cone would read as a
// light rather than a picture. A surface handed in with a zero normal is lit from every side, unless
// LUMINARY_DERIVATIVE_NORMAL gives it the normal of its triangle.
vec3 luminary_surface(vec3 world_pos, vec3 camera_pos, vec3 normal, vec3 geom_normal) {
    if (luminary_count <= 0) return vec3(0.0);

#ifdef LUMINARY_DERIVATIVE_NORMAL
    // A zero normal becomes the triangle's own, from the way world_pos changes to the next pixels,
    // turned to face the camera. The derivatives are taken before any branch of this function, while
    // the neighbouring pixels still run alongside.
    vec3 triangle_n = cross(dFdx(world_pos), dFdy(world_pos));
    if (dot(normal, normal) <= 1e-8 && dot(triangle_n, triangle_n) > 1e-30) {
        normal = normalize(triangle_n);
        if (dot(normal, camera_pos - world_pos) < 0.0) normal = -normal;
        if (dot(geom_normal, geom_normal) <= 1e-8) geom_normal = normal;
    }
#endif
    float normal_len2 = dot(normal, normal);
    float geom_len2   = dot(geom_normal, geom_normal);
    bool  has_normal  = normal_len2 > 1e-8;
    // With neither normal there is no face to go by: the position is used as it is, and each light
    // tests its shadow on a plane turned to face it.
    bool  has_plane   = has_normal || geom_len2 > 1e-8;
    vec3  n  = has_normal ? normal * inversesqrt(normal_len2) : vec3(0.0, 1.0, 0.0);
    vec3  fn = geom_len2 > 1e-8 ? geom_normal * inversesqrt(geom_len2) : n;
    vec3  face_pos    = world_pos;
    vec3  face_normal = n;
    if (has_plane) luminary_on_face(world_pos, n, fn, face_pos, face_normal);
    vec3  plane_n = luminary_plane_normal(fn);
    vec3  shift   = luminary_world_shift(camera_pos);

    vec3 total = vec3(0.0);
    for (int i = 0; i < luminary_count; i++) {
        if (luminary_lights[i].surfaceMul <= 0.0 || luminary_lights[i].brightness <= 0.0) continue;
        {
            vec3  lv    = world_pos - luminary_light_pos(i, shift);
            float reach = luminary_reach(i);
            if (dot(lv, lv) > reach * reach) continue;
        }
        bool owner = i == luminary_goboOwner;
#ifndef LUMINARY_PICTURE
        if (owner && luminary_lights[i].type == 2) continue;
#endif
        LuminaryLight light = luminary_light(i, shift);
        vec3  light_pos = vec3(light.px, light.py, light.pz);
        vec3  to_frag   = world_pos - light_pos;
        vec3  to_face   = face_pos - light_pos;   // to_frag from the corrected block face
        float lambert   = has_normal ? luminary_facing(to_face, face_normal) : 1.0;
        if (lambert <= 0.0) continue;

        // The projector shows its picture when the program has it (and, with maps, when it has its
        // maps), in a square that fades out over a thin border at the frame's edge.
#if defined LUMINARY_MAPS
        bool frame = owner && light.type == 2 && light.shadowIndex >= 0.0;
#else
        bool frame = owner && light.type == 2;
#endif
        float atten;
        if (frame) {
            float dist = length(to_frag);
            if (dist > light.radius + max(0.0, light.seedSpread) || dist < 0.001) continue;
            vec2  frame_xy;
            float frame_depth;
            if (!luminary_spotProject(luminary_spotFrame(light), world_pos, 0.001, frame_xy, frame_depth)) continue;
            atten = luminary_falloff(light, dist) * smoothstep(0.0, 0.08, 1.0 - max(abs(frame_xy.x), abs(frame_xy.y)));
        } else {
            // Point and spot lights measure from the surface as it is, panels from the corrected face,
            // so a panel lying in a floor or wall can't speckle it.
            atten = luminary_shape(light, (light.type == 0 || light.type == 2) ? to_frag : to_face, 1e-4);
        }
        atten *= lambert;
        if (atten <= 0.0) continue;

        vec3 energy = luminary_energy(vec3(light.cx, light.cy, light.cz), light.brightness) * max(0.0, light.surfaceMul);
#if defined LUMINARY_MAPS
        if (light.shadowIndex >= 0.0) {
            vec3 shadow_n = plane_n;
            if (!has_plane) shadow_n = dot(to_frag, to_frag) > 1e-12 ? -normalize(to_frag) : vec3(0.0, 1.0, 0.0);
            atten *= luminary_shadow(light, face_pos, shadow_n);
            vec3 through_glass = luminary_glass(light, face_pos);
            energy *= through_glass * through_glass;
        }
#endif
        vec3 scaled = luminary_curve(energy * atten);
        if (frame) {
            // The picture goes on after the brightness curve, with the beam softly capped first, so
            // its contrast and colours hold at any brightness instead of washing out to white.
            float peak = max(scaled.r, max(scaled.g, scaled.b));
            scaled *= luminary_projector(light, world_pos) / (1.0 + peak);
        }
        total += scaled;
    }
    return total;
}

// ---- Ambient override ----

// The ambient light on a surface, to be multiplied by its colour. It needs no light in the world.
// Shaded a little by the way a face points and by ambient occlusion, so blocks keep their shape. An
// absorber takes it away inside its radius as it takes other light away: one at -1 takes all of an
// ambient of 1 at its centre, and a stronger one reaches further out.
vec3 luminary_ambient(vec3 world_pos, vec3 camera_pos, vec3 normal, vec3 geom_normal, float ao) {
    if (!(luminary_ambientLevel > 0.0)) return vec3(0.0);

    vec3 taken = vec3(0.0);
    // Measured from the corrected block face, so an area panel lying in a floor or wall takes all of
    // that face or none of it instead of speckling it.
    vec3 face_pos, face_normal;
    luminary_on_face(world_pos, normal, geom_normal, face_pos, face_normal);
    vec3 shift = luminary_world_shift(camera_pos);
    int  end   = luminary_dark_end();
    for (int i = 0; i < end; i++) {
        if (luminary_lights[i].brightness >= 0.0 || luminary_lights[i].surfaceMul <= 0.0) continue;
        vec3  from_light = face_pos - luminary_light_pos(i, shift);
        float reach      = luminary_reach(i);
        if (dot(from_light, from_light) > reach * reach) continue;
        LuminaryLight light = luminary_light(i, shift);
        taken -= luminary_energy(vec3(light.cx, light.cy, light.cz), light.brightness)
               * light.surfaceMul * luminary_shape(light, from_light, 1e-4);
    }
    float full = max(luminary_sq(luminary_ambientLevel * LUMINARY_ENERGY_SCALE), 1e-6);
    vec3  left = sqrt(clamp(1.0 - taken / full, vec3(0.0), vec3(1.0)));

    float shading = (0.9 + 0.1 * normal.x) * (0.8 + 0.2 * abs(geom_normal.y)) * ao;
    return left * (luminary_ambientLevel * LUMINARY_AMBIENT_SCALE * shading);
}

// ---- Light through thin surfaces ----

// Light coming through thin surfaces (leaves, plants, wool and so on), for lights with subsurface
// turned on; lights with it off give none. A fragment clearly facing the light gets none of it, so a
// lit front doesn't get brighter; a side-on or back-lit one gets it on top of its surface light.
// Looking through the surface towards the light adds a bright, soft spot round the light, which
// follows the brightness curve linearly and is capped at LUMINARY_SSS_LOBE times the light that
// passes there. The projector is skipped: its picture belongs on the surface it lands on. Multiply by
// the surface colour, or by luminary_sss_tint of it for a deeper transmitted colour.
vec3 luminary_sss(vec3 world_pos, vec3 camera_pos, vec3 normal, vec3 view_dir, float thin) {
    if (luminary_count <= 0 || thin <= 0.001) return vec3(0.0);

    vec3 total = vec3(0.0);
    vec3 shift = luminary_world_shift(camera_pos);
    vec3 view  = dot(view_dir, view_dir) > 1e-8 ? normalize(view_dir) : vec3(0.0);

    for (int i = 0; i < luminary_count; i++) {
        if (luminary_lights[i].sssAmount <= 0.0 || luminary_lights[i].surfaceMul <= 0.0 || luminary_lights[i].brightness <= 0.0) continue;
        if (i == luminary_goboOwner) continue;
        {
            vec3  lv    = world_pos - luminary_light_pos(i, shift);
            float reach = luminary_reach(i);
            if (dot(lv, lv) > reach * reach) continue;
        }
        LuminaryLight light = luminary_light(i, shift);

        vec3  to_frag = world_pos - vec3(light.px, light.py, light.pz);
        float dist    = length(to_frag);
        if (dist < 0.001) continue;
        vec3  to_light = -to_frag / dist;
        float atten    = luminary_shape(light, to_frag, 1e-4);
        if (atten <= 0.0) continue;

        // Nothing when the surface clearly faces the light, most when it faces away.
        float NoL     = dot(normal, to_light);
        float through = (1.0 - smoothstep(-0.2, 0.3, NoL)) * (0.6 + 0.4 * clamp(-NoL, 0.0, 1.0));
        if (through <= 0.0) continue;

        vec3 energy = luminary_energy(vec3(light.cx, light.cy, light.cz), light.brightness) * max(0.0, light.surfaceMul);

#if defined LUMINARY_MAPS
        // A caster's map can tell a wall from the surface itself: test from just past this surface, so
        // its own thickness doesn't count and anything further towards the light still blocks. One block
        // and a little, more at a slant, where a block is thicker along the ray. A panel's rays are all
        // parallel to its normal, so its test moves along that.
        if (light.shadowIndex >= 0.0) {
            vec3 past;
            vec3 facing_light;
            if (light.type == 1) {
                vec3  normal_l = vec3(light.dx, light.dy, light.dz);
                float along    = dot(to_frag, normal_l);
                past = world_pos - normal_l * max(min(1.02, along - 0.1), 0.0);
                facing_light = -normal_l;
            } else {
                past = world_pos + to_light * max(min(1.02 / max(abs(NoL), 0.6), dist - 0.1), 0.0);
                facing_light = to_light;
            }
            atten *= luminary_shadow(light, past, facing_light);
            vec3 through_glass = luminary_glass(light, past);
            energy *= through_glass * through_glass;
        }
#endif

        // Same brightness curve as the surface light, so the two match.
        vec3  scaled = luminary_curve(energy * atten * through);
        float lobe   = luminary_hg_ratio(dot(view, to_light), LUMINARY_SSS_LOBE_G);
        total += scaled * (light.sssAmount + LUMINARY_SSS_LOBE * lobe * min(light.sssAmount, 1.0));
    }

    return total * thin * LUMINARY_SSS_GAIN;
}

// ---- Light in the air ----

// What one light puts into the air at world_pos, before the air's density and the step length:
// its shape in the air through the same brightness curve as surfaces. factor multiplies its energy
// first (shadow and glass). Absorbers and lights with no light in the air give none (what absorbers
// take from the others is luminary_volume_kept). The projector
// keeps LUMINARY_VOL_GOBO of it, a tenth unless the pack sets more, since it reads as a picture
// rather than a light. Its picture is put in by the callers below, where the program has it.
vec3 luminary_volume_light(LuminaryLight light, int i, vec3 world_pos, vec3 factor) {
    if (light.fogMul <= 0.0 || light.brightness <= 0.0) return vec3(0.0);
    float atten = luminary_shape(light, world_pos - vec3(light.px, light.py, light.pz), 0.0);
    if (atten <= 0.0) return vec3(0.0);
    vec3 energy = luminary_energy(vec3(light.cx, light.cy, light.cz), light.brightness) * max(0.0, light.fogMul);
    if (i == luminary_goboOwner) energy *= LUMINARY_VOL_GOBO;
    return luminary_curve(energy * atten * factor);
}

// Whether light i is an absorber that acts on the air and whose reach touches origin + t * dir, t in
// [0, ray_length + slack]. One with no light in the air (fogMul 0) leaves the air alone.
bool luminary_volume_absorbs(int i, vec3 shift, vec3 origin, vec3 dir, float ray_length, float slack) {
    if (luminary_lights[i].brightness >= 0.0 || luminary_lights[i].fogMul <= 0.0) return false;
    vec3  c     = luminary_light_pos(i, shift) - origin;
    vec3  d     = c - dir * clamp(dot(c, dir), 0.0, ray_length);
    float reach = luminary_reach(i) + slack;
    return dot(d, d) <= reach * reach;
}

// What absorbers leave of Luminary's light in the air at world_pos, by the rule the patches use for the
// light on a surface: a quarter at the centre of one at -1, next to nothing at -4. span is the first and
// last light to look at, so a ray that passes no absorber never calls this.
vec3 luminary_volume_kept(ivec2 span, vec3 shift, vec3 world_pos) {
    vec3 dark = vec3(0.0);
    for (int i = span.x; i <= span.y; i++) {
        if (luminary_lights[i].brightness >= 0.0 || luminary_lights[i].fogMul <= 0.0) continue;
        vec3  from_light = world_pos - luminary_light_pos(i, shift);
        float reach      = luminary_reach(i);
        if (dot(from_light, from_light) > reach * reach) continue;
        LuminaryLight light = luminary_light(i, shift);
        vec3 energy = -luminary_energy(vec3(light.cx, light.cy, light.cz), light.brightness);
        dark += luminary_curve(energy / (LUMINARY_ENERGY_SCALE * LUMINARY_ENERGY_SCALE))
              * (light.fogMul * luminary_shape(light, from_light, 0.0));
    }
    return exp2(-2.0 * dark);
}

// Which lights can reach the current view ray, as a bitmask over the first 128 lights, for a pack
// that marches the ray itself and calls luminary_volume_at at each step (Photon's light volume fog).
// luminary_volume_begin also keeps the camera's 30000-block move (see luminary_world_shift) for
// luminary_volume_at, so call it once per ray before the march. A pack that never calls it must set
// luminary_vol_shift itself; every light is then taken at every step.
// Testing each light against the whole ray once and then stepping through only the lights that pass
// removes nearly all the per-step work for small lights. Lights past 128 are not culled.
uvec4 luminary_vol_mask   = uvec4(0u);
bool  luminary_vol_masked = false;
vec3  luminary_vol_shift  = vec3(0.0);
ivec2 luminary_vol_dark   = ivec2(0, -1);   // the first and last absorber the ray passes; none to start with

// Called once per view ray before the march. ray_dir is unit length.
void luminary_volume_begin(vec3 ray_origin, vec3 ray_dir, float ray_length, vec3 camera_pos) {
    luminary_vol_mask   = uvec4(0u);
    luminary_vol_masked = true;
    luminary_vol_shift  = luminary_world_shift(camera_pos);
    // A march that adds up world positions step by step can drift a little off the ideal ray far
    // from the origin. The margin grows with the coordinate size to stay safe.
    float slack = 0.05 + 4e-6 * max(max(abs(ray_origin.x), abs(ray_origin.y)), abs(ray_origin.z));
    luminary_vol_dark = ivec2(0, -1);
    int end = luminary_dark_end();
    for (int i = 0; i < end; i++) {
        if (luminary_volume_absorbs(i, luminary_vol_shift, ray_origin, ray_dir, ray_length, slack))
            luminary_vol_dark = ivec2(luminary_vol_dark.y < 0 ? i : luminary_vol_dark.x, i);
    }
    int n = min(luminary_count, LUMINARY_VOL_MASK_LIGHTS);
    for (int i = 0; i < n; i++) {
        if (luminary_lights[i].fogMul <= 0.0 || luminary_lights[i].brightness <= 0.0) continue;
        vec3  c     = luminary_light_pos(i, luminary_vol_shift) - ray_origin;
        float t     = clamp(dot(c, ray_dir), 0.0, ray_length);
        vec3  d     = c - ray_dir * t;
        float reach = luminary_reach(i) + slack;
        if (dot(d, d) > reach * reach) continue;
        uint bit = 1u << uint(i & 31);
        int  w   = i >> 5;
        if      (w == 0) luminary_vol_mask.x |= bit;
        else if (w == 1) luminary_vol_mask.y |= bit;
        else if (w == 2) luminary_vol_mask.z |= bit;
        else             luminary_vol_mask.w |= bit;
    }
}

// One light's share of luminary_volume_at: unshadowed, with the projector's picture in it where the
// program has the picture (LUMINARY_MAPS or LUMINARY_GOBO), as luminary_volume puts it in.
vec3 luminary_volume_light_at(int i, vec3 shift, vec3 world_pos) {
    LuminaryLight light = luminary_light(i, shift);
    vec3 v = luminary_volume_light(light, i, world_pos, vec3(1.0));
#ifdef LUMINARY_PICTURE
    if (i == luminary_goboOwner && light.type == 2 && any(greaterThan(v, vec3(0.0)))) v *= luminary_projector_air(light, world_pos);
#endif
    return v;
}

// The light every Luminary light puts into the air at world_pos, one step of the pack's own march.
// Unshadowed: the march's program need not have the maps.
vec3 luminary_volume_at(vec3 world_pos) {
    if (luminary_count <= 0) return vec3(0.0);
    vec3 emission = vec3(0.0);
    vec3 shift    = luminary_vol_shift;
    if (!luminary_vol_masked) {
        for (int i = 0; i < luminary_count; i++) emission += luminary_volume_light_at(i, shift, world_pos);
        if (any(greaterThan(emission, vec3(0.0)))) emission *= luminary_volume_kept(ivec2(0, luminary_dark_end() - 1), shift, world_pos);
        return emission;
    }
    for (int w = 0; w < 4; w++) {
        uint bits = w == 0 ? luminary_vol_mask.x : w == 1 ? luminary_vol_mask.y
                  : w == 2 ? luminary_vol_mask.z : luminary_vol_mask.w;
        while (bits != 0u) {
            int b = findLSB(bits);
            bits &= bits - 1u;
            int i = w * 32 + b;
            emission += luminary_volume_light_at(i, shift, world_pos);
        }
    }
    for (int i = LUMINARY_VOL_MASK_LIGHTS; i < luminary_count; i++) emission += luminary_volume_light_at(i, shift, world_pos);
    if (luminary_vol_dark.y >= 0 && any(greaterThan(emission, vec3(0.0)))) emission *= luminary_volume_kept(luminary_vol_dark, shift, world_pos);
    return emission;
}

// Clips the ray origin + t * dir, t in [t0, t1], to where a light can put light into the air: the
// sphere it reaches, then the cone of a spot or the lit box of a panel. False when nothing is left.
bool luminary_volume_clip(LuminaryLight light, int i, vec3 origin, vec3 dir, inout float t0, inout float t1) {
    vec3 light_pos = vec3(light.px, light.py, light.pz);
    vec3 co = origin - light_pos;

    if (light.type == 1) {
        LuminaryPanelFrame frame = luminary_panelFrame(light);
        float spread = max(0.0, light.seedSpread);
        vec3  lo = vec3(-frame.half_size - spread, 0.0);
        vec3  hi = vec3( frame.half_size + spread, light.radius + spread);
        vec3  o  = vec3(dot(co, frame.tangent), dot(co, frame.bitangent), dot(co, frame.normal));
        vec3  v  = vec3(dot(dir, frame.tangent), dot(dir, frame.bitangent), dot(dir, frame.normal));
        for (int a = 0; a < 3; a++) {
            if (abs(v[a]) < 1e-8) {
                if (o[a] < lo[a] || o[a] > hi[a]) return false;
                continue;
            }
            float ta = (lo[a] - o[a]) / v[a];
            float tb = (hi[a] - o[a]) / v[a];
            t0 = max(t0, min(ta, tb));
            t1 = min(t1, max(ta, tb));
        }
        return t1 > t0;
    }

    float reach = luminary_reach(i);
    float b = dot(co, dir);
    float c = dot(co, co) - reach * reach;
    float disc = b * b - c;
    if (disc <= 0.0) return false;
    float root = sqrt(disc);
    t0 = max(t0, -b - root);
    t1 = min(t1, -b + root);
    if (!(t1 > t0)) return false;
    if (light.type != 2 || light.angle >= 1.55) return true;

    // The spot's cone, apex at the light: dot(p, axis) >= |p| cos(angle) on the side it points to.
    // That side is convex, so what the ray keeps of it is one stretch.
    vec3  axis  = normalize(vec3(light.dx, light.dy, light.dz));
    float cos2  = luminary_sq(cos(light.angle));
    float vd    = dot(dir, axis);
    float cd    = dot(co, axis);
    if (abs(vd) < 1e-8) {
        if (cd < 0.0) return false;
    } else if (vd > 0.0) {
        t0 = max(t0, -cd / vd);
    } else {
        t1 = min(t1, -cd / vd);
    }
    if (!(t1 > t0)) return false;
    float qa = vd * vd - cos2;
    float qb = 2.0 * (vd * cd - dot(dir, co) * cos2);
    float qc = cd * cd - dot(co, co) * cos2;
    if (abs(qa) < 1e-8) {
        if (abs(qb) < 1e-8) return qc >= 0.0 && t1 > t0;
        float tl = -qc / qb;
        if (qb > 0.0) t0 = max(t0, tl); else t1 = min(t1, tl);
        return t1 > t0;
    }
    float qd = qb * qb - 4.0 * qa * qc;
    if (qd < 0.0) return qa > 0.0 && t1 > t0;   // inside everywhere when the ray runs within the cone's angle
    float q  = sqrt(qd);
    float r1 = (-qb - q) / (2.0 * qa);
    float r2 = (-qb + q) / (2.0 * qa);
    float rl = min(r1, r2), rh = max(r1, r2);
    if (qa < 0.0) {
        t0 = max(t0, rl);
        t1 = min(t1, rh);
    } else if (vd > 0.0) {
        t0 = max(t0, rh);
    } else {
        t1 = min(t1, rl);
    }
    return t1 > t0;
}

// Whether light i puts light into the air and the sphere it reaches touches origin + t * dir, t in
// [0, ray_length]: a quick test before the light's data is read and its stretch of the ray worked out.
bool luminary_volume_near(int i, vec3 shift, vec3 origin, vec3 dir, float ray_length) {
    if (luminary_lights[i].lpvClear > 0.0 || luminary_lights[i].fogMul <= 0.0 || luminary_lights[i].brightness <= 0.0) return false;
    vec3  c     = luminary_light_pos(i, shift) - origin;
    vec3  d     = c - dir * clamp(dot(c, dir), 0.0, ray_length);
    float reach = luminary_reach(i);
    return dot(d, d) <= reach * reach;
}

// Light in the air, glow and beams, between ray_start_world and ray_end_world (the camera and the
// surface or far plane behind the pixel), in linear colour to add before tonemapping. Each light
// samples only the stretch of the ray it can reach, so the cost depends on the lights the ray passes,
// not on its length. The ray has LUMINARY_VOL_BUDGET samples in all: each light it passes takes
// LUMINARY_VOL_STEPS of them while they last, and once more lights share the ray each takes an even
// share of them, at least one. Every light the ray passes is always counted, so none drops out where
// a ray happens to cross other lights; fewer samples give the same light on average, only grainier.
// dither (0..1, such as luminary_ign) moves the samples per pixel. With LUMINARY_VOL_SHADOWS and the
// maps, beams take shadows and glass colour. An absorber with light in the air of its own (fogMul)
// dims them inside its radius. The projector's beam has its picture in it wherever the
// program has the picture (LUMINARY_MAPS or LUMINARY_GOBO).
vec3 luminary_volume(vec3 ray_start_world, vec3 ray_end_world, vec3 camera_pos, float dither) {
    if (luminary_count <= 0) return vec3(0.0);
    vec3  ray        = ray_end_world - ray_start_world;
    float ray_length = length(ray);
    if (ray_length < 1e-4) return vec3(0.0);
    vec3  dir   = ray / ray_length;
    vec3  shift = luminary_world_shift(camera_pos);

    // The lights this ray passes, so the samples can be shared out among them, and the absorbers.
    int   passed = 0;
    ivec2 dark   = ivec2(0, -1);
    int   end    = luminary_dark_end();
    for (int i = 0; i < luminary_count; i++) {
        if (i < end && luminary_volume_absorbs(i, shift, ray_start_world, dir, ray_length, 0.0)) dark = ivec2(dark.y < 0 ? i : dark.x, i);
        if (!luminary_volume_near(i, shift, ray_start_world, dir, ray_length)) continue;
        float t0 = 0.0, t1 = ray_length;
        if (luminary_volume_clip(luminary_light(i, shift), i, ray_start_world, dir, t0, t1)) passed++;
    }
    if (passed == 0) return vec3(0.0);
    int steps = clamp(int(LUMINARY_VOL_BUDGET) / passed, 1, max(int(LUMINARY_VOL_STEPS), 1));

    vec3 total = vec3(0.0);
    for (int i = 0; i < luminary_count; i++) {
        if (!luminary_volume_near(i, shift, ray_start_world, dir, ray_length)) continue;
        LuminaryLight light = luminary_light(i, shift);
        float t0 = 0.0, t1 = ray_length;
        if (!luminary_volume_clip(light, i, ray_start_world, dir, t0, t1)) continue;

        vec3  light_pos = vec3(light.px, light.py, light.pz);
        float dt  = (t1 - t0) / float(steps);
        vec3  sum = vec3(0.0);
        for (int k = 0; k < steps; k++) {
            float t = t0 + (float(k) + dither) * dt;
            vec3  p = ray_start_world + dir * t;
            vec3  factor = vec3(1.0);
#if defined LUMINARY_VOL_SHADOWS && defined LUMINARY_MAPS
            if (light.shadowIndex >= 0.0) {
                vec3 through_glass = luminary_glass(light, p);
                factor = luminary_shadowHard(light, p) * through_glass * through_glass;
            }
#endif
            vec3 v = luminary_volume_light(light, i, p, factor);
#ifdef LUMINARY_PICTURE
            if (i == luminary_goboOwner && light.type == 2) v *= luminary_projector_air(light, p);
#endif
            if (dark.y >= 0) v *= luminary_volume_kept(dark, shift, p);
            // Light travels out from a point or spot light, and straight out along a panel's normal.
            vec3  travel = light.type == 1 ? vec3(light.dx, light.dy, light.dz) : normalize(p - light_pos + 1e-6);
            float phase  = luminary_hg(-dot(travel, dir), LUMINARY_VOL_ANISO);
            float fade   = LUMINARY_VOL_NEAR_FADE > 0.0 ? smoothstep(0.0, LUMINARY_VOL_NEAR_FADE, t) : 1.0;
            sum += v * (phase * fade * LUMINARY_VOL_DENSITY_AT(p));
        }
        total += sum * dt;
    }
    return total * (LUMINARY_VOL_DENSITY * LUMINARY_VOL_SCALE);
}

#else

// No buffers, so no lights: the pack still compiles and draws.
vec3 luminary_surface(vec3 world_pos, vec3 camera_pos, vec3 normal, vec3 geom_normal) { return vec3(0.0); }
vec3 luminary_ambient(vec3 world_pos, vec3 camera_pos, vec3 normal, vec3 geom_normal, float ao) { return vec3(0.0); }
vec3 luminary_sss(vec3 world_pos, vec3 camera_pos, vec3 normal, vec3 view_dir, float thin) { return vec3(0.0); }
vec3 luminary_volume(vec3 ray_start_world, vec3 ray_end_world, vec3 camera_pos, float dither) { return vec3(0.0); }
void luminary_volume_begin(vec3 ray_origin, vec3 ray_dir, float ray_length, vec3 camera_pos) { }
vec3 luminary_volume_at(vec3 world_pos) { return vec3(0.0); }
bool luminary_vol_masked = false;
vec3 luminary_vol_shift  = vec3(0.0);

#endif // LUMINARY_BUFFERS

// ---- Post-processing values, for packs with no grading hooks of their own ----
#ifdef LUMINARY_POST
#if !defined INCLUDE_POST_PROCESSING_LUMINARY_POST
// Photon's luminary_post.glsl declares the same buffer under this guard, so a program that has one
// skips the other.
#define INCLUDE_POST_PROCESSING_LUMINARY_POST
#ifdef LUMINARY_BUFFERS
layout(std430, binding = 5) LUMINARY_READONLY buffer LuminaryPostBuffer {
    float luminary_exposure_bias;  // EV added to the exposure (0 = no change)
    float luminary_saturation;     // saturation multiplier (1 = no change)
    float luminary_contrast;       // contrast multiplier (1 = no change)
    float luminary_bloom;          // bloom multiplier (1 = no change)
};
#else
const float luminary_exposure_bias = 0.0;
const float luminary_saturation    = 1.0;
const float luminary_contrast      = 1.0;
const float luminary_bloom         = 1.0;
#endif
#endif

// Exposure, saturation and contrast from the post-processing values, on linear colour before
// tonemapping. Contrast turns about a mid grey of 0.18; at contrast 0 every channel is that grey. The
// base of the power is kept just above 0, since pow(0, 0) has no defined value and comes out NaN on
// some GPUs, and black channels are common after the clamp above.
vec3 luminary_grade(vec3 rgb) {
    rgb *= exp2(luminary_exposure_bias);
    float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
    rgb = max(mix(vec3(luma), rgb, luminary_saturation), vec3(0.0));
    return 0.18 * pow(max(rgb / 0.18, vec3(1e-6)), vec3(max(luminary_contrast, 0.0)));
}
#endif

#endif // INCLUDE_LUMINARY_CORE
