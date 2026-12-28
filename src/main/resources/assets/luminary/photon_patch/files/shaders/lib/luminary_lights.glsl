/*
Luminary lights for shader packs other than Photon, as patches made before the shared library call
them.

This file includes Luminary's library, shaders/luminary/luminary_core.glsl, which every patch adds
alongside it, and keeps the call those patches make. Patches made since include the library
themselves and call its functions directly.

Every program that includes this needs #version 430 or later, for the buffer.

Before including, a program may define:
  LUMINARY_HAS_CAMERA_POSITION_INT  the program already declares cameraPositionInt and cameraPositionFract

vec3 luminary_surface_light(vec3 world_pos, vec3 camera_pos, vec3 normal)
  world_pos   the surface position the pack works out: player space position + cameraPosition
  camera_pos  the cameraPosition uniform
  normal      surface normal in world space (player space has the same axes)
Returns the light reaching the surface in linear colour, with each light's colour, brightness and
range applied and weighted by how squarely the surface faces it. A brightness 1 white light gives
about 1.0 on a surface right next to it. Multiply by the surface colour and the pack's own block
light scale. A projector showing a picture gives no light here: this way in has no picture.
*/

#if !defined INCLUDE_LUMINARY_LIGHTS
#define INCLUDE_LUMINARY_LIGHTS

// The patch version of Luminary's GLSL, the same in every Luminary file. Luminary reads it from a
// pack to tell whether this build patched it.
#ifndef LUMINARY_PATCH_GEN
#define LUMINARY_PATCH_GEN 38
#endif

// The programs these patches include this from are all GLSL 4.30 or later.
#ifndef LUMINARY_BUFFERS
#define LUMINARY_BUFFERS
#endif
#ifndef LUMINARY_READONLY
#define LUMINARY_READONLY readonly
#endif
#include "/luminary/luminary_core.glsl"

vec3 luminary_surface_light(vec3 world_pos, vec3 camera_pos, vec3 normal) {
    return luminary_surface(world_pos, camera_pos, normal, normal);
}

#endif // INCLUDE_LUMINARY_LIGHTS
