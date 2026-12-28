#if !defined INCLUDE_POST_PROCESSING_LUMINARY_POST
#define INCLUDE_POST_PROCESSING_LUMINARY_POST

// The generation of Luminary's GLSL, the same in luminary.glsl, luminary_post.glsl and
// luminary_lights.glsl. Luminary reads it from the pack to tell whether this build patched it, and it
// goes up whenever any of the three files changes.
#ifndef LUMINARY_PATCH_GEN
#define LUMINARY_PATCH_GEN 38
#endif

// Luminary post-process overrides, uploaded each frame via SSBO binding 5.
// All values default to neutral (0 or 1.0) so the shader behaves identically
// when no Luminary post-process values have been set.
// LUMINARY_BUFFERS and LUMINARY_READONLY come from the program: see luminary.glsl.
#ifdef LUMINARY_BUFFERS
#ifndef LUMINARY_READONLY
#define LUMINARY_READONLY
#endif
layout(std430, binding = 5) LUMINARY_READONLY buffer LuminaryPostBuffer {
    float luminary_exposure_bias;  // EV units added on top of Photon exposure (0 = no change)
    float luminary_saturation;     // multiplier on GRADE_SATURATION (1.0 = no change)
    float luminary_contrast;       // multiplier on GRADE_CONTRAST   (1.0 = no change)
    float luminary_bloom;          // multiplier on BLOOM_INTENSITY  (1.0 = no change)
};
#else
const float luminary_exposure_bias = 0.0;
const float luminary_saturation    = 1.0;
const float luminary_contrast      = 1.0;
const float luminary_bloom         = 1.0;
#endif

#endif // INCLUDE_POST_PROCESSING_LUMINARY_POST
