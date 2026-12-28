# Writing, signing and testing the shader pack patch list

Luminary's shader pack patcher (editor, Global tab, `Patch Shader Pack...`) turns a player's clean
shader pack into "<name> + Luminary" with find/replace hunks. Only Photon's patch is built into the jar.
Every other pack, and any new release of any pack, comes from one file on ethrocky.net, so support for
a new pack release can go out by updating that file instead of shipping a new Luminary build.

This is a how-to: where the list lives, how to add a pack release to it, how each part of a release
works, how to sign the list and how to test it locally before it goes up. The field reference is near
the end, then pack requests.

## Where the list lives

    https://ethrocky.net/luminary/shaderpacks/v1/manifest.json

- Served as a static file (`Content-Type: application/json`, HTTP 200).
- `v1` is the format version. A change older Luminary builds could not read goes to `v2/`, and `v1/`
  keeps being served for them.
- The repo builds it at `site/luminary/shaderpacks/v1/manifest.json`; the site publishes it at the same
  path. Beside the list are `THIRD_PARTY_NOTICES.md`, which credits every pack whose lines the hunks
  quote, and `THIRD_PARTY_LGPL-3.0.txt` and `THIRD_PARTY_GPL-3.0.txt`, which MakeUp - Ultra Fast's
  licence asks for. Publish those four files together, and nothing else from the folder.
- The sources are `shaderpacks/packs.json` (packs, releases, status) and `shaderpacks/hunks/<release
  id>.json` (the hunks of each release), plus Luminary's own GLSL in `shaderpacks/`.
  `tools/build_patch_list.py` writes the list from them. Never edit `manifest.json` by hand: it is
  written again, and unsigned, on every build.

What the jar carries itself:

- Photon's two manifests, `photon_patch/photon_v1.4.json` and `photon_v1.2.json`, made by
  `tools/generate_photon_patch.py` and named in `PatchCatalog`.
- `photon_patch/built_in_packs.json`, the list of other built-in packs. It holds `"packs": []` now, as
  Photon is the only pack built in, but the file and the code that reads it stay.
- The GLSL files a release may name as bundled, under `photon_patch/files/`: Photon's own files,
  `shaders/lib/luminary_lights.glsl` and Luminary's shader library, `shaders/luminary/luminary_core.glsl`
  (`PatchCatalog.CORE_FILE`).

## When Luminary reads it

- Never at game start. The first time in a session that the patcher window opens, or that a pack is
  patched without it (the Patch Shader Pack key, `/luminary patcher patchselected`, or
  `/luminarypack patch` with or without a pack named), the list is fetched in the background. The
  window's Refresh button fetches it again.
- A good copy is saved to `config/luminary/shaderpack-patches.json` and used when the site can't be
  reached. No build has saved it anywhere else. With neither, only the built-in patch is offered, so
  Photon always keeps working.
- A list that isn't JSON, is too big (4 MB), times out or returns anything but 200 is ignored, and
  whatever was in use stays in use. Inside a good list, a pack or release that is wrong in any way is
  left out on its own and the rest still loads; the log names each one left out and why, from the
  saved copy too, except releases left out only for their status (`testing`, `review`, `withdrawn`).
  Fields Luminary doesn't know are ignored.
- The window shows where the list came from: "Patch list: up to date.", "Patch list: saved copy
  (from <date>)." or "Patch list: built-in only.". After a fetch that failed, the brackets give the
  reason instead: "online list not available, HTTP <code>" when the site answered with anything but
  200, "online list too large", "the online list can't be read", or "<host> not reached" when there
  was no connection at all. A list fetched earlier in the same session shows as "Patch list: from
  earlier this session (<reason>).". A test list file (below) that can't be read gives "patch list
  file not read" or "patch list file name not understood", and for a Windows path also ": write its
  path with forward slashes, like C:/Users/Alex/manifest.json"; the log says the same. A test list
  file that reads as broken gives "the patch list file can't be read", and a test list given as a web
  address says "test list" where the live list says "online list". With the testing property on, the
  line ends "Testing releases shown."

## Adding a pack release, step by step

1. Download the official release. Unpack it, copy the pack to `run/shaderpacks/<Name>-dev`, and make
   the edits there. Luminary's shared GLSL goes in unchanged from `shaderpacks/`: for packs other than
   Photon, `shaderpacks/luminary_lights.glsl` and the shader library it includes,
   `shaderpacks/luminary_core.glsl`, at `shaders/luminary/luminary_core.glsl` in the pack. The jar
   carries the same files under `src/main/resources/assets/luminary/photon_patch/files/`
   (`shaders/lib/<name>` and `shaders/luminary/luminary_core.glsl`); keep each pair the same.
2. Add the release to `shaderpacks/packs.json` with `"status": "testing"`, `"smokeTest":
   {"result": "pending"}`, the pack's `detect` markers (see below) and the lines the release relies on
   under `requires`. In `packs.json` a pack lists its releases under `"releases"`, not `"versions"`; a
   release there holds `id`, `name`, `status`, `release`, `smokeTest`, `covers`, `notes` and `requires`,
   and may hold `builtIn`, `patchVersion`, `library` and `minLuminary`. The tool writes the published
   list's `versions`, with `bridge`, `library`, `patchVersion`, `newFiles` and `hunks`, itself, and
   stops on a pack that has `versions` but no `releases`.
3. Make the hunks:

       python -I tools/generate_pack_patch.py <clean zip or folder> run/shaderpacks/<Name>-dev <release id>

   It compares the clean pack with your edited copy and writes `shaderpacks/hunks/<release id>.json`,
   with each changed line as a hunk and the files only the edited copy has. Every such file must be,
   byte for byte, one of the GLSL files in `shaderpacks/`. It applies the hunks to the clean text and
   stops before writing anything unless they rebuild the edited copy exactly. It refuses only a
   release with a manifest of its own in the jar (`photon_patch/<id>.json`), which is Photon's tool's
   job.
4. Build the list:

       python -I tools/build_patch_list.py [--date YYYY-MM-DD] [--signed]

   It reads `BRIDGE` and `LIBRARY` from `PatchCatalog.java` and `PATCH_GEN` from
   `ShaderPackPatcher.java`, checks Luminary's GLSL carries the same numbers, makes the checks the game
   makes, and writes `site/luminary/shaderpacks/v1/manifest.json` and the jar's
   `photon_patch/built_in_packs.json`. It ends with a reminder that the list isn't signed.
5. Test it locally (see [Testing a list locally](#testing-a-list-locally)).
6. Sign it (see [Signing with SignPatchList](#signing-with-signpatchlist)).
7. Publish the four files in `site/luminary/shaderpacks/v1/` (see above), and only those: no copy or
   backup of the list goes up. A `testing` release is in the file but no player is offered it.

## Detect and exclude: telling which pack it is

A pack is recognised by what is inside it, whatever its file is called.

- `detect` is a list of `{file, text}` markers. Any one found means the pack is this pack. Pick text
  only this pack has, in a file every release carries: a line from `shaders.properties`, a heading in
  the lang file, a comment with the pack's name. A marker's text must be at least 4 characters, so a
  short one can't claim every pack.
- `exclude` is an optional list of markers in the same form. Any one found means it is NOT this pack,
  even when `detect` matches. It tells a fork from the pack it came from: Rethinking Voxels keeps
  Complementary's lines, so Complementary's entries exclude it by a line only Rethinking Voxels has.
  `exclude` is ignored for packs built into the jar, so a wrong marker online can't hide a pack the jar
  knows.
- `patchedFiles` lists files only a patched pack has. Every `newFiles` path is added to it
  automatically. It lets the patcher tell a "+ Luminary" pack from a clean one.

A pack that is recognised but has no release that fits is still listed, and the player is told it
can't be patched yet.

## Hunks: find, replace and unique anchors

Each hunk is `{"file", "find", "replace"}`. `find` and `replace` are lists of lines, joined with `\n`.
The patcher reads the file with its line endings made `\n`, finds the `find` text and swaps it for
the `replace` text.

- `find` must occur exactly once in its file. Matches that overlap count separately, so an anchor that
  could land in two places never counts as one. An empty `find` is refused.
- Hunks run in order. Each `find` is looked for in the file as the hunks before it left it, so a later
  hunk can anchor on text an earlier one wrote, and an anchor an earlier hunk removed is gone.
- A good anchor is short and unique: the line you change plus as many lines around it as it takes to
  occur once. `tools/generate_pack_patch.py` widens each `find` until it is unique in the clean file.
  If you write hunks by hand, check the count yourself. A common line (`}` or `#endif`) alone never is.
- `requires` lists `{file, text}` lines that must be in the pack word for word, outside the hunks. Use
  it for what Luminary's GLSL leans on (a function the pack must have, a uniform it declares) when no
  hunk touches it.
- Hunks may edit `.glsl .fsh .vsh .gsh .csh .tcs .tes .properties .lang` files under `shaders/`.

A release fits a pack when every required line is there and every hunk's `find` occurs exactly once.
The first fitting release, in list order, is used, so list releases newest first. A release that changes
nothing the hunks touch is picked up by an older entry with no work, unless every entry of its pack asks
for a line only its own release has. MakeUp's three do, so a newer MakeUp needs an entry of its own.

## New files: the bundled library or GLSL in the list

A release adds files with `newFiles`. Each entry is one of:

| Form | Text it writes |
|---|---|
| `"shaders/luminary/luminary_core.glsl"` | the jar's file at that path under `photon_patch/files/`, written at the same path |
| `{"path": "...", "bundled": "..."}` | the jar's file `bundled` (under `photon_patch/files/`), written at `path` |
| `{"path": "...", "file": "<key>", "sha256": "..."}` | the text of `files[<key>]`, the list's shared table |
| `{"path": "...", "lines": [...]}` | the lines given, joined with `\n`, with an optional `sha256` |

### The bundled shader library

Luminary's shader library, `luminary_core.glsl`, holds the code every pack's patch calls: the light
buffer at binding 4, the post buffer at binding 5, the surface light functions and the shadow maps. The
jar carries it at `shaders/luminary/luminary_core.glsl`, and a patch writes it at that same path in the
pack, where `#include "/luminary/luminary_core.glsl"` finds it. `luminary_lights.glsl` includes it and
keeps the one call older patches make, `luminary_surface_light`.

Every release that uses the library lists it in `newFiles` as the jar's file.
`tools/build_patch_list.py` adds it, first, to any release whose hunks or other files name
`luminary_core.glsl`, so you don't have to. Photon's own manifests are the exception: the jar uses its
own copy of those, so each must list the library itself, and the tool stops for one that doesn't
(run `tools/generate_photon_patch.py` again from an edited copy that holds the library). A bundled file
is the copy in the jar the player runs, so it always matches that Luminary.

Luminary adds the library itself, first, to any release that includes it without listing it: a hunk,
a file from the list, or the jar's copy of a bundled file with `#include "/luminary/luminary_core.glsl"`.
That covers lists written before the library existed, whose releases add only
`shaders/lib/luminary_lights.glsl`, as the jar's copy of that file now includes the library, and the
jar's own manifests too. Without it the patched pack would include a file it lacks, and Iris would
refuse the whole pack.

### Hooking a pack into the library

The library's opening comment lists every define and function; this is the short form. A pack needs
three hooks for the whole set: one where it lights a surface, one full-screen pass where it adds light
in the air, and one where it tonemaps.

1. **Surface light, shadows, glass colour, the projector picture, subsurface and ambient.** In the
   function the pack lights a surface with (Complementary's `DoLighting`, BSL's `GetLighting`), include
   the library with the defines the programs need, then add Luminary's light to the pack's diffuse
   light, the value the surface colour is multiplied by:

       #define LUMINARY_BUFFERS
       #define LUMINARY_READONLY readonly
       #define LUMINARY_MAPS
       #include "/luminary/luminary_core.glsl"
       ...
       vec3 wp = playerPos + cameraPosition;
       vec3 n  = mat3(gbufferModelViewInverse) * normalM;
       diffuse += luminary_surface(wp, cameraPosition, n, geoNormalWorld)
                + luminary_sss(wp, cameraPosition, n, playerPos, thin)
                + luminary_ambient(wp, cameraPosition, n, geoNormalWorld, ao);

   `thin` is the pack's own flag for leaves and plants, 0 for solid blocks. Guard the include so only
   the programs that draw the world get it (terrain, entities, block entities, hand, water and
   translucents, particles), and set `LUMINARY_NO_NORMAL` for particles.
2. **Glow and beams.** In a full-screen pass that has the depth and works in linear colour before bloom
   and tonemapping, add the light in the air between the camera and the surface behind the pixel:

       #define LUMINARY_VOL_SHADOWS
       color += luminary_volume(cameraPosition, playerPos + cameraPosition, cameraPosition, dither);

   A projector keeps a tenth of its light in the air, with its picture in it wherever the program has
   the picture (`LUMINARY_MAPS`), which suits a pack whose own fog is thick. To keep more, define
   `LUMINARY_VOL_GOBO` before the include, up to `1.0` for its whole light, as strong as the same light
   with no gobo, times the picture. `LUMINARY_GOBO` declares the picture alone, one sampler, in a program
   without the maps, so a pass that marches its own fog and calls `luminary_volume_at` at each step can
   have the picture too. With it the projector's light in the air also stops at the picture's frame, as
   on surfaces: none behind the light, and none past the frame's edge for a cone wider than about 89
   degrees. Photon's patch defines both in its fog pass; the other packs' patches define neither.

3. **Absorbers.** `luminary_surface` leaves lights below 0 out, as what they take away is the pack's own
   light. It goes in two steps. First, where the pack still has its block light apart from the sun, moon
   and sky, add Luminary's light to the block light and take off what the absorbers near the surface
   hold, so one at -1 cancels a light of 1. Then multiply the whole lit surface by the share they leave:
   sun, sky, glow, ambient override and highlight, before the pack's own fog. Whatever the pack adds to
   that surface later, such as reflections, bounced light, the enchantment glint or the light inside water,
   needs the same share, and so does anything the program draws and returns before its lighting, such as
   an end portal or a glowing particle. `luminaryAbsorb` in BSL's hunks
   (`lib/lighting/forwardLighting.glsl`) is the worked example: it returns the first and hands the second
   back in `kept`. Photon and the other packs that are `live` have the same function. With no absorber
   near, the light comes back exactly as it was and `kept` is 1, so a pack with no Luminary lights looks
   the same. A pack with auto exposure needs its own fog dimmed inside an absorber too, or the exposure
   opens up until that fog glows: `luminaryFogLeft` in Bliss's hunks and `luminaryHazeLeft` in MakeUp's
   do it. Luminary's own light in the air is dimmed by the library.
   These loops run at every pixel, so stop them at the last absorber: Luminary writes 2 plus its index in
   the first light's `lpad2`, or 1 with no absorber. 0.19.0 writes 0 there, so on 0 look at every light, as
   `luminaryAbsorb` does.
4. **Post-processing.** In the program that tonemaps, include the library with the post buffer alone,
   and grade the colour after the pack's own exposure and before its tonemap:

       #define LUMINARY_POST
       #define LUMINARY_BUFFERS
       #define LUMINARY_READONLY readonly
       #include "/luminary/luminary_core.glsl"
       ...
       if (luminary_exposure_bias != 0.0 || luminary_saturation != 1.0 || luminary_contrast != 1.0)
           color = min(luminary_grade(color), vec3(1e6));

   Skip it at neutral values, as here: its contrast isn't exact at 1, and a pack must look as it did.
   Keep the cap, since a bright light with contrast up reaches values that turn some curves black.
   Check the pack's gamma curve past white too: one that comes back down there, as Super Duper
   Vanilla's does above 15.5, needs its input held where the curve peaks, not at white. Multiply the
   pack's bloom strength by `luminary_bloom`.
5. **GLSL version.** Every program that ends up including the library moves to `#version 430
   compatibility` (or keeps an older version with the two extensions, see below). The stubs that set
   the version are usually short files per dimension (`world0`, `world-1`, `world1`).
6. **Distant Horizons far glass (optional).** Distant Horizons draws far glass and ice in the pack's
   `dh_water` program. Give it Ambient Override only: no maps, as that program has no texture units
   to spare and far glass is past every light's shadows. Define a flag of your own in the `dh_water`
   stubs, include the library under it without `LUMINARY_MAPS`, and add the ambient to the diffuse
   light at ao 1.0, leaving far water out as Photon's patch does:

       #elif defined DH_WATER && defined LUMINARY_FAR_GLASS && !defined VOXY_PATCH
       #define LUMINARY_BUFFERS
       #define LUMINARY_READONLY readonly
       #include "/luminary/luminary_core.glsl"
       ...
       if (mat != DH_BLOCK_WATER) diffuse += luminary_ambient(wp, cameraPosition, n, n, 1.0);

   Leave Voxy's programs out (`VOXY_PATCH` here): Voxy binds its own buffers at 4 and 5 while it
   draws, so a pack can't read Luminary's there. Every release with the ambient override does this.
7. **Glass in a light volume (optional).** A pack with its own light volume can carry light through
   glass by Luminary's rule instead of a fixed colour per glass. Luminary offers a 2D texture,
   `luminary_glassShare`, over the block atlas in cells: read it with `texelFetch` at
   `clamp(ivec2(mc_midTexCoord * vec2(size)), ivec2(0), size - 1)`, where `size` is
   `textureSize(luminary_glassShare, 0)`. A cell's `rgb` is the share of light its sprite lets through,
   1 minus alpha times colour for each texel, 1 for a clear one, averaged over the sprite and not
   clamped; that is a share of brightness, so square it for a volume that holds energy. `a` is -1 for a
   cell Luminary has measured and 1 for one it hasn't. Take a cell only where `a` is below -0.5: a
   sampler with nothing bound reads 1 there, and one Iris left on the block atlas (when Luminary isn't
   running, or the program had no texture unit to spare) reads 0 to 1. A size below 2 means there is no
   table yet. Keep the pack's own colours in either case. The game draws no face between touching
   blocks of one glass, so the middle of a run three or more deep has no face drawn at all; a pack that
   marks glass from its faces should treat that hidden middle as the same glass rather than as air.
   Tell it by nothing at all being drawn there: a block that hides a glass face draws faces of its own,
   even one the volume leaves out (a carpet, a snow layer), and glass that isn't a whole cube (a mod's
   glass slab) can lack a face on a side with nothing hiding it. Glass two or more deep under a carpet,
   round a light block or behind a block that lets light through (wool, leaves) has nothing drawn in
   its first layer either, and light gets in there without crossing glass, so colour the share of a
   neighbour's light that came in that way. Light Luminary seeds inside glass without crossing glass on
   the way (a light at the middle of a solid glass cube) needs the same: count it in that share, and
   colour it where it is seeded in glass with a face drawn. A light seeded into one voxel should go in
   on its own side when it sits on a face of glass, and stay in the glass when it is inside it
   (`luminary_seed_cell` in Photon's `luminary.glsl`). Photon's patch is the worked example
   (`luminary_glass_voxel` in `voxelization.glsl`, which also records the faces drawn and marks a voxel
   where anything else is drawn, and `luminary_gather_glass` and `luminary_uncoloured` in
   `floodfill.glsl`, which carries that share in the light volume's unused alpha, and
   `luminary_seed_open` in `luminary.glsl`).

BSL's releases in `packs.json` are a worked example with every hook, and their `notes` say where each
one goes. List what the hooks lean on but don't edit under `requires`, such as the uniforms the library
needs from the pack (`cameraPositionInt`, `gbufferModelViewInverse`).

### GLSL carried in the list

Text from the list itself, `lines` or a `file` from the shared table, lets GLSL the jar doesn't carry
yet be tried before a Luminary build ships it. Luminary takes it only from:

- a release whose signature checks out (see signing), whatever its status, or
- a `testing` release read with `-Dluminary.patcher.testing=true`.

Any other release that carries text is left out. And whatever the release, text that declares
Luminary's light or post buffer must declare it at binding 4 or 5 and carry `#define LUMINARY_PATCH_GEN`
equal to this build's `PATCH_GEN`, or the release is left out ("carries Luminary GLSL of patch version
N, this Luminary writes M"): a pack it went into would read as patched by another build. Text that
declares neither buffer is not checked for either.

`files` maps a key to `{"lines": [...], "sha256": "..."}`. The text is the lines joined with `\n`; the
hash, when given, is of that text in UTF-8. A file whose hash doesn't match is dropped, and so is every
release that uses it. The shared table sits outside what a release's signature covers, so a signed
release that takes text from it must give the text's `sha256` in its own `newFiles` entry, or it is
left out. `tools/build_patch_list.py` always writes it there.

`tools/build_patch_list.py` puts a file's text in the list when the jar has no copy of it, or a copy
that differs from `shaderpacks/`, and says so. For a `testing` release that is allowed. For any other
status it stops unless you pass `--signed`, which says you will sign the list before publishing it.

### GLSL versions

Luminary's light buffer needs GLSL 4.30, or two extensions below it. A program that includes
`luminary_lights.glsl` must be `#version 430` or later. Photon's programs keep their own `#version 400`
and turn the extensions on instead: the lines at the top of `program/d4_deferred_shading.fsh` name them
(`GL_ARB_shader_storage_buffer_object` and `GL_ARB_shading_language_420pack`, the second for
`binding = 4`) and define `LUMINARY_BUFFERS`, and Iris moves them to right after the version line. There
the buffer is declared without `readonly`, a reserved word below 4.20. A driver without the extensions
leaves `LUMINARY_BUFFERS` undefined, and the pack still compiles, without Luminary's surface light,
shadows or ambient.

## Library and patch version

Two numbers on every release keep the list and the jars in step. `tools/build_patch_list.py` writes
both.

### library

`"library"` is the lowest level of Luminary's shader library the release's hunks and files call. The
jar's level is `PatchCatalog.LIBRARY` (1 now), and the library says the same in
`#define LUMINARY_LIBRARY`. The level goes up when the library gains functions a patch may call, never
for a fix that keeps every function as it was.

- A release with no `"library"` reads as 1, which every list written before the field was for.
- A release whose library is higher than the jar's is left out: "needs a newer Luminary (library N,
  this one has M)". So a release calling functions an older jar doesn't have never breaks that jar's
  packs.
- Anything but a whole number from 0 to 999999 is left out: "its library isn't a whole number".
- The tool writes `LIBRARY`, or a lower `"library"` that `packs.json` gives the release when its hunks
  call nothing newer, so older Luminary builds can use it too. It refuses one above `LIBRARY`.

`"bridge"` is the older, coarser number of the same kind: the Luminary GLSL interface the patch was
written for. This Luminary is `3`, and a release for another bridge is left out, as is one whose bridge
isn't a whole number from 0 to 999999 ("its bridge isn't a whole number").

### patchVersion

`"patchVersion"` is the patch version the release was made at, `PATCH_GEN` in `ShaderPackPatcher`
(38 now). Luminary's GLSL files carry the same number as `#define LUMINARY_PATCH_GEN`, and it goes up
whenever any of them changes. `tools/generate_photon_patch.py` stops when one changed without a new
number (it keeps each file's hash in `tools/patch_generations.json`); `tools/build_patch_list.py` only
checks that every file carries `PATCH_GEN`, so run the Photon tool after any change to Luminary's GLSL,
or raise the number by hand. The game reads it back from a patched pack: a pack whose files carry
another number, or none, counts as patched by another build and shows no lights until it is patched
again.

The same number goes up whenever the hunks of a release the jar carries change, even with the GLSL as
it was, because a list release replaces the jar's release of the same id (`photon_v1.4`, `photon_v1.2`)
only when its patch version is higher than the jar's. The same, a lower one or none keeps the jar's
copy, in the list release's place, so an older saved or online list never brings back an older patch.
Any other release is offered whatever its patch version. The log names each list release set aside,
for example "the saved patch list's photon/photon_v1.4 is patch version 37, not newer than this build's
38, so the built-in patch is used", and the line for a finished patch names the patch it used and its
patch version: "with the built-in patch (patch version 38)".

To push a fix for a built-in release through the list without a new Luminary build, give that release
`"patchVersion"` in `packs.json`, higher than the jars it is for (the tool refuses one below
`PATCH_GEN`), and rebuild the list. It goes in the online list only; the jar's copy always counts as
`PATCH_GEN`. Take it out again once a build with the fix ships at a higher `PATCH_GEN`.

Lists written before the field had its name call it `"generation"`, and the top-level date
`"generated"`. Luminary still reads `"generation"` when a release has no `"patchVersion"`;
`"patchVersion"` wins when both are there. The tool writes only the new names, `"patchVersion"` and
`"updated"`. Anything but a whole number from 0 to 999999 reads as none. Those lists were also written
before the shader library existed, so their releases add `luminary_lights.glsl` alone; Luminary adds
the library to each of them (see [The bundled shader library](#the-bundled-shader-library)), so saved
copies and older test lists still patch packs that load.

## Live and testing

`"status"` decides who is offered a release:

| Status | Offered |
|---|---|
| `live` | to every player |
| `testing` | only with `-Dluminary.patcher.testing=true` |
| `review` | never: it failed its smoke test |
| `withdrawn` | never: it was pulled |

Anything else, or no status, is never offered. Rethinking Voxels and Super Duper Vanilla 1.3.8 are
`testing` until they are checked against Photon. Every other release is `live`.

Complementary, BSL, Solas, Bliss, MakeUp - Ultra Fast, Mellow and Super Duper Vanilla 1.3.9.h and 1.3.9.h2
are live and smoke-tested for 0.19.1.

### Going live

The release goes live only after a one-version smoke test passes. Run the game with
`-Dluminary.patcher.testing=true` (and `-Dluminary.patcher.manifest=` pointing at the new file, if it
isn't published yet), patch the clean release, and check it in the Overworld, the Nether and the End
with a Luminary light in view, made in each one, as a light shows only in the dimension it was made in.

- Pass: set `"status": "live"` and fill in `smokeTest` (`"result": "pass"`, Luminary version,
  Minecraft version, loader, date). Rebuild, sign and publish. Players get it the next time the patcher
  checks. A live release that carries its own GLSL needs the list signed; otherwise wait for a
  Luminary build with that file in it and set `minLuminary` to that build, so an older Luminary with an
  older copy of the file doesn't use it.
- Fail: set `"status": "review"` and `"smokeTest": {"result": "fail", "notes": "..."}`. It stays in
  the file, flagged, and is never offered.
- Pulling a live release: set `"status": "withdrawn"`. A patched pack a player already made is not
  touched.

A process that adds releases on its own (a scanner of new Modrinth versions) should add them as
`testing` only, and only the smoke test result should ever change a status to `live`.

### Built into the jar

A release marked `"builtIn": true` in `packs.json` is carried by every Luminary jar, so it patches with
no online list and no saved copy. It must be `live`. Only Photon's releases are built in, and they are
their own manifests. A non-Photon release marked `builtIn` would go in `photon_patch/built_in_packs.json`
in the online list's format, read with the online list's checks, `live` releases only, labelled
"built-in", and could not carry its own text. Every built-in release counts as this jar's `PATCH_GEN`,
whatever `built_in_packs.json` says (the game logs it when that file gives another number, as it means
the file wasn't built again). Building a pack in also puts its lines in every jar, so its licence then
goes beside the patch files in `photon_patch/` and in the jar's `THIRD_PARTY_NOTICES.md`.

Every built-in release is in the online list too, with the same patch version, so the jar's own copy
is used. A pack in both keeps its releases in the list's order, with the jar's copy of each release the
list doesn't replace, both sets of `detect` markers and only the jar's `exclude` markers.

## Signing with SignPatchList

Each release can carry a detached Ed25519 signature. Luminary checks it with the public keys built into
`PatchSigning`:

| Key id | Use |
|---|---|
| `ethrocky-1` | the key the list is signed with |
| `ethrocky-backup-1` | the backup, for when the first has to be replaced |

The private keys never go in the repository, a jar or a test kit. `.gitignore` leaves out
`*.private.key` and `keys/`, and `SignPatchList` refuses a key inside any git repository.

### What a signature covers

```json
"signature": {
 "key": "ethrocky-1",
 "payload": "{\"v\":1,\"pack\":{...},\"release\":{...}}",
 "sig": "<base64, 64 bytes>"
}
```

- `payload` is a JSON text: `{"v":1,"pack":<the pack without "versions">,"release":<the release without
  "signature">}`.
- `sig` is the Ed25519 signature over the UTF-8 bytes of `luminary-patch-release/1\n` followed by
  `payload`. A `payload` holding a lone surrogate (half of a character, such as `\ud800` on its own) has
  no UTF-8 bytes, so it never checks out, and `SignPatchList` refuses to sign one.
- Luminary parses `payload` and compares it with the list's own pack and release, as values: key order
  doesn't matter, arrays must be in the same order, strings must be the same character for character,
  and numbers compare by their exact decimal value (`3` and `3.0` are the same, `3.9999999999999999` and
  `4` are not). Any change to the pack (its name, markers, anything but its other releases) or to the
  release after signing breaks it.
- `"signature"` may also be a list of up to 4 such objects, while one key replaces another. The release
  counts as signed when any one of them checks out. A signed text over 1024 KB is refused.

### What Luminary does with it

- Signed, and the signature checks out: the release is read as any other, and it may carry its own
  text (`lines`, or a shared `file` with its `sha256` in the release) whatever its status.
- A signature that doesn't check out, by a key this Luminary doesn't know, or over a copy that isn't
  the list's: only that release is left out, with the reason in the log, such as "it is signed with key
  "x", which this Luminary doesn't know", "its signature by "ethrocky-1" doesn't match" or "the signed
  copy of the release is not the list's". A bad signature never falls back to the unsigned rules.
- No signature: the rules for an unsigned release, as before signing existed.
- A Java runtime without Ed25519 (every one Minecraft runs on has it) logs that once a session, for a
  fetched list and the saved copy alike, and leaves the signed releases out.

### Signing the list

`tools/build_patch_list.py` never signs, and a rebuilt list carries no signatures, so sign after every
build:

    java tools/SignPatchList.java site/luminary/shaderpacks/v1/manifest.json <private key file> [key id]

- `<private key file>` is the PKCS#8 Ed25519 key in base64, kept outside the repository. The key id is
  `ethrocky-1` when none is given; give `ethrocky-backup-1` to sign with the backup.
- It needs only a JDK (17 or later): no build step, no Gradle.
- It copies the list to `manifest.json.bak`, signs every release in place (replacing any signature it
  had), and writes the file the way `tools/build_patch_list.py` does. Then it reads the file back and
  checks every signature against the public key of the key id, and that each signed copy is the list's
  own. It prints one line per release, `OK` or `FAIL` with the reason, and never the key.
- If any check fails, it puts the original back from `manifest.json.bak` and exits with 1.
- Either way it removes `manifest.json.bak` once the list is final, so nothing but the list is left
  beside the notices to publish. If it can't remove it, it says so: delete it before publishing.
- It checks that the private key belongs to the key id: for `ethrocky-1` and `ethrocky-backup-1` it uses
  the public keys Luminary carries, and if a `<name>.public.txt` sits beside `<name>.private.key` its
  `x509=` line must be the same key.

To try the tool without the real key, make a throwaway key pair in a folder outside the repository, as
`<name>.private.key` (PKCS#8, base64) with `<name>.public.txt` beside it holding `x509=<the public key,
X.509, base64>`, and sign a copy of the list with a key id of your own. For a key id Luminary doesn't
know, the tool checks with that `.public.txt` and says Luminary won't accept those signatures: the game
leaves every such release out, so a list signed that way is for testing the tool only.

## Testing a list locally

Java system properties for trying a list before it goes up:

| Property | Effect |
|---|---|
| `-Dluminary.patcher.manifest=<https URL or file path>` | read the list from there instead (never saved, and the saved copy is not used). Blank counts as not set. |
| `-Dluminary.patcher.testing=true` | also offer releases whose status is `testing`, and let those releases take new-file text from the list itself |
| `-Dluminary.patcher.online=false` | never download; the saved copy, if there is one, and the built-in patch only. A test list given as a file path is still read. |
| `-Dluminary.requests.endpoint=<URL>` | send pack requests there instead of ethrocky.net |

To test a newly built list with nothing going online:

    -Dluminary.patcher.manifest=C:/path/to/site/luminary/shaderpacks/v1/manifest.json
    -Dluminary.patcher.testing=true
    -Dluminary.patcher.online=false

Open the patcher. The line under the list reads "Patch list: test list from <file>. Testing releases
shown." Every release left out for anything but its status is in `latest.log` with the reason (a
`review` or `withdrawn` release, or a `testing` one with the testing property off, is simply not
offered, with no line). Patch the clean pack and check it as for going live. Leave out
`-Dluminary.patcher.testing=true` to see what players will be offered: the `live` releases only.

An unsigned list is fine for this: its `testing` releases are read, own text included, with the testing
property. To try a `live` release that carries its own text, the list must be signed with
`ethrocky-1` or `ethrocky-backup-1`; a throwaway key's signatures are left out in game.

A Windows path works in `luminary.patcher.manifest` as typed, and in quotes. Some launchers read a JVM
argument's backslash sequences as escapes, so `C:\lists\rain\manifest.json` arrives with a control
character where `\r` was; Luminary turns `\r`, `\t`, `\n`, `\b`, `\f` (and `\a`, `\v` and octal ones)
back into what was typed. If the file still can't be read, the line under the patcher's list says so
and asks for forward slashes, which every launcher passes as they are:
`-Dluminary.patcher.manifest=C:/Users/Alex/manifest.json`.

## Field reference

```json
{
 "format": 1,
 "about": "free text",
 "updated": "2026-12-09",
 "packs": [
  {
   "id": "bsl-shaders",
   "name": "BSL Shaders",
   "modrinth": "bsl-shaders",
   "page": "https://modrinth.com/shader/bsl-shaders",
   "detect": [
    {"file": "shaders/shaders.properties", "text": "#BSL Shaders Shader Properties"}
   ],
   "patchedFiles": ["shaders/lib/lighting/luminary_lights.glsl"],
   "versions": [
    {
     "id": "bsl_v10.1.8",
     "name": "BSL v10.1.8",
     "status": "live",
     "bridge": 3,
     "library": 1,
     "patchVersion": 38,
     "minLuminary": "0.19.0",
     "release": {"modrinthVersion": "Y68yiql9", "versionNumber": "10.1.8", "file": "BSL_v10.1.8.zip", "sha1": "e898..."},
     "smokeTest": {"result": "pending"},
     "covers": ["terrain", "entities", "block entities"],
     "notes": "free text",
     "requires": [{"file": "shaders/lib/lighting/forwardLighting.glsl", "text": "void GetLighting(..."}],
     "newFiles": [
      {"path": "shaders/luminary/luminary_core.glsl", "bundled": "shaders/luminary/luminary_core.glsl"}
     ],
     "hunks": [{"file": "shaders/world0/gbuffers_terrain.fsh", "find": ["..."], "replace": ["..."]}],
     "signature": {"key": "ethrocky-1", "payload": "...", "sig": "..."}
    }
   ]
  }
 ],
 "files": {}
}
```

`format`, `about` and `updated` are for people and tools; Luminary needs `packs` and reads `files`.

### Pack fields

| Field | Used by Luminary | Meaning |
|---|---|---|
| `id` | yes | unique, `[a-z0-9][a-z0-9._-]*`, up to 64. The built-in pack is `photon`. |
| `name` | yes | shown to players |
| `page` | yes | an `https://` download page, shown nowhere yet |
| `modrinth` | no | Modrinth project slug, for the site's own tools |
| `detect` | yes | `{file, text}` markers: any one found means the pack is this pack |
| `exclude` | yes | optional `{file, text}` markers: any one found means it is NOT this pack. Ignored for packs built into the jar. |
| `patchedFiles` | yes | files only a patched pack has. Every `newFiles` path is added to this automatically. |
| `versions` | yes | releases, newest first |

### Release fields

| Field | Used by Luminary | Meaning |
|---|---|---|
| `id` | yes | unique within the pack, same characters as a pack id. The same id as a built-in release (`photon_v1.4`, `photon_v1.2`) replaces the jar's copy only when the release is offered and its patch version is higher than the jar's. One that isn't offered (not `live`, or for another bridge or library) leaves the jar's copy in use, so a built-in release can't be pulled through the list. |
| `name` | yes | shown to players ("BSL v10.1.8") |
| `status` | yes | `live`, `testing`, `review` or `withdrawn` (see [Live and testing](#live-and-testing)) |
| `bridge` | yes | the Luminary GLSL interface the patch was written for. This Luminary is `3`. |
| `library` | yes | the lowest shader library level the release calls; missing reads as 1 |
| `patchVersion` | yes | the patch version the release was made at; `generation` in older lists |
| `minLuminary` | yes | optional: left out on older Luminary versions |
| `release` | no | which download the patch was made from: Modrinth version id, version number, file name, SHA-1 |
| `smokeTest` | no | `{"result": "pending" \| "pass" \| "fail", ...}` plus whatever the test records (Luminary version, Minecraft, loader, date, notes) |
| `covers`, `notes` | no | what the patch lights, for people |
| `requires` | yes | `{file, text}` lines that must be in the pack, word for word, outside the hunks |
| `newFiles` | yes | files the patch adds (see [New files](#new-files-the-bundled-library-or-glsl-in-the-list)) |
| `hunks` | yes | `{file, find, replace}` (see [Hunks](#hunks-find-replace-and-unique-anchors)) |
| `signature` | yes | optional: one signature object, or a list of up to 4 (see [Signing](#signing-with-signpatchlist)) |

### What Luminary refuses

- Paths that don't start with `shaders/`, contain `..`, `.`, empty parts, backslashes, `:` or any
  character outside `A-Z a-z 0-9 _ . / -`, or are over 200 characters.
- Hunks on anything but `.glsl .fsh .vsh .gsh .csh .tcs .tes .properties .lang`; new files that are
  not `.glsl .fsh .vsh .gsh .csh .tcs .tes`.
- New files the jar doesn't carry, and new-file text from the list itself in anything but a release
  whose signature checks out or a `testing` release read with the testing property.
- New-file text that declares Luminary's light or post buffer at a binding other than 4 or 5, or
  declares one without this build's `LUMINARY_PATCH_GEN`.
- A release whose signature doesn't check out, a library above the jar's, another bridge, or a library
  or bridge that isn't a whole number.
- More than 64 packs, 64 releases a pack, 400 hunks or 128 required lines or new files a release, a
  file over 512 KB or 20,000 lines, a signed text over 1024 KB, a list over 4 MB.
- Every write is also checked to land inside the pack being built.

## Pack requests

Players can ask for a pack Luminary can't patch yet, from the bottom of the patcher window or with:

    /luminarypack request "<pack name>" [version] [note...]

The command runs on the client, so any player can use it. Quote a name with spaces; use `""` or
`-` for an unknown version (the window also takes `-` or `?`). It has its own root
because a client command under `/luminary` would stop the server's `/luminary` commands from
reaching the server.

Each request becomes an issue on https://ethrocky.net/issues through the site's own issue API:

    POST https://ethrocky.net/api/issues
    Content-Type: application/json

    {"title": "Shader pack request: BSL Shaders | Version: v10.1.8 | Note: none",
     "body": "<markdown, below>", "project": "Luminary", "labels": ["shader-pack-request"],
     "author": "anonymous"}

- `title` (200 characters at most), `body` (50,000 at most) and `project`, exactly `Luminary`, are
  required. `labels` and `author` are optional; `author` is `anonymous`, as on the site's own form.
- The label is `shader-pack-request`. The site strips a label it doesn't have, so requests are still
  filed before that label exists.
- `website` is never sent. It is the form's spam trap: an issue with it filled in looks filed but is
  dropped.
- The title is always `Shader pack request: <pack> | Version: <version or "not given"> | Note: <note
  or "none">`, all three always there. A `|` typed in a field shows as `/` in the title. The pack
  name may take 80 units of the 200 and the version 40 (an emoji counts as two), so the note always
  has room; anything too long for its share is cut short in the title with `...`. The body always has
  all of it.
- Every field is one line of text: control characters and line breaks become spaces, the invisible
  characters that do harm (zero-width space, byte order mark, text direction marks and overrides,
  soft hyphen) are dropped, and any run of spaces, wide spaces included, becomes one. The joiners
  Persian writing and emoji sequences need are kept. A pack name with nothing visible left (only
  spaces, marks, or filler characters such as the Hangul filler) is refused.
- Redirects are not followed: following one would turn the POST into a GET. A 3xx answer counts as
  not filed.

The body has a readable list (pack, version, note, Luminary and Minecraft versions, then the pack
file and SHA-1 and what the patcher found when sent from the window) and then the same data for a
program to read, after a marker comment:

````
<!-- luminary-shaderpack-request -->
```json
{
  "type": "luminary-shaderpack-request",
  "format": 1,
  "pack": "BSL Shaders",
  "version": "v10.1.8",
  "note": "",
  "packId": "bsl-shaders",
  "file": "BSL_v10.1.8.zip",
  "sha1": "e89818c8827d0131c102fb480c3c3446624db0df",
  "patcher": "BSL Shaders: this release can't be patched yet. ...",
  "luminary": "0.19.0",
  "minecraft": "1.21.1",
  "loader": "Fabric",
  "bridge": 3,
  "from": "patcher"
}
```
````

- `packId` is set when the pack is in the patch list: the selected pack in the window, or a typed
  name that matches a pack's name or id, from the window or the command. `file`, `sha1` and
  `patcher` are only set from the window, for the selected pack, while the pack name field still
  holds the name the window filled in for it. A backquote in any value travels as its JSON unicode
  escape, so it can't close the code fence.
- The SHA-1 is the zip's, so the exact release can be found with
  `https://api.modrinth.com/v2/version_file/<sha1>?algorithm=sha1`.
- A request is only a request. The mod never writes a patch from one, and a request is never
  approval to add a pack.
- Limits in the mod: pack name 80 characters, version 40, note 500; one request a minute; the same
  pack and version once a session.
- The site takes 5 issues an hour from one connection (IP) and answers HTTP 429 past that. Within a
  game session the mod keeps to 5 an hour itself; other players on the same connection, or a restart,
  can still reach the site's limit, and then the 429 is handled the same way. After a 429 it says
  "Too many requests from your connection for now (the site takes 5 an hour). Please try again
  later." and waits before sending again: as long as a `Retry-After` header says in seconds (an hour
  at most), or 15 minutes otherwise.
- A request that surely wasn't filed doesn't count and can be sent again: no connection to the site,
  a 429, or any other 3xx or 4xx. That one says "The site didn't take the request (HTTP <code>): <what
  the site said>.", with the site's reason taken from `error`, `message`, `detail` or `errors` in a
  JSON answer, or from a plain text answer, made one line and cut to 160 characters. An HTML page or
  an answer with no reason gives just "(HTTP <code>).".
- A request whose answer was lost after it went out may have been filed: no answer within 20 seconds
  (30 for the whole answer), a dropped connection, or a 5xx. It still counts towards the 5 an hour
  and the one-a-minute wait, and the player is asked to look at https://ethrocky.net/issues before
  sending it again. After that minute the same pack can be sent again.
