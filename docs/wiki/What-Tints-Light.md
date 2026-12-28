# What tints light

A Luminary light that casts block shadows (shadow mode `blocks` or `both`) is dimmed, and coloured, by the
see-through blocks it shines through. This needs shaders: Iris and a pack whose patch reads Luminary's
shadow maps, which is Photon, and Complementary, BSL, Super Duper Vanilla, Solas, Bliss, MakeUp and Mellow
from the online patch list. With shaders off, nothing tints the light.

## How much light glass lets through

Each texel of a glass block's texture lets through the share of the light its alpha leaves: 1 minus alpha.
A texel that is fully clear (alpha 0) lets all of it through, and one at 90% alpha lets a tenth through.
From Shadow Quality Fancy up, that share is coloured by the texel's own colour, so red glass passes red light.
On Fast, glass casts a plain shadow: the same share, with no colour. Off casts no shadows at all.

There is no floor and no minimum. Glass works on the light's energy before its brightness is shaped, so a light
through glass looks exactly like the same light without glass at a lower brightness: brightness 10.0 through a
pane that lets 10% through looks like an unglassed light at 1.0, and 1.0 through it looks like 0.1. A dark pane
gives a dark shadow; turn the light up to see past it.

Glass Tint sets how strongly glass acts: the light's own (0.01 to 3) times the Global tab's (0 to 3). At 1,
the default for both, the share is used as it is. Above 1 glass acts more strongly, below 1 less, and with the
Global value at 0 glass lets everything through.

A light inside a glass block, such as a stained glass lamp, is coloured once by that block, where its light
leaves it. A light touching one of a glass block's faces counts as inside that block.

Where glass blocks touch, each face that faces the light counts once:

- **Touching blocks of the same glass count once,** like one thick pane. Different glass touching, such as red
  against blue, or blue glass against a blue pane, counts both.
- **Panes stacked on top of each other** keep the thin tops and bottoms between them where the pane's texture
  has a border along that edge, as vanilla panes do, so those throw a faint line across the light. A border of
  any thickness counts: the edge is compared with the middle of the texture. Where the texture has no border
  there, such as a borderless pack's panes, the line goes.
- **Connected Glass** joins its textures across neighbouring blocks. From 1.21.5 up, Luminary reads each glass
  block as the world draws it, with its neighbours known, so the light passes through the joined textures you
  see, and a wall of Connected Glass panes loses the line between rows like other borderless panes, 26.x
  included. Before 1.21.5 the block is read the same way, through the game's own block renderer.
- **A line at each row of a pane wall, on the glass itself, is not a shadow.** Looking through a wall of stacked
  panes at a lit floor behind it, you see a thin line at each row: the game draws the tops of stacked panes,
  under any light, not only Luminary's, and with shaders off. Luminary's shadow doesn't add to it, and changing
  Glass Tint or turning the light's shadows off leaves it as it is. Connected Glass leaves those tops out, so
  its walls show none.

## Other blocks

- **Stained glass, tinted glass, ice, slime and honey** all follow the rule above. Glass recoloured by a
  resource pack tints with the pack's colours, pattern included.
- **Clear glass** lets all the light through its clear parts. Its frame and streaks are cutout, so from Fancy up
  they cast a shape like other cutout blocks; on Fast clear glass casts nothing. In Photon's light volume
  it passes its texture's share, see below.
- **Modded see-through coloured blocks tint too.** Connected Glass was tested on 26.3, 1.21.1 and 1.21.8, with
  its connected textures on. On NeoForge before 26.1 it gives a shape only, with no colour: there a modded block
  only tints if it tells the game it is see-through the vanilla way, not only in its model file, and is
  otherwise treated as a cutout block.
- **Cutout blocks give a shape only.** Leaves, fences, iron bars and the like let the light through their gaps
  and block it elsewhere, without colouring it. This needs Shadow Quality Fancy or higher; Fast shadows full
  blocks and glass only.
- **Blocks coloured in code may not tint.** The shadow uses a block's texture as it is, so a block the game
  colours as it draws it, rather than in its texture, can throw a grey or white shadow instead.

## Photon's light volume

With Photon's Colored Lights on, or its Luminary Light Volume option on (the default, for when Colored Lights
is off), part of every light spreads through Photon's light volume, and glass colours that part by the same
rule as above, a texture at a time. Luminary works out each glass texture's share, every texel's share
averaged, and the volume passes that much on through the glass's block. Through vanilla clear glass that is
about three quarters of the light, through white stained glass about half, through red stained glass about a
third of the red and a tenth of the green and blue, and through tinted glass under a tenth. Stained glass,
tinted glass, clear glass, panes, ice, slime, honey and a resource pack's glass all follow it, and nothing
clamps it, so the same share gets through at brightness 10.0 as at 1.0.

The volume works in whole blocks and holds one value for each, so:

- a pattern inside a texture, such as clear glass's frame, is spread over the block there. The shadows still
  throw the pattern.
- where a block's faces have different textures, as honey's top and sides do, its sides count.
- a pane fills its block, so what sits inside the pane's block (the floor just in front of it, a sill, the wall
  it joins, the pane itself) takes some of the pane's colour on both sides. Panes keep no minimum there either:
  a dark pane darkens that part of the light as much as its texture says.
- glass touching the same glass counts once, as in the shadows, however thick the run is; different glass
  touching counts both.
- glass two or more deep under a carpet or a snow layer, round glowstone or behind wool colours the light
  that comes in through that block a block further in than usual. The game draws nothing in that first
  layer, as the block hides one side and the glass round it the rest, so that light is coloured where it
  leaves the layer, and a little more of it gets through: what is behind the glass looks a tenth to a
  sixth brighter than with the block taken away.

Global Glass Tint acts on the volume's glass as on the shadows. A light's own Glass Tint and Fast glass don't
act there, as the volume holds every light's share together; they act only on what a light casting block
shadows puts in through its maps. The volume needs no shadows, but with shadow mode `none`, the default, the
tint it gives is faint and only near the glass. For a clear tint set the light's shadows to `blocks` or
`both`. A light casting block shadows puts into the volume only what its glass lets through, by the same
share as on surfaces, and from there the volume carries it on by each glass's share. With Soft Block Dimming
on, a light puts its light in at its own block instead, and the volume carries all of it. A light inside
glass, such as one at the middle of a solid glass cube or of a single glass block, is coloured once by that
glass where its light leaves it. A light snapped onto a face of glass, or beside a pane in the pane's block,
with Soft Block Dimming puts its light in on its own side, so it isn't coloured there, and it is coloured on
the far side. With no air on its own side, as with a stone slab in front, it is coloured on both sides,
unless it is within 5/64 of a pane's top or bottom with air there, where it goes into that air, or within
9/64 of a pane's top, with air or another pane above the pane's block (not a lintel) and a block that isn't
glass in front with air above that block, where it goes into the air above that block. A light in a block
under a pane that light doesn't pass (stone or soul sand, say, not glass, leaves or wool), within 9/64 of
that block's top, does the same, also where there is air nearer the other
way, beyond the pane at a floor's edge or under a floor one block thick, as long as the block in front is
nearer still. So a light made at your feet while you stand on soul sand or mud against a pane railing,
whether the railing stands on the soul sand or the soul sand is beside it, goes in where you stand and is
coloured only beyond the railing, as on normal ground. A light inside slime or honey is coloured once,
where its light leaves the block, wherever it is in the block, like a light inside a single glass block.
Only within a sixteenth of a side, or 5/64 of the top or bottom, with air beyond it does it put its light
into that air, as a light snapped onto glass does.
Photon's own block lights, such as torches, are carried through glass the same way while Colored Lights is
on.

Luminary measures the textures from the block atlas when a patched Photon first asks, a little each frame,
and again after a resource pack change. Until then the volume uses Photon's own glass colours.

## Beams with both options off

With Colored Lights and Luminary Light Volume both off there is no light volume, but lights still glow in the
air and light the fog in beams. The beams take the light's shadows, the colour of the glass they pass through,
by the per-texel rule above, and a projector's picture, as the light does on surfaces; shadows and glass need
the light's shadows on there too. They don't spread round corners.

A projector's beam keeps its whole light, with its picture in it, in every mode. With both options off,
or with the light volume's fog off, it is as strong as the same light's beam without a gobo, times the
picture. With the light volume on, the beams in the air come from the light volume, which blocks and glass
stop, and from Luminary's own glow in the air, which they don't. A projector puts nothing into the light
volume, since the volume would light the ground round it with a plain glow, so its beam there is that glow
alone with the picture in it, a little dimmer than a plain light's beam: when the light casts shadows, a
block in the beam shadows the ground below, but not the beam in the air. As its light on surfaces does,
the beam stops at the picture's frame: there is none behind the projector, and none past the frame's edge
when the cone is set wider than about 89 degrees. With Complementary, BSL, Super Duper Vanilla, Solas,
Bliss, MakeUp and Mellow a projector has a dimmer shaft with its picture in it.

## How many lights cast shadows

Only so many lights cast shadows at once. Point lights have 2 shadow slots at Fast, 4 at Fancy, 8 at Ultra
and 16 at Extreme; directional and area lights have 4, 12, 24 and 48. The projector showing its picture and
the light selected in the editor (while the editor or the wireframes are up) come first, then the lights
nearest to you. A light past the slots casts no shadow and so no coloured shadow; the editor's Shadow tab says
when the slots are full. A light that goes dark for a moment, as a blinking or flickering light does, keeps its
slot for up to a second, casting nothing while it is dark.

The shadow maps take video memory only for the lights casting now, within a budget for each quality: Fast 16,
Fancy 128, Ultra 512 and Extreme 1024 MiB. With more lights casting than fit at full size, the maps are drawn
smaller, never below 256 pixels. The Shadow tab shows its slot line only while the slots are full; when it
does, the line's hover text also says whether the maps are drawn smaller. A light's map is drawn again only
when the light, the blocks around it or the bodies near it change, so still lights cost little after their
first frame.

The block cases above were tested on Minecraft 26.3 with the earlier glass rule. The share rule is new.
