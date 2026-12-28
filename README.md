# Luminary

Scenic lighting for Minecraft builds and videos. Place lights anywhere, shape and colour them, animate
them and group them into scenes, all from an in-game editor or with commands. Lights are saved with the
world, and every player sees them.

By EthRocky. Project page: https://ethrocky.net/projects/luminary

## What it does

- Point, area and directional (spot) lights, with colour, Kelvin, brightness, radius, falloff, cone
  angles and aim.
- Shadows from blocks and entities, with stained glass colouring the light that passes through it.
- Fades, flicker, pulse and a keyframe timeline for each light.
- Scenes with stored looks, crossfades, sequences and time-of-day triggers.
- Groups with bulk colour, tint, brightness and on/off, parents and exclusive sets.
- Presets, colour palettes, gobo projectors and a gobo designer.
- Lens flare, dust motes and subsurface glow for each light, all off until you turn them on.
- Export and import of a whole setup.
- Nearly everything the editor does has a command too, so functions and command blocks can run a show.
- Wireframes you can show on your own screen, and a move, turn and size gizmo for operators.

## Supported versions

| Minecraft | Fabric | NeoForge |
|---|---|---|
| 1.21 to 1.21.8 | yes | yes |
| 1.21.10, 1.21.11 | yes | yes |
| 26.1.2, 26.2, 26.3, 26.4, 26.4.1 | yes | yes |

Fabric needs Fabric API. Every version needs Pane 0.5.3+, the GUI library the editor is drawn with
(https://ethrocky.net/projects/pane/wiki).

## Install

1. Install Fabric (with Fabric API) or NeoForge for your Minecraft version.
2. Put the Luminary jar and the Pane 0.5.3+ jar for the same version and loader in your `mods` folder.
3. For lights in the world, add Sodium and Iris, and a shader pack Luminary can patch. Luminary carries
   the patches for Photon v1.2 and v1.4 itself, and gets those for other packs from its online list.
   The Shader Pack Patcher in the game shows every pack it supports.
4. Put the shader pack zip in your `shaderpacks` folder. In a world, open the editor (I, or U from
   1.21.11 on), go to the Global tab, press Patch Shader Pack..., pick your pack in the list and press
   Patch. Luminary makes a "<pack> + Luminary" copy next to your download, leaves the download as it was,
   and switches Iris to the copy.
5. Lights tab, + Add.

Without Sodium and Iris, Luminary still runs: the editor, commands, wireframes and saves all work, but
no light reaches the world. On a server, the server and every player who should see the lights need
Luminary versions that work together, such as 0.19.0 and 0.19.1.

## Commands

`/luminary help` lists every command, and `/luminary help <command>` lists every form of one. You need
to be an operator, or have cheats on in single player, to use any of them. A few examples:

```
/luminary light create lamp1
/luminary light setcolor lamp1 1 0.75 0.35
/luminary light setgroup lamp1 stage
/luminary light cleargroup lamp1
/luminary scene create evening
/luminary scene addlight evening lamp1
/luminary scene activate evening
/luminary group toggle stage
/luminary export mysetup
```

Every command, with what it returns, is in [docs/COMMANDS.md](docs/COMMANDS.md). A command list for
Spyglass and other editors is in [docs/spyglass](docs/spyglass). The shader pack patch list format is in
[docs/SHADERPACK-MANIFEST.md](docs/SHADERPACK-MANIFEST.md), and
[docs/wiki/What-Tints-Light.md](docs/wiki/What-Tints-Light.md) says how glass and other blocks tint light.

## Known limits

- Lights cast shadows with a patched Photon, Complementary, BSL, Super Duper Vanilla, Solas, Bliss, MakeUp
  or Mellow. Without shaders there are none.
- A light's shadows take colour from stained glass at Shadow Quality Fancy or higher (Fancy is the
  default), with the light's shadows on (Blocks or Both).
- Only so many lights cast shadows at once. Point lights have 2 shadow slots at Fast, 4 at Fancy, 8 at Ultra
  and 16 at Extreme, and directional and area lights have 4, 12, 24 and 48.
  The projector showing its picture and the light selected in the editor, while the editor or the
  wireframes are up, come first, then the lights nearest to you.
- Lights belong to a dimension: each one shows, casts shadows and draws its flare and dust only in
  the dimension it is placed in. Lights saved before 0.19.0 are in the Overworld.
- On 26.2 and newer with Graphics API set to Vulkan, lights and shadows are off. Set it to Default and
  restart the game.
- A shader pack patched by a Luminary with another patch version shows no Luminary lights until it is
  patched again. 0.19.0 has version 37 and 0.19.1 has 38. The pack you have on is patched again by itself
  when its download is beside it in the shaderpacks folder.

The full list is at the end of [CHANGELOG.md](CHANGELOG.md).

## Building

You need JDK 21. The 26.x versions build with Java 25, which Gradle downloads by itself when it isn't
installed. The build uses Gradle with Stonecutter, and makes a jar for every Minecraft version and loader
from one source tree.

```
./gradlew build                          # every version and loader
./gradlew :1.21.1-fabric:build           # one target
./gradlew gametest gametestSummary --continue   # the game tests, on a test server with no window
```

Jars end up in `versions/<version>-<loader>/build/libs/`. Minecraft 26.1.2 is the `26.1` version there
(`versions/26.1-fabric`, `./gradlew :26.1-fabric:build`).

- **Pane.** Luminary builds against the Pane 0.5.3+ jar for each target. `stonecutter.properties.toml`
  gives its path for each version in `deps.pane_jar`, by default a Pane build in a folder named
  `Pane-Multiloader` next to this one. Download the Pane jars from Pane's page instead and point
  `deps.pane_jar` at them if you don't build Pane yourself.
- **Iris and Sodium.** On Fabric they are compile-only dependencies from Modrinth Maven
  (https://api.modrinth.com/maven, `maven.modrinth:iris` and `maven.modrinth:sodium`) at the versions
  `stonecutter.properties.toml` pins for each target, and Fabric dev runs (`runClient`) get them too,
  with Iris's own libraries from Maven Central. NeoForge builds compile against Iris only and use no
  Sodium, so NeoForge dev runs start without shaders. Nothing needs downloading by hand.
- **Shader pack patches.** The patches for packs other than Photon are made from `shaderpacks/` with the
  scripts in `tools/`. See [docs/SHADERPACK-MANIFEST.md](docs/SHADERPACK-MANIFEST.md).

## Licence

Luminary is under the MIT licence; see [LICENSE](LICENSE). It ships no shader pack: the patcher makes a
patched copy of the pack you downloaded and leaves your download as it was. Credits for Photon, the other
shader packs its patch files quote and IRL-editor are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md),
with the full LGPL v3 and GPL v3 texts beside it.

## Links

- Project page: https://ethrocky.net/projects/luminary
- Report a problem: https://ethrocky.net/issues
- Pane: https://ethrocky.net/projects/pane/wiki
