#if !defined INCLUDE_LIGHTING_LPV_LUMINARY
#define INCLUDE_LIGHTING_LPV_LUMINARY

// The patch version of Luminary's GLSL, the same in this file, luminary_post.glsl,
// /luminary/luminary_core.glsl and luminary_lights.glsl. Luminary reads it from the pack to tell
// whether this build patched it, and it goes up whenever any of them changes.
#ifndef LUMINARY_PATCH_GEN
#define LUMINARY_PATCH_GEN 38
#endif

// Photon's side of Luminary's shader library, /luminary/luminary_core.glsl, which does the work. This
// file chooses what each Photon program reads, seeds Luminary lights into Photon's light volume and
// keeps the calls Photon's patched files make.
//
// Each program says, before it includes anything, how it may declare Luminary's buffers:
//   LUMINARY_BUFFERS   it can. It is GLSL 4.30 or later, or it turned on the two extensions a lower
//                      version needs (see the top of program/d4_deferred_shading.fsh). Without this
//                      the functions below give no light, and nothing of Luminary's is declared.
//   LUMINARY_READONLY  readonly from GLSL 4.30. Left out below it, where the word is reserved and a
//                      strict compiler such as Intel's refuses it.

// Photon's light volume holds light energy at 8 times the library's own scale, and its fog and block
// light read it back that way, so every Luminary light uses the same scale.
#define LUMINARY_ENERGY_SCALE 8.0

#ifdef PROGRAM_DEFERRED4
// The deferred surface pass reads the shadow, glass and projector maps. With TAA on, the noise that
// turns the soft shadow edge moves every frame, and TAA smooths it out. The light volume's floodfill
// (program/lpv/floodfill.csh) reads the shadow and glass maps too, for the seed in
// get_luminary_emission, and sets that up itself.
#define LUMINARY_MAPS
#ifdef TAA
#define LUMINARY_FRAME frameCounter
#endif
#endif

#ifdef NO_NORMAL
// A particle has no real normal, and Photon lights it from every side.
#define LUMINARY_NO_NORMAL
#endif

#ifdef PROGRAM_COMPOSITE0
// Photon's fog pass, c0_vl.fsh. Where the light volume's fog doesn't run there (Colored Lights and
// Luminary Light Volume both off, or Photon's Colored Lights Fog Scattering off), the pass draws
// Luminary's light in the air with luminary_volume instead (get_luminary_fog below), in the fog the
// volume's light would have lit: the scattering of Photon's light volume fog from lpv_fog.glsl, thinner
// close to the camera as Photon's own march makes it.
mat2x3 get_lpv_fog_coefficients(vec3 position_world);
float luminary_fog_near(vec3 world_pos) {
    vec3 d = world_pos - cameraPosition;
    return 0.1 + 0.9 * clamp(dot(d, d) * (1.0 / 1024.0), 0.0, 1.0);
}
#define LUMINARY_VOL_DENSITY 1.0
#define LUMINARY_VOL_DENSITY_AT(p) (get_lpv_fog_coefficients(p)[0] * luminary_fog_near(p))
// The projector's beam is the plain beam with its picture in it, in every mode: its whole light, not
// the library's tenth, and the picture alone (one sampler) where this pass reads no maps. The
// projector seeds nothing into the light volume (see get_luminary_emission), so with the volume on
// its beam is the light the fog march takes from luminary_volume_at.
#define LUMINARY_VOL_GOBO 1.0
#define LUMINARY_GOBO
#ifndef LUMINARY_LPV
// With Colored Lights and Luminary Light Volume both off there is no light volume, and the air takes
// Luminary's light from luminary_volume alone. It reads each light's shadow and glass maps and the
// projector's picture at every step, so beams keep their shadows, glass colour and picture. With either
// option on this pass reads no map and is as it was.
#define LUMINARY_MAPS
#define LUMINARY_VOL_SHADOWS
#endif
#endif

#include "/luminary/luminary_core.glsl"

#ifdef LUMINARY_BUFFERS

// Iris's 30000-block move for the camera Photon draws from (see luminary_world_shift in the library).
vec3 luminary_world_shift() {
    return luminary_world_shift(cameraPosition);
}

// What one voxel of the light volume may hold. The volume is half float and floodfill rebuilds
// every voxel each frame from the frame before, so whatever a voxel holds stays and spreads. An
// absorber stronger than the light around it would take voxels below 0, and Photon takes the square
// root of what it reads, so those pixels would come out NaN and later passes would spread it over the
// whole frame. A very strong light or absorber would pass the half-float range to infinity, which
// becomes NaN at the next solid block. And a tiny negative left behind never decays to 0 in half
// float. The total a voxel stores is kept between 0 and the largest half float, with NaN as 0. Only
// the total: an absorber's own seed is left whole, so it still takes the light away inside its radius.
float luminary_safe_light(float x) {
    return (isnan(x) || !(x >= 0.0)) ? 0.0 : min(x, 65504.0);
}
vec3 luminary_safe_light(vec3 v) {
    return vec3(luminary_safe_light(v.x), luminary_safe_light(v.y), luminary_safe_light(v.z));
}

// The seeding below needs the light volume: Photon's own with Colored Lights on, or the one Luminary
// Light Volume keeps for Luminary's lights alone (LUMINARY_LPV, see settings.glsl). Nothing else in
// this file reads it.
#ifdef LUMINARY_LPV
// Light passes through a voxel that is empty, marked see-through (128 and up) or tinted glass,
// the same test floodfill uses. Outside the volume counts as closed: nothing can be seeded there.
// The glass ids are 64-79 up to Photon v1.3. A manifest for a release that moved them defines these
// before including this file.
#ifndef LUMINARY_TINT_ID_FIRST
#define LUMINARY_TINT_ID_FIRST 64u
#define LUMINARY_TINT_ID_END 80u
#endif
bool luminary_voxel_open(usampler3D voxels, ivec3 cell) {
    if (clamp(cell, ivec3(0), voxel_volume_size - 1) != cell) return false;
    uint raw = texelFetch(voxels, cell, 0).x;
    uint id  = raw & 127u;
    return raw == 0u || raw >= 128u || (LUMINARY_TINT_ID_FIRST <= id && id < LUMINARY_TINT_ID_END);
}

// A voxel with nothing in it, or only what Photon marks see-through (128 and up). Tinted glass and
// the blocks Photon gives a glass colour (leaves, wool) let light through but are not empty: light
// seeded inside one lights it from within and leaves on every side. Clear glass and clear panes stay
// out of the voxel map, so where the glass words can be read (LUMINARY_GLASS_WORDS, in floodfill) a
// voxel holding a face of glass isn't empty either (see luminary_seed_cell for where its seed goes).
// The middle of a run of glass, where nothing is drawn, still is.
bool luminary_voxel_empty(usampler3D voxels, ivec3 cell) {
    if (clamp(cell, ivec3(0), voxel_volume_size - 1) != cell) return false;
    uint raw = texelFetch(voxels, cell, 0).x;
#ifdef LUMINARY_GLASS_WORDS
    if (raw == 0u && (texelFetch(luminary_glass_sampler, cell, 0).x & 0x7F000000u) != 0u) return false;
#endif
    return raw == 0u || raw >= 128u;
}

// The voxel a block-shadow light seeds: the one holding it, as Photon indexes blocks, when it is
// empty. Light put into a full voxel comes out of every side of it, so a light inside one (made at
// your feet on a slab, path or soul sand, or snapped onto a block, glass, a pane or leaves) seeds the
// nearest empty face neighbour instead, or failing that the nearest one light passes. Ties go to the
// face listed first, up before the rest: a light at your feet stands on a surface.
// Where the glass words can be read (LUMINARY_GLASS_WORDS, in floodfill), a voxel holding glass gives
// its seed only to the air on the light's own side: when the light is on a face of a whole glass block
// (within a sixteenth of a block of it), or in a pane's block beside the pane, which fills its middle
// eighth (within 7/16 of a side; up and down only 5/64, as a pane is full height and honey's top is a
// sixteenth down). Slime and honey have faces inside the block as panes do, but they also draw the
// faces of the whole block, which a pane never does, so their sides take a whole block's sixteenth and
// their top and bottom the pane's 5/64. A light inside the glass, ice, slime and honey included, keeps
// its seed there, and the glass colours it once as it leaves. A light at your feet on soul sand or mud
// (14/16 high), pressed against a pane railing, has no air within reach either: the soul sand fills
// the voxel on your side, or the light is in the soul sand under the pane, where the nearest air may be
// beyond the railing or under the floor. Within 9/64 of the top, its seed goes into the voxel where you
// stand, as on normal ground, so only light that crosses the pane is coloured (see below). A light at a block's middle is half a block from every face, well clear of float
// rounding.
#ifdef LUMINARY_GLASS_WORDS
// A voxel holding a pane: faces inside the block and none of the whole block's, as slime and honey draw.
bool luminary_pane_voxel(ivec3 cell) {
    if (clamp(cell, ivec3(0), voxel_volume_size - 1) != cell) return false;
    uint word = texelFetch(luminary_glass_sampler, cell, 0).x;
    return (word & 0x40000000u) != 0u && (word & 0x3F000000u) == 0u;
}
#endif

ivec3 luminary_seed_cell(usampler3D voxels, vec3 voxel_center) {
    ivec3 cell = ivec3(floor(voxel_center));
    if (luminary_voxel_empty(voxels, cell)) return cell;
    vec3  f = voxel_center - vec3(cell);
    ivec3 faces[6] = ivec3[6](ivec3(0, 1, 0), ivec3(0, -1, 0), ivec3(-1, 0, 0),
                              ivec3(1, 0, 0), ivec3(0, 0, -1), ivec3(0, 0, 1));
    float dist[6]  = float[6](1.0 - f.y, f.y, f.x, 1.0 - f.x, f.z, 1.0 - f.z);
    float reach   = 2.0;
    float reach_y = 2.0;
#ifdef LUMINARY_GLASS_WORDS
    bool  pane   = false;
    // A light on the volume's far edge has its voxel one past the last: no word there.
    uint  word   = clamp(cell, ivec3(0), voxel_volume_size - 1) == cell
                 ? texelFetch(luminary_glass_sampler, cell, 0).x : 0u;
    if ((word & 0x7F000000u) != 0u) {
        bool inner = (word & 0x40000000u) != 0u;
        pane    = inner && (word & 0x3F000000u) == 0u;   // slime and honey draw the block's faces too
        reach   = pane ? 0.4375 : 0.0625;
        reach_y = inner ? 0.078125 : 0.0625;
    }
#endif
    ivec3 best   = cell;
    float best_d = 2.0;
    for (int k = 0; k < 6; k++) {
        if (dist[k] < min(best_d, k < 2 ? reach_y : reach) && luminary_voxel_empty(voxels, cell + faces[k])) {
            best   = cell + faces[k];
            best_d = dist[k];
        }
    }
#ifdef LUMINARY_GLASS_WORDS
    // A light at your feet on soul sand or mud, whose top is an eighth down, pressed against a pane railing.
    // Either the soul sand is beside the pane's block and fills the voxel on the light's own side, with no
    // air within reach, and the voxel above the light's own is air or another pane, so light gets round;
    // or the railing stands on the soul sand, the light is in the soul sand's voxel and the pane fills the
    // voxel above it. There the search above may have found air further off, beyond the railing at a
    // floor's edge or under a floor one block thick, which would colour the light on your side only.
    // Within 9/64 of the top (an eighth, and a 64th more for float rounding), the seed goes into the voxel
    // above the nearest side within 7/16, and nearer than any air found, that holds a block that isn't
    // glass, when it is empty: where you stand, the voxel a light at your feet on normal ground seeds.
    ivec3 above = cell + ivec3(0, 1, 0);
    bool beside_pane = pane && best_d >= 2.0 && (luminary_voxel_empty(voxels, above) || luminary_pane_voxel(above));
    bool under_pane  = reach >= 2.0 && !luminary_voxel_open(voxels, cell) && luminary_pane_voxel(above);
    if ((beside_pane || under_pane) && dist[0] < 0.140625) {
        for (int k = 2; k < 6; k++) {
            ivec3 side = cell + faces[k];
            if (dist[k] >= min(best_d, 0.4375) || clamp(side, ivec3(0), voxel_volume_size - 1) != side) continue;
            if (luminary_voxel_empty(voxels, side)) continue;
            if ((texelFetch(luminary_glass_sampler, side, 0).x & 0x7F000000u) != 0u) continue;   // glass
            if (!luminary_voxel_empty(voxels, side + ivec3(0, 1, 0))) continue;
            best   = side + ivec3(0, 1, 0);
            best_d = dist[k];
        }
    }
#endif
    // No empty neighbour: the light's own voxel if light passes it or it holds glass (whose word carries
    // light through it, ice too), else a neighbour light passes.
    if (best_d < 2.0 || reach < 2.0 || luminary_voxel_open(voxels, cell)) return best;
    for (int k = 0; k < 6; k++) {
        if (dist[k] < best_d && luminary_voxel_open(voxels, cell + faces[k])) {
            best   = cell + faces[k];
            best_d = dist[k];
        }
    }
    return best;
}

// What floodfill keeps of the light it gathered for this voxel: 1, or 0 inside the reach of a light
// that just went away: deleted, hidden or out of range. Floodfill carries a voxel's light over to the
// next frame, losing about 4% a frame in open air (gather_light keeps 7.05 parts in 7.35) and all of it
// at solid blocks, so a light that went away would keep lighting the ground for a second or more while
// what it left spread out. For two frames after it goes, the light stays in the buffer with lpvClear
// set and nothing else, and what the volume holds within its reach plus lpvClear blocks is dropped.
// Other lights refill that space as they always do. Set by get_luminary_emission, which floodfill
// calls first.
float luminary_lpv_keep = 1.0;

// What lights brighter than 0 seed in this voxel, and the part of it that never crossed a face of glass on
// its way there: a block-shadow light's seed, and a light with maps where its glass maps show no glass
// before the voxel. A light without maps seeds through glass, so its seed counts as having crossed it.
// floodfill keeps the share of each voxel's light that never crossed glass (luminary_uncoloured), and light
// seeded inside glass that never crossed glass is coloured there by that glass, as it leaves the glass.
// Set by get_luminary_emission.
vec3 luminary_seed_lit  = vec3(0.0);
vec3 luminary_seed_open = vec3(0.0);

// Seeds Luminary lights into the light volume, per voxel, from floodfill.glsl, so block lighting,
// campfires, particles and entities take Luminary's colour. Lights with surfaceMul 0 are skipped:
// a light only in the air puts nothing in the volume. The voxel map comes in as a parameter: it only
// exists in the floodfill program, and this file is also included by the deferred and fog passes.
vec3 get_luminary_emission(ivec3 voxel_pos, usampler3D voxels) {
    luminary_seed_lit  = vec3(0.0);
    luminary_seed_open = vec3(0.0);
    if (luminary_count <= 0) return vec3(0.0);

    vec3 emission = vec3(0.0);
    vec3 shift    = luminary_world_shift(cameraPosition);
    luminary_lpv_keep = 1.0;

    // scene_to_voxel_space takes a position relative to the camera itself: it adds the camera's place
    // inside its block.
    for (int i = 0; i < luminary_count; i++) {
        if (luminary_lights[i].lpvClear > 0.0) {
            vec3  lv    = vec3(voxel_pos) + 0.5 - scene_to_voxel_space(luminary_light_pos(i, shift) - cameraPosition);
            float reach = luminary_reach(i) + luminary_lights[i].lpvClear;
            if (dot(lv, lv) <= reach * reach) luminary_lpv_keep = 0.0;
            continue;
        }
        if (luminary_lights[i].surfaceMul <= 0.0 || luminary_lights[i].brightness == 0.0) continue;
        {
            vec3  lc    = scene_to_voxel_space(luminary_light_pos(i, shift) - cameraPosition);
            vec3  lv    = vec3(voxel_pos) + 0.5 - lc;
            float reach = luminary_reach(i);
            // Block-shadow lights seed one voxel next to the light (see luminary_seed_cell), whose
            // centre can be up to about 1.7 away.
            if (luminary_lights[i].blockShadows > 0.5) reach = max(reach, 2.0);
            if (dot(lv, lv) > reach * reach) continue;
        }
        LuminaryLight light = luminary_light(i, shift);

        vec3 voxel_center = scene_to_voxel_space(vec3(light.px, light.py, light.pz) - cameraPosition);
        vec3 energy       = luminary_energy(vec3(light.cx, light.cy, light.cz), light.brightness) * max(0.0, light.surfaceMul);

        // Block shadow mode: seed only the light's own voxel and let floodfill carry it through the
        // air and stop it at solid blocks. Only this mode needs the light's voxel inside the volume:
        // the shapes below are worked out per voxel, so a light outside the volume still lights the
        // voxels inside it, with no pop when the player walks away from a big light.
        if (light.blockShadows > 0.5) {
            if (!is_inside_voxel_volume(voxel_center) || i == luminary_goboOwner) continue;
            // Only the voxel holding the light or one of the 26 round it can be the seed: a face
            // neighbour, or for a light at your feet against a pane railing the one above a side.
            if (any(greaterThan(abs(vec3(voxel_pos) - floor(voxel_center)), vec3(1.0)))) continue;
            if (voxel_pos == luminary_seed_cell(voxels, voxel_center)) {
                emission += energy;
                if (light.brightness > 0.0) {
                    luminary_seed_lit  += energy;
                    luminary_seed_open += energy;
                }
            }
            continue;
        }

        // The projector's light comes from its picture on surfaces; a seed would fill the area with a
        // plain glow that reads as a light.
        if (light.type == 2 && i == luminary_goboOwner) continue;

        vec3  from_light = vec3(voxel_pos) + 0.5 - voxel_center;
        float shape      = luminary_shape(light, from_light, 0.0);
        if (shape <= 0.0) continue;
        bool open = false;   // no glass before the voxel, as its glass maps show (see luminary_seed_open)
#ifdef LUMINARY_MAPS
        // A light with shadow and glass maps seeds a voxel only when its maps reach the voxel's centre,
        // and behind glass only the light the glass lets through, the same rule as on surfaces: through
        // glass that passes a tenth, a light of brightness 10 seeds what one of brightness 1 seeds
        // without the glass. What floodfill then carries on through a glass voxel takes that glass's
        // share worked out from its texture (luminary_gather_glass in floodfill.glsl), or Photon's own
        // flat colour for it while Luminary hasn't measured the textures. Absorbers keep their full reach.
        if (light.shadowIndex >= 0.0 && light.brightness > 0.0) {
            vec3  voxel_world = vec3(light.px, light.py, light.pz) + from_light;   // voxels are blocks
            float lit = luminary_shadowHard(light, voxel_world);
            if (lit <= 0.0) continue;
            vec3 through_glass = luminary_glass(light, voxel_world);
            energy *= lit * through_glass * through_glass;
            // A light whose own Glass Tint is 0 reads white through glass, so it can't tell.
            open = light.glassTint > 0.0 && all(equal(through_glass, vec3(1.0)));
        }
#endif
        // A big radius spreads the same light thinner.
        energy *= luminary_seed_norm(light, max(0.1, light.falloffExp), max(0.0, light.seedSpread));
        emission += energy * shape;
        if (light.brightness > 0.0) {
            luminary_seed_lit += energy * shape;
            if (open) luminary_seed_open += energy * shape;
        }
    }

    return emission;
}
#else
// Without the light volume nothing is seeded.
const float luminary_lpv_keep = 1.0;
const vec3 luminary_seed_lit  = vec3(0.0);
const vec3 luminary_seed_open = vec3(0.0);
vec3 get_luminary_emission(ivec3 voxel_pos, usampler3D voxels) { return vec3(0.0); }
#endif

// Light in the air for Photon's fog march in lpv_fog.glsl: once per ray, then at each step.
void luminary_vol_begin(vec3 ray_origin, vec3 ray_dir, float ray_length) {
    luminary_volume_begin(ray_origin, ray_dir, ray_length, cameraPosition);
}
vec3 get_luminary_vol_emission(vec3 world_pos) {
    // A Photon release whose march doesn't call luminary_vol_begin still needs the camera's move.
    if (!luminary_vol_masked) luminary_vol_shift = luminary_world_shift(cameraPosition);
    return luminary_volume_at(world_pos);
}

#ifdef PROGRAM_COMPOSITE0
// Light in the air for c0_vl.fsh where the light volume's fog doesn't run (see the top of this file),
// dimmed by blindness and darkness as Photon dims the light volume's fog.
vec3 get_luminary_fog(vec3 ray_origin_world, vec3 ray_end_world, float dither) {
    return luminary_volume(ray_origin_world, ray_end_world, cameraPosition, dither)
         * clamp(1.0 - blindness - darknessFactor, 0.0, 1.0);
}
#endif

// Direct light on surfaces, from d4_deferred_shading.fsh and the translucent pass. flat_normal is the
// geometry normal from the G-buffer (normal can carry normal-map detail).
vec3 get_luminary_surface_emission(vec3 world_pos, vec3 normal, vec3 flat_normal) {
    return luminary_surface(world_pos, cameraPosition, normal, flat_normal);
}

// The call a pack patched before flat_normal was passed in still makes.
vec3 get_luminary_surface_emission(vec3 world_pos, vec3 normal) {
    return luminary_surface(world_pos, cameraPosition, normal, normal);
}

// The ambient override on surfaces, never put into the light volume: there it would fill the air as
// well, and Photon's fog would draw it as a white haze over the whole frame.
vec3 get_luminary_ambient(vec3 world_pos, vec3 normal, vec3 flat_normal, float ao) {
    return luminary_ambient(world_pos, cameraPosition, normal, flat_normal, ao);
}

// Light through thin surfaces. thin is Photon's own material.sss_amount (leaves, plants, wool and so
// on). Photon uses it for sun, moon and sky light and for a small lift on block light, and all of that
// stays as it is.
vec3 get_luminary_sss(vec3 world_pos, vec3 normal, vec3 view_dir, float thin) {
    return luminary_sss(world_pos, cameraPosition, normal, view_dir, thin);
}

#else

// No buffers, so no lights here: the pack still compiles and draws.
vec3 luminary_safe_light(vec3 v) { return v; }
const float luminary_lpv_keep = 1.0;
const vec3 luminary_seed_lit  = vec3(0.0);
const vec3 luminary_seed_open = vec3(0.0);
vec3 get_luminary_emission(ivec3 voxel_pos, usampler3D voxels) { return vec3(0.0); }
void luminary_vol_begin(vec3 ray_origin, vec3 ray_dir, float ray_length) { }
vec3 get_luminary_vol_emission(vec3 world_pos) { return vec3(0.0); }
vec3 get_luminary_surface_emission(vec3 world_pos, vec3 normal, vec3 flat_normal) { return vec3(0.0); }
vec3 get_luminary_surface_emission(vec3 world_pos, vec3 normal) { return vec3(0.0); }
vec3 get_luminary_ambient(vec3 world_pos, vec3 normal, vec3 flat_normal, float ao) { return vec3(0.0); }
vec3 get_luminary_sss(vec3 world_pos, vec3 normal, vec3 view_dir, float thin) { return vec3(0.0); }
#ifdef PROGRAM_COMPOSITE0
vec3 get_luminary_fog(vec3 ray_origin_world, vec3 ray_end_world, float dither) { return vec3(0.0); }
#endif

#endif // LUMINARY_BUFFERS

#endif // INCLUDE_LIGHTING_LPV_LUMINARY
