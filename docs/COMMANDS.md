# Luminary commands

This page lists every command in Luminary 0.19.1, on Fabric and NeoForge, Minecraft 1.21 to 26.4.1.
Everything the editor can change on the server can also be done with a command, so a datapack
function, a command block or the server console can run a whole light show. The editor's own windows and per-player view
settings have commands too: they change one player's screen and are run as that player.

## The basics

**Who can run them.** Every `/luminary` command needs operator permission level 2 (the game's
"gamemaster" permission from 1.21.11 on), the same as the editor. Functions and command blocks
have it. `/luminarypack` is the exception: it runs on the player's own game and needs no
permission (see its section).

**Where they run.** Every `/luminary` command runs on the server. The commands under "A player's
screen" also run on the server, and change the screen of the player who runs them, so a function
names the player with `execute as <player> run luminary ...`.

**Reading the tables.** The Command column leaves out the leading `/luminary`; the examples show
it. `<value>` must be given and `[value]` can be left out. `<light>` is a light's name. Each section
says once who can run its commands and where they run; a row repeats it only where it differs.
`/luminary help` prints one line for each subcommand, and `/luminary help <command>` prints every
form of one, both from the running server.

**Light names** are single words of 1 to 64 characters: the letters A to Z and a to z, digits and
the characters `_`, `-`, `.` and `+`. Any other character, an accented letter included, is refused
by the game before the command runs, with its own error about the argument. `light create`,
`light rename` and `projector create` refuse a name longer than 64 characters and say why. When the
name `light copy` makes for a copy would break the rule, the copy gets the next free `lightN` name
instead.
A light is found by name with upper and lower case treated alike, so no two lights have names that
differ only in case. A rename that only changes the case of a light's own name works. Group names
follow the same rule, checked by `light setgroup`, `group rename` and `group setparent`, and so do
scene names, checked by `scene create`, `scene rename` and `scene copy` with a new name. A group can't
be named `none`, in any case, or `-`: those words take a light out of its group, in commands and in
the editor's Group and Bulk group boxes. A light or group setting an earlier build saved under one of
them loads without it, and an exclusive set left with no groups by that is removed. The editor's Name and Group fields keep the same rules. A light or group name from an older save that breaks the rule, such as
one with a space, still works: put it in double quotes, as in `/luminary light info "Stage Left"`.
Quotes work on any light, group or scene name, so `"L01"` and `L01` are the same light. Pressing Tab
suggests the names that exist, in quotes where a name needs them.

**Colours.** An argument shown as `<colour>` takes `#FF8800`, `FF8800`, `255 136 0` (any number
above 1 means the 0 to 255 scale) or `1.0 0.53 0.0`. A few commands take three separate numbers
`<r> <g> <b>` instead; their rows give the range.

**Coordinates** written `<x> <y> <z>` (or `<ox> <oy> <oz>`, `<dx> <dy> <dz>`) are plain numbers:
`~` and `^` don't work there. `light create`, `projector create` and `light setposition <light> here`
use the place the command runs, so `execute positioned` gives them `~` and `^`, and
`projector edit <light> aim <x y z>` takes `~` and `^`.

**Dimensions.** A light belongs to one dimension and shows, casts shadows and draws its flare and
dust only there; players elsewhere don't get it at all. `light create` and `projector create` put
it in the dimension the command runs in: a player's own, the overworld from the console, or the one
`/execute in` names. `light copy` keeps the source's. `light setdimension` moves a light to
another dimension at the same x, y and z, and `light setposition <light> here` moves it to the place
and dimension the command runs in. A light attached to an entity goes wherever the entity
goes. Lights saved before lights had a dimension, and imports and scene templates that name none,
are in the overworld. Groups, scenes and links work across dimensions: `group toggle` reaches the
group's lights in every dimension, and a scene's look never moves a light to another dimension.
Where a dimension is shown it is `overworld`, `the_nether`, `the_end`, or the full id of any other
one; `light info` gives the full id. A light in a dimension the server doesn't have (a datapack
dimension that was removed, say) is kept and marked `(not on this server)`, and no one sees it
until `light setdimension` moves it.

**Ticks**: 20 ticks are one second.

**What a command sends back.** A change prints one line saying what it did. Like the game's own
commands, that line also goes to other operators when command feedback is on. Lists, `info`,
`help`, the clipboard exports and the screen commands reply only to whoever ran them. A command
that fails prints why and changes nothing.

A list or `info` prints each line as a chat message of its own, a header first and then one per
row. A command block keeps only the last message it was sent, so its output shows the last line;
the count is still the return value, which `execute store result` stores. Over RCON the lines come
back as one reply with line breaks between them.

**Returns.** The Returns column is the number the command gives back, which is what
`execute store result` stores. Most changes return 1, and 0 when they are refused: no such light,
a locked light, or a word or value the command checks itself and does not accept, such as an
unknown colour, mode or ease.

A number outside the range a row gives is not a refusal. The game rejects the line before the
command runs, for example `light setradius lamp1 300` or a `ticks` of 0 where ticks start at 1. The
command does nothing and returns nothing, so `execute store` stores nothing. In a datapack
function such a line stops the whole function from loading.

List commands return how many things they listed, and 0 when there is nothing to list. `light tp`
returns how many entities it moved. The bulk group and scene commands differ:

- `group toggle`, `group off`, `group setbrightness`, `group setcolor`,
  `group setkelvin`, `scene activate`, `scene deactivate` (with or without ticks), `scene crossfade`
  and `scene sequence next` and `prev` return 1, even when every light they reach is locked.
  `group on` returns 0 when the group has no light it can switch on, every one locked included.
- The group and scene `fadein`, `fadeout`, `flicker`, `pulse` and `animstop` return how many
  unlocked lights the group or scene has, whether each one changed or not. A group fade out on
  lights that are already dark still counts them.

Each row says exactly.

**Synced and saved.** Unless a command says otherwise:

- every player sees the change straight away, and
- it is saved with the world, in `world/luminary/`. Lights are saved when they are persistent. A
  new light is persistent. `/luminary light setpersistent <light> false`, the editor's Persistent
  box or the API turns that off. `light copy` and `light copyprops` take it from the source light,
  and a light read by `/luminary import` or `light importlight` keeps what the file says.

### Locked lights

Lock keeps a light as it is, from the editor, the gizmo, commands and the API alike. The rules for
commands:

- A command that would change a locked light changes nothing, says
  `'<light>' is locked, so nothing was changed. Unlock it with /luminary light unlock <light>.`
  and returns 0. That covers every `/luminary light ...` command that changes the light, its
  timeline, `link` and `unlink`, `light copyprops` onto a locked target, `light syncpartner` onto a
  locked partner, `/luminary projector edit`, `/luminary palette apply` and
  `/luminary gobodesigner save` with a light named. `/luminary preset apply` refuses it too, in its
  own words. Linking or unlinking is also refused when a light whose link it would clear, such as
  the current partner, is locked.
- These still work on a locked light: `lock` and `unlock`, `setnotes`, `addnote` and `clearnotes`, `settag` and
  `cleartag`, `info`, `list`, `copy` (the copy is not locked), `delete`, `remove` and `projector remove`, `tp`, `solo` and
  `unsolo`, the exports, `preset save`, and `syncpartner` from a locked light to an unlocked
  partner. So do `/luminary scene addlight`, `removelight` and `capture`, which change the scene,
  `/luminary plight`, which changes what some players see rather than the light, and the screen
  commands other than `gobodesigner save` with a light named.
- A command that changes many lights at once leaves locked lights as they are: every group change
  (toggle, on, off, brightness, colour, kelvin, fades, flicker, pulse, stop), every scene change (activate,
  deactivate, crossfade, sequence steps, fades, flicker, pulse, stop), and `/luminary import` and
  `light importlight` for a locked light whose id is in the file. Locked lights also don't count
  when a group toggle decides between on and off.
- `/luminary scene blend` and `/luminary group settint` change no light. They are multipliers that
  every player's game puts on the lights as it draws them, brightness for a blend and colour for a
  tint, and they apply to locked lights in the scene or group too.
- `/luminary group rename` renames the group on every member, locked or not, since it only changes
  the label. `/luminary group delete` takes the label off every member, locked or not, for the same
  reason.
- An edit to a linked light in the editor is not copied onto its partner while the partner is
  locked.

**Locked lights in a function.** A refusal never stops a function: it carries on with its next
line. To find out whether a command changed anything, store what it returns:

```mcfunction
scoreboard objectives add luminary dummy
execute store result score #lamp1 luminary run luminary light setbrightness lamp1 1
execute if score #lamp1 luminary matches 0 run say lamp1 is locked or missing
```

`execute store result score <holder> <objective> run luminary light setbrightness <light> 1`
stores 1 if the light changed and 0 if it was locked or missing.

A bulk scene or group command goes ahead on the other lights and ends its reply with the locked
lights it left alone: `1 locked light was left as it is: lamp1.` or
`3 locked lights were left as they are: lamp1, lamp2, lamp3.` Up to five names are given, then
`and N more`. `/luminary import` and `light importlight` say instead how many locked lights were
already there and were kept.

### Brightness at or below 0

Brightness is any number. Below 0 a light is an absorber: it takes light away. That holds
everywhere a brightness is set: `light setbrightness`, `light fadeto`, `light animate brightness`,
`group setbrightness` and `preset apply`.

An absorber darkens every surface inside its radius, whatever lights it: the sun and moon, the sky,
torches, glowing blocks, Ambient Override and other Luminary lights. It needs no other light near it.
At -1 a surface at its centre keeps a quarter of its sun and sky light, at -2 about a thirtieth, and at
-4 next to nothing. Ambient Override and other Luminary lights go sooner: at -1 it takes all of one at 1.
The effect fades out towards the edge of the radius. The light's surface multiplier
(`light setsurfacemul`) scales it, and its colour picks what it takes: a red absorber takes red and
leaves green and blue. This needs a patched Photon, Complementary, BSL, Super Duper Vanilla, Solas,
Bliss, MakeUp or Mellow.

Flames and other particles go dark with the surfaces around them, and so do end portals. The sky itself,
clouds, rain and snow aren't touched, and neither is the shimmer on enchanted items, except on 26.3 and
newer with the packs that draw it themselves.
Lightning goes dark only with Photon and Mellow, and beacon beams and a spider's glowing eyes only with
Photon. Distant Horizons terrain, water and glass go dark only with Photon and Bliss, and Voxy's only
with Photon. With MakeUp, absorbers do nothing while your head is in lava or powder snow. With Bliss and MakeUp,
what they don't reach gets brighter when they darken much of the screen, as those packs set their
exposure from the view.

An absorber also dims the glow and beams of other Luminary lights in the air around it, by its own fog
multiplier (`light setfogmul`); 0 leaves them alone. A pack's own fog isn't touched, with these
exceptions. The fog in Bliss is dimmed the same way, and so is MakeUp's in front of a surface the absorber
darkens, as their auto exposure would make it glow. So are Complementary's light shafts, coloured
light fog and Nether storm. In Photon, the haze
its light volume lights up, from torches and lava too, goes darker by the surface multiplier instead.

- `light setbrightness`, `group setbrightness`, `preset apply` and the editor's Brightness set the
  light's base level (see Base settings below). A flicker, pulse or timeline keeps playing on top.
- Setting exactly 0 parks a running flicker, pulse or timeline, as a group toggle off does, and the
  light goes dark. Setting any other level brings back whatever is parked, whether that was done by
  a brightness of 0, a group toggle off, a scene deactivate or a fade out: a flicker or pulse around
  the new level (below 0 around the absorber's level), a timeline from where it stopped. The light
  keeps its waveform, phase and ease throughout. A flicker or pulse started since the park keeps
  running and the parked one stays parked; a timeline played since plays on. A level set here is a
  parked timeline's own level from then on, the one stopping it goes back to. A timeline parked at
  0 keeps the own level it had, as one a group toggle parks does, and a group toggle on or a fade
  back up brings it back with that level.
- Setting a level other than 0 keeps a running flicker or pulse: it carries on around the new
  level, with its own amplitude, period, waveform and phase. Below 0 it swings around the
  absorber's level and never goes above 0, so an absorber never flashes light; above 0 it never goes
  below 0.
- Those set the level at once, so a fade in flight on the light stops and the new level holds. A
  flicker or pulse that the fade was carrying comes back around the new level, or stays parked at 0.
  `light copyprops` and `light syncpartner` also stop a fade in flight on the light they change.
- Fading to exactly 0 (`light fadeto`, `light animate brightness`) ends a running flicker or pulse,
  and also one that a fade in flight was carrying. Fading to any other level keeps it: it waits
  during the fade and starts again around the new level when the fade lands.
- There is no lower limit: -1000 is accepted as it is.
- `group setbrightness <group> 0` also remembers the level of each light that was lit. A group
  toggle back on brings each light back to that level, with its animation. Any other value is
  stored as the level a group toggle on brings each light back to, until a toggle off stores a
  newer one.

### Base settings

A light's base settings are the brightness and colour it is set to. A flicker, pulse, fade or
timeline changes what the light shows from tick to tick, but not its base settings.

- The editor's Core tab shows and edits the base brightness and colour, and the animation keeps
  playing on top. A value being dragged or typed is never overwritten while the edit is going on.
- Save Preset, `preset save`, the Timeline window's `+ Key` and `light timeline addkey` store the
  base settings, never the value of the tick they ran on: a light flickering around 4 saves 4.
- `light setcolor`, `light setkelvin`, `group setcolor`, `group setkelvin`, `palette apply` and
  `preset apply` set the base colour. Where a timeline plays over a light, `light setcolor`,
  `light setkelvin`, `palette apply` and the group commands say so in the reply.
- A timeline that starts playing keeps the light's own brightness and colour. While it plays, a
  brightness or colour set by hand changes those, and the timeline's colours keep showing until it
  stops. Stopping the timeline puts the light back to its own brightness and colour: the Timeline
  window's Play/Stop or any edit there, `light animation stop`, `light timeline clear`,
  `light timeline preset` and removing its last key. A light that a group toggle or a brightness
  of 0 has parked stays dark. A timeline that plays once and reaches its end keeps its last frame.
- `light info` shows the base a flicker or pulse swings around and, while a timeline plays, the
  light's own brightness and colour.

### Linked lights

Commands change only the light they name. In the editor, an edit on a linked light is copied to its
partner. For commands, `/luminary light syncpartner <light>` makes that copy afterwards. An edit
outside the editor's Anim tab and `syncpartner` copy the same settings:

- the colour;
- the brightness: the light's steady level, never a value from the middle of a flicker, pulse or
  fade. That is the base of a running flicker or pulse, or where a fade in flight is going (for a
  fade to dark, the level it started from). It is set on the partner as `light setbrightness` sets
  it, so a fade the partner has in flight stops. A fade itself is never copied;
- radius, hardness, falloff method, exponent and seed spread;
- the outer and inner cone, with the inner cone kept no wider than the outer;
- the surface, fog and absolute multipliers, and Bright R/G/B;
- area size and roll;
- the flicker or pulse. The partner's own flicker or pulse, running or paused, gives way to a copy
  of the light's. The copy runs on the partner around the level when it runs on the light, or when
  a fade in flight on the light carries it to a level above 0. One that is paused on the light, for
  example by a group toggle, is paused on the partner too. With none on the light, the partner has
  none.

The partner keeps its own type, position, aim, group, name and everything else.

An edit in the editor's Anim tab (a preset, Waveform, Phase Offset or Ease) copies something else:
the mode, amplitude, period, waveform, phase, ease and base level. It copies the waveform, phase
and ease even when no flicker or pulse is running. `syncpartner` copies them only as part of a
running or paused flicker or pulse. With none on the light, the partner keeps its own waveform,
phase and ease. Off in the Anim tab runs `light animstop` on the light and on an unlocked partner.

## Lights: `/luminary light ...`

Operators, on the server. Most of these change or read one light, named in the command. A few
don't: `light list` reads every light, `light unsolo` names no light, `light importlight` reads a
file and can add many lights and scenes, and `light tp` moves entities to a light. A locked light
refuses the commands that would change it; see Locked lights above for those that still work.

"0 if refused" means: no such light, a locked light, or a word or value the command checks itself
and does not accept, such as a colour, type, mode, method, waveform, ease, gobo pattern, timeline
preset or a direction with no length. The number ranges in the rows, such as radius 0 to 256 or
ticks from 1, are checked by the game before the command runs. A number outside them is not a
refusal: the line fails, nothing is returned, and in a datapack function the whole function does
not load (see Returns above).

### Making, finding and removing lights

| Command | What it does | Returns | Example |
|---|---|---|---|
| `light list` | Every light, in every dimension, with its type, position, dimension, colour, brightness and radius, marking the persistent ones. The header counts the lights in each dimension. Changes nothing. | How many lights there are; 0 with none. | `/luminary light list` |
| `light list here` | The lights in the dimension the command runs in, as `light list` shows them. From the console that is the overworld. Changes nothing. | How many lights it listed; 0 with none. | `/luminary light list here` |
| `light list in <dimension>` | The lights in that dimension, such as `minecraft:the_nether`, as `light list` shows them. A dimension the server doesn't have is refused with the game's own error. Changes nothing. | How many lights it listed; 0 with none. | `/luminary light list in minecraft:the_nether` |
| `light list tag <key> [value]` | The lights that carry the tag, or only those where it has that value, with the tag at the end of each row and the lights in each dimension counted in the header. Key and value are matched exactly, capitals included; quote the key as for `light settag`. Changes nothing. | How many lights it listed; 0 with none. | `/luminary light list tag show act2` |
| `light info <light>` | One light in full: the start of its id, type, position, dimension (`dim=` its full id, such as `minecraft:the_nether`), colour, brightness, radius, aim, cone, group, persistence, how many scenes it is in, what is animating it, its gobo (`gobo=` a built-in pattern's name, an image's file name, or `-` for none), FX, glass tint, lock, tags (`tags=` each as `key=value`, long ones cut and at most 32 shown, or `-` for none) and notes. Changes nothing. | 1; 0 with no such light. | `/luminary light info lamp1` |
| `light info <light> all` | What `light info` prints, then a few lines with what it leaves out: inner angle, hardness, falloff method, exponent, seed spread, area size and roll; the surface, fog and absolute multipliers and Bright R/G/B; shadow mode, block range and Soft Block Dimming; camera relative, the linked light, the entity it tracks, and the entity it rides with the offset, `local` or `world`, mode and aim offsets; waveform, phase and ease; the timeline (how many keys, whether it loops, its length and whether it is playing); and the names of the scenes it is in, at most 32. An entity that is not loaded is shown by the start of its id. Changes nothing. | 1; 0 with no such light. | `/luminary light info lamp1 all` |
| `light create [name]` | A point light where the command runs, in that dimension (see Dimensions above); the reply names it. With no name it gets the next free `lightN` name, as the editor's `+ Add` does. A name already in use, with case ignored, or one that breaks the rule under Light names is refused. | 1; 0 if the name is taken or longer than 64 characters. | `/luminary light create lamp1` |
| `light delete <light>` | Deletes the light, named by its name or, when no light has that name, its id. Works on a locked light. When it is the light soloed with `light solo`, the solo ends for every player. `light restore` brings it back until the server stops. | 1; 0 with no such light. | `/luminary light delete lamp1` |
| `light remove <light>` | The same command as `light delete` under another word: the light named by its name or id, with the same suggestions and reply. `light restore` brings it back. | 1; 0 with no such light. | `/luminary light remove lamp1` |
| `light restore <light>` | Brings back a light deleted since the server started, named by its name or its id, with the same id and everything it had: settings, group, tags, notes, lock, timeline (playing again if it was), scenes that still exist, and the entity it tracked or rode. Its link comes back when the partner is there, has no other link and is not locked. When another light has its name now, it gets a copy name and the reply says so. The server keeps the 64 lights deleted last, newest first, in memory only. The editor's Ctrl+Z after a delete uses it. | 1; 0 when no deleted light matches, or a light with its id exists. | `/luminary light restore lamp1` |
| `light rename <light> <newName>` | Renames the light. The new name must follow the rule under Light names. Refused when another light already has the new name, with case ignored. A rename that only changes the case, such as `lamp1` to `Lamp1`, works. | 1; 0 if refused. | `/luminary light rename lamp1 porch` |
| `light copy <light>` | A duplicate in the same place and dimension, named `name.1`, then `name.2` and so on. When that name would break the rule under Light names, for example by being longer than 64 characters, the copy gets the next free `lightN` name instead. It takes everything except the original's scenes, lock, link, tracking and attachment. A few things in motion come over still: the timeline is copied stopped at tick 0, a fade in flight is copied as stopped at the level it had reached, and a timed move, aim swing or cone change is not copied. Works on a locked light; the copy is not locked. | 1; 0 with no such light. | `/luminary light copy lamp1` |
| `light copyprops <source> <target>` | Much like the editor's Copy Props then Paste: the source's type, colour, radius, aim, cone, falloff, multipliers, Bright R/G/B, area size, roll, shadows, glass tint and FX, with its group and persistence. Unlike the editor's Paste, it also copies the camera relative setting. The brightness is the source's steady level, as `light syncpartner` copies it (see Linked lights), never a value from the middle of a flicker, pulse or fade. The source's flicker or pulse comes too, with its waveform, phase and ease, and as it is on the source: a running one runs on the target around the level, and one a toggle or a scene has paused stays paused on the target, to come back with it. The target's own flicker, pulse or fade stops first. When the camera relative setting changes, the target's position is worked out again from the eyes of the player who runs it, so the light stays where it is. Run from the console or a command block, by a player in another dimension than the target, or when it would make a light attached to an entity camera relative, the target keeps its own camera relative setting and the reply says so. The target keeps its own name, position, lock, notes, gobo, link and timeline. Refused when the target is locked, or when both names are the same light. | 1; 0 if refused. | `/luminary light copyprops lamp1 lamp2` |
| `light tp <light> [targets]` | The editor's TP button: teleports the targets (any entities), or whoever runs it, to the light. As the game's own `/tp` does, each is first taken off anything it rides, and a sleeping player leaves their bed. An entity in another dimension is taken into the light's, keeping its facing. From the console, name the targets. Refused for a camera relative light, which has no fixed place, and for a light in a dimension the server doesn't have. Works on a locked light. | How many entities were moved; 0 if refused. | `/luminary light tp lamp1 @a[distance=..8]` |
| `light export <light>` | The light as a string for `/luminary import clipboard`. How it reaches you is under Clipboard exports in "The whole world". | 1 when it was copied, shown or saved to a file; 0 with no such light, or when a file was needed and could not be written. | `/luminary light export lamp1` |
| `light export <light> <file>` | Writes the light to `world/luminary/exports/<file>.json`. `.json` on the end of the name is optional, and characters other than letters, digits, `_` and `-` become `_`. | 1; 0 with no such light, or when the file can't be written. | `/luminary light export lamp1 porch_lamp` |
| `light importlight <file>` | Reads `world/luminary/exports/<file>.json` as `/luminary import` does: its lights, and any scenes in it, are added. A locked light whose id is in the file is kept as it is. As with `import`, nothing is added when any light or scene in the file can't be read. | How many lights were added or replaced, as for `import`; 0 when the file can't be read. | `/luminary light importlight porch_lamp` |

### Core tab

| Command | What it does | Returns | Example |
|---|---|---|---|
| `light setcolor <light> <colour>` | Sets the base colour. While a timeline plays, its colours keep showing and this one shows when it is stopped; a timeline that plays once keeps its last frame at its end, so there only a stop before then shows it. The reply says so. See Base settings. | 1; 0 if refused. | `/luminary light setcolor lamp1 #FF8800` |
| `light setkelvin <light> <kelvin>` | Colour from a colour temperature, 1000 to 12000 K, as the Kelvin slider, set as `setcolor` sets a colour, with the same reply under a timeline. | 1; 0 if refused. | `/luminary light setkelvin lamp1 3200` |
| `light setbrightness <light> <value>` | Sets the base level. Any number; below 0 the light is an absorber. A fade in flight stops, so the new level holds. 0 parks a running flicker, pulse or timeline, as a group toggle does, and the reply says so; any other level brings it back, and a running flicker or pulse carries on around the new level, below 0 around the absorber's level. While a timeline plays, its levels keep showing and this one shows when it is stopped, as for `setcolor`; with a flicker or pulse running beside a timeline that plays once, it also shows at the timeline's end. The reply says so. See Brightness at or below 0. | 1; 0 if the light is locked or missing. | `/luminary light setbrightness lamp1 2.5` |
| `light setradius <light> <value>` | Radius, 0 to 256 blocks. | 1; 0 if refused. | `/luminary light setradius lamp1 12` |
| `light setglasstint <light> <value>` | 0.01 to 3: how strongly the light takes on the colour of stained glass it shines through. 1 is the glass's own colour. | 1; 0 if refused. | `/luminary light setglasstint lamp1 1.5` |
| `light settype <light> <type>` | `point`, `area` or `directional` (a spotlight). | 1; 0 if refused. | `/luminary light settype lamp1 directional` |
| `light setpersistent <light> <value>` | `true` or `false`. False means the light is not saved and is gone after a restart. | 1; 0 if refused. | `/luminary light setpersistent lamp1 false` |
| `light setgroup <light> <group>` | Puts the light in a group. The group name follows the rule under Light names. `none` (any case) or `-` takes the light out of its group, as `light cleargroup` does. | 1; 0 if refused. | `/luminary light setgroup lamp1 stage` |
| `light cleargroup <light>` | Takes the light out of its group and says which group it was in. | 1; 0 with no such light, or if refused. | `/luminary light cleargroup lamp1` |
| `light setposition <light> <x> <y> <z>` | Moves the light to the point. | 1; 0 if refused. | `/luminary light setposition lamp1 10.5 64 -3.5` |
| `light setposition <light> here` | Moves the light to where the command runs, into that dimension: a player's feet, or the place and dimension that `execute positioned`, `execute at` or `execute in` give it. With `anchored eyes positioned ^ ^ ^3` it lands three blocks in front of the player's eyes, a fixed point, while the Grab key drags a light at its own distance. A camera relative light is placed there as seen from the eyes of the player running it, and keeps that offset from each player's camera; with no player, as from the console or a command block, it is refused, as `light tp` refuses it. A light attached to an entity is refused when the place is in another dimension; in its own dimension it moves as with `<x> <y> <z>`. | 1; 0 if refused. | `/execute as Steve at @s anchored eyes positioned ^ ^ ^3 run luminary light setposition lamp1 here` |
| `light setdimension <light> <dimension>` | Moves the light to another dimension, such as `minecraft:the_nether`, at the same x, y and z: the players there get it and the players in the old one lose it. A dimension the server doesn't have is refused with the game's own error. Refused for a light attached to an entity, which goes wherever the entity goes: detach it first. | 1, also when the light is already there; 0 if refused. | `/luminary light setdimension lamp1 minecraft:the_nether` |

### Shape tab

| Command | What it does | Returns | Example |
|---|---|---|---|
| `light setdirection <light> <x> <y> <z>` | Aims along a vector with a length of at least 0.0001, so not all three 0. On a light attached in Relative mode the new aim is kept relative to the entity, as the gizmo does. | 1; 0 if refused. | `/luminary light setdirection lamp1 0 -1 0` |
| `light setaim <light> <yaw> <pitch>` | The Yaw and Pitch sliders: yaw -180 to 180 (0 faces south, 90 west), pitch -90 to 90 (-90 straight up). Same Relative rule as `setdirection`. | 1; 0 if refused. | `/luminary light setaim lamp1 90 30` |
| `light setangle <light> <degrees>` | Outer cone, 1 to 179. When the inner cone is wider than the new outer cone it comes down to match, and the reply says so. | 1; 0 if refused. | `/luminary light setangle lamp1 35` |
| `light setinnerangle <light> <degrees>` | Inner cone, 0 to 179, never wider than the outer cone: a wider value is set to the outer cone. | 1; 0 if refused. | `/luminary light setinnerangle lamp1 20` |
| `light sethardness <light> <value>` | Hardness, 0 to 1. | 1; 0 if refused. | `/luminary light sethardness lamp1 0.8` |
| `light setfalloffmethod <light> <method>` | `recommended` or `custom`. | 1; 0 if refused. | `/luminary light setfalloffmethod lamp1 custom` |
| `light setfalloffexp <light> <value>` | Falloff exponent, 0.1 to 10. | 1; 0 if refused. | `/luminary light setfalloffexp lamp1 2` |
| `light setspread <light> <value>` | Seed spread, 0 to 32. | 1; 0 if refused. | `/luminary light setspread lamp1 4` |
| `light resetfalloff <light>` | Reset Falloff: hardness 0.5, recommended, exponent 1.5, spread 0. | 1; 0 if refused. | `/luminary light resetfalloff lamp1` |
| `light setsize <light> <width> <height>` | Area light size, each 0 to 256. | 1; 0 if refused. | `/luminary light setsize lamp1 4 2` |
| `light setroll <light> <degrees>` | Roll, -180 to 180. | 1; 0 if refused. | `/luminary light setroll lamp1 45` |

### Shadow tab

| Command | What it does | Returns | Example |
|---|---|---|---|
| `light setshadowmode <light> <mode>` | Shadow Casters: `none`, `entities`, `blocks` or `both`. | 1; 0 if refused. | `/luminary light setshadowmode lamp1 both` |
| `light setshadowblockrange <light> <blocks>` | Block Range, 0 to 64. | 1; 0 if refused. | `/luminary light setshadowblockrange lamp1 24` |
| `light setblockshadows <light> <value>` | Soft Block Dimming, `true` or `false`. | 1; 0 if refused. | `/luminary light setblockshadows lamp1 true` |

### Anim tab

| Command | What it does | Returns | Example |
|---|---|---|---|
| `light fadein <light> <ticks>` | Back up to the level a fade out remembered, with a flicker or pulse that the fade out paused running again. A light that is already lit rises from dark to its own level. A dark light with nothing remembered rises to the base of a paused flicker or pulse, else to the level its last fade started from, else to 1. Ticks from 1. | 1; 0 if refused. | `/luminary light fadein lamp1 40` |
| `light fadeout <light> <ticks>` | Down to 0, remembering the level for `fadein`. A light that is already dark is left as it is. Ticks from 1. | 1, also for a light that was already dark; 0 if refused. | `/luminary light fadeout lamp1 40` |
| `light fadeto <light> <brightness> <ticks>` | Fades to any level, with the light's ease. Below 0 the light becomes an absorber. A running flicker or pulse waits while the brightness fades, then carries on around the new level, below 0 as well; a fade to 0 ends it. A `flicker` or `pulse` given before the fade lands replaces the fade and the waiting one. Ticks from 1. | 1; 0 if refused. | `/luminary light fadeto lamp1 0.5 60` |
| `light flicker <light> <amplitude>` | Flickers around the light's level, amplitude 0 to 2, never crossing 0: around a level above 0 it never goes below 0, and around an absorber (below 0) never above 0. The level is the base of a running flicker or pulse, else the brightness when it is not 0, else 1. So on a dark light it turns the light on at about 1, and an absorber flickers around its own level. 0 ends a running flicker or pulse at its base level, as `animstop` does, and drops one that is paused, for example by a fade out or scene deactivate, so it does not come back. Amplitude 0 leaves fades and timelines alone, and a dark light stays dark. | 1; 0 if refused. | `/luminary light flicker lamp1 0.38` |
| `light pulse <light> <amplitude> <periodTicks>` | Pulses with the light's waveform: amplitude 0 to 2, one cycle every `periodTicks` (from 1). It swings around the same level as `flicker` and never crosses 0 either, so it turns a dark light on at about 1 and swings an absorber around its own level. Amplitude 0 does what `flicker` 0 does. | 1; 0 if refused. | `/luminary light pulse lamp1 0.5 40` |
| `light animstop <light>` | Stops a flicker or pulse at its base level, or a fade where it has got to. A paused flicker or pulse is dropped. A timeline keeps playing. | 1; 0 if refused. | `/luminary light animstop lamp1` |
| `light setwaveform <light> <waveform>` | The pulse's shape: `sine`, `square`, `sawtooth`, `triangle` or `random_step`. | 1; 0 if refused. | `/luminary light setwaveform lamp1 triangle` |
| `light setphase <light> <value>` | Phase offset, 0 to 1, to set lights pulsing out of step. | 1; 0 if refused. | `/luminary light setphase lamp1 0.5` |
| `light setease <light> <ease>` | The ease fades use: `linear`, `ease_in`, `ease_out` or `ease_in_out`. | 1; 0 if refused. | `/luminary light setease lamp1 ease_in_out` |
| `light animate brightness <light> <target> <ticks> [ease]` | A fade to any level, as `fadeto`, including below 0. With no ease it uses the light's ease and leaves it as it is. An ease given becomes the light's ease, as `setease` would set it; a word it does not know counts as `linear`. | 1; 0 if refused. | `/luminary light animate brightness lamp1 3 100 ease_out` |
| `light animate position <light> <x> <y> <z> <ticks> [ease]` | Moves to the point. With no ease, or `linear`, at a steady speed; `ease_in` starts slow, `ease_out` ends slow and `ease_in_out` does both. A word it does not know counts as `linear`. | 1; 0 if refused. | `/luminary light animate position lamp1 10 70 -3 200 ease_in_out` |
| `light fadeorigin <light> <x> <y> <z> <ticks>` | Moves to the point at a steady speed. | 1; 0 if refused. | `/luminary light fadeorigin lamp1 10 70 -3 200` |
| `light fadeOrigin <light> <x> <y> <z> <ticks>` | The older spelling of `fadeorigin`, which does the same. It stays so functions that use it still load. The Spyglass file lists `fadeorigin` only, as some JSON readers refuse two keys that differ only by case. | 1; 0 if refused. | `/luminary light fadeOrigin lamp1 10 70 -3 200` |
| `light animate direction <light> <dx> <dy> <dz> <ticks> [ease]` | Swings the aim to the direction, each part -1 to 1, along the shortest arc. The direction needs a length of at least 0.0001, as for `setdirection`. Eases as for `animate position`. | 1; 0 if refused. | `/luminary light animate direction lamp1 0 -1 1 60` |
| `light animate cone <light> <degrees> <ticks>` | Opens or closes the outer cone to 1 to 179 degrees at a steady rate. | 1; 0 if refused. | `/luminary light animate cone lamp1 60 40` |

The Anim tab's presets are flickers: Candle 0.12, Fire 0.38, Neon 0.55 and Lightning 0.9. Off is
`animstop`.

Waveform, phase and ease belong to the light. `flicker`, `pulse`, `animstop`, `fadein`, `fadeout`,
`fadeto` and `animate brightness` without an ease keep them, on one light and through the group
and scene commands, so they can be set before or after an effect starts: `setphase` on each light
and then `group pulse` sets the group pulsing out of step. They can also be set while a flicker or
pulse is paused, for example by `scene deactivate` or a group toggle: `setwaveform`, `setphase`,
`setease`, an ease given to `animate brightness`, and the Anim tab's Waveform, Phase Offset and
Ease change the paused effect too, so it comes back with them.

Waveform, phase, ease and a running flicker or pulse are saved, and so is one waiting for a fade
or paused by a group toggle or scene. A brightness fade in progress is not: after a restart the
light sits at the level it was fading to, and a flicker or pulse waiting for that fade carries on
around it. A move, aim or cone change in progress is not saved either: the light stays where it
was when the world was last saved.

### Timeline: `/luminary light timeline ...`

The Timeline window from commands. A keyframe is named by its tick (0 to 12000), so setting the
same key twice changes it rather than adding a second one. Keyframes are saved with the light.
Editing keys while a timeline plays leaves it playing. Whether it is playing is not saved: a
timeline is stopped after a restart, and the light comes back at its own brightness and colour
(see Base settings).

`setkey` never makes a key. Every `setkey` form changes a key that is already there, made by
`addkey` or a `preset`. With no key at `<tick>` it changes nothing, says
`'<light>' has no keyframe at tick N` and returns 0. The `setkey` examples below use the key at
tick 20 that the `addkey` example makes.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `light timeline list <light>` | The keyframes in tick order, whether it loops, its length and whether it is playing. Changes nothing. | How many keyframes; 0 with no timeline or no such light. | `/luminary light timeline list lamp1` |
| `light timeline addkey <light> <tick> [brightness] [colour]` | A keyframe at that tick, as `+ Key`: what is left out is the light's base brightness and colour, never the value of a flicker, pulse or timeline this tick. A new key's ease, used on the way to the next key, starts as `linear`. If there is already a key at that tick, its brightness and colour are replaced. A light with no timeline gets one that loops. | 1; 0 if refused. | `/luminary light timeline addkey lamp1 20 2 #FF4400` |
| `light timeline removekey <light> <tick>` | Removes the key. Removing the last key stops the timeline. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline removekey lamp1 20` |
| `light timeline setkey <light> <tick> tick <newTick>` | Moves the key to another tick, 0 to 12000. Refused if another key is at the new tick. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline setkey lamp1 20 tick 30` |
| `light timeline setkey <light> <tick> brightness <value>` | The key's brightness, any number. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline setkey lamp1 20 brightness 0.4` |
| `light timeline setkey <light> <tick> color <colour>` | The key's colour. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline setkey lamp1 20 color 255 200 120` |
| `light timeline setkey <light> <tick> ease <ease>` | The ease on the way from this key to the next one: `linear`, `ease_in`, `ease_out` or `ease_in_out`. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline setkey lamp1 20 ease ease_out` |
| `light timeline setkey <light> <tick> position <x> <y> <z>` | The key moves the light to that point. A position track moves the light once two or more keys have a position. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline setkey lamp1 20 position 10 70 -3` |
| `light timeline setkey <light> <tick> position fromlight` | The window's Set from Light: the light's position as it is now. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline setkey lamp1 20 position fromlight` |
| `light timeline setkey <light> <tick> position clear` | The key no longer moves the light. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline setkey lamp1 20 position clear` |
| `light timeline setkey <light> <tick> direction <x> <y> <z>` | The key aims the light along that vector, with a length of at least 0.0001, as for `light setdirection`. Same two key rule as for position. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline setkey lamp1 20 direction 0 -1 0` |
| `light timeline setkey <light> <tick> direction fromlight` | The light's aim as it is now. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline setkey lamp1 20 direction fromlight` |
| `light timeline setkey <light> <tick> direction clear` | The key no longer aims the light. | 1; 0 with no key at that tick, or if refused. | `/luminary light timeline setkey lamp1 20 direction clear` |
| `light timeline loop <light> <value>` | `true` loops, `false` plays once. A new timeline loops. | 1; 0 if refused. | `/luminary light timeline loop lamp1 false` |
| `light timeline length <light> <ticks>` | 0 to 12000; 0 ends it at its last keyframe. | 1; 0 if refused. | `/luminary light timeline length lamp1 120` |
| `light timeline preset <light> <preset>` | Replaces the timeline with the window's preset, built around the light's base colour: `candle`, `fire`, `neon`, `lightning`, `pulse` or `strobe`. It stops the timeline, and the light goes back to its own brightness and colour. | 1; 0 if refused. | `/luminary light timeline preset lamp1 candle` |
| `light timeline clear <light>` | Removes the timeline: keys, loop and length together. A playing one stops, and the light goes back to its own brightness and colour. | 1, also when there was none; 0 if refused. | `/luminary light timeline clear lamp1` |
| `light animation play <light>` | Plays the timeline from the start, keeping the light's own brightness and colour to go back to. Needs at least one key. | 1; 0 with no keys, or if refused. | `/luminary light animation play lamp1` |
| `light animation stop <light>` | Stops the timeline and puts the light back to its own brightness and colour. A light a group toggle or a brightness of 0 has parked stays dark. | 1; 0 if refused. | `/luminary light animation stop lamp1` |

### Adv tab

| Command | What it does | Returns | Example |
|---|---|---|---|
| `light setbrightrgb <light> <r> <g> <b>` | Bright R, G and B: a gain on each colour channel, each 0 to 10. | 1; 0 if refused. | `/luminary light setbrightrgb lamp1 1 0.8 0.6` |
| `light setsurfacemul <light> <value>` | Surface multiplier, 0 to 10. | 1; 0 if refused. | `/luminary light setsurfacemul lamp1 1.5` |
| `light setfogmul <light> <value>` | Fog multiplier, 0 to 10. | 1; 0 if refused. | `/luminary light setfogmul lamp1 0.5` |
| `light setabsolutemul <light> <value>` | Absolute, 0 to 1. | 1; 0 if refused. | `/luminary light setabsolutemul lamp1 0.2` |
| `light setcamerarelative <light> <value>` | `true` makes the light follow each player's camera, its position read as an offset from the camera; `false` puts it back in the world. Run by a player, the position is worked out again from that player's eyes, so the light stays where it is. Run from the console or a command block, or by a player in another dimension than the light, the numbers are kept and the light moves. `true` is refused for a light attached to an entity: detach it first. | 1, also when it was already set that way; 0 if refused. | `/luminary light setcamerarelative lamp1 true` |
| `light lock <light>` | Locks the light. | 1; 0 with no such light. | `/luminary light lock lamp1` |
| `light unlock <light>` | Unlocks it. | 1; 0 with no such light. | `/luminary light unlock lamp1` |
| `light setnotes <light> <text>` | Production notes, one line from a command. Works on a locked light. | 1; 0 with no such light. | `/luminary light setnotes lamp1 Key light for the intro` |
| `light clearnotes <light>` | Clears the notes. Works on a locked light. | 1; 0 with no such light. | `/luminary light clearnotes lamp1` |
| `light addnote <light> <text>` | Adds the text as a new line at the end of the notes, or as the notes when there are none, as typing a new line in the Notes box does. Works on a locked light. Refused when the notes would grow past 32767 characters. | 1; 0 with no such light, or if refused. | `/luminary light addnote lamp1 Gel swapped to 201` |
| `light settag <light> <key> <value>` | Puts a tag on the light, or gives one it has a new value. A tag is a key and a value of your own, saved with the light and copied with it; add-ons read them through the API. A key of letters A to Z and a to z, digits and `_`, `-`, `.`, `+` is typed as it is; any other, such as `"mymod:role"` or one with a space, goes in double quotes. The value is the rest of the line; quotes around all of it are left off. Each can have up to 1024 characters, and a light can have 256 tags. Works on a locked light. | 1; 0 with no such light, an empty key or value, one that is too long, or no room for another tag. | `/luminary light settag lamp1 show act2` |
| `light cleartag <light> <key>` | Takes one tag off the light. Quote the key as for `light settag`. Works on a locked light. | 1; 0 with no such light or no such tag. | `/luminary light cleartag lamp1 show` |
| `light setgobo <light> <pattern>` | `none`, `blinds`, `window`, `leaves`, `dots`, or the file name of a `.png` or `.gif`. See Projectors for where the image comes from. | 1; 0 if refused. | `/luminary light setgobo lamp1 window` |
| `light link <light> <other>` | Links two lights. Each one's old link is cleared first. Refused when either light, or a partner whose link this clears, is locked. | 1; 0 if refused. | `/luminary light link lamp1 lamp2` |
| `light unlink <light>` | Clears the link on the light and its partner. Refused when either is locked. | 1; 0 if refused. | `/luminary light unlink lamp1` |
| `light syncpartner <light>` | Copies this light's shared settings onto its linked partner, as an editor edit would (see Linked lights). Refused when the light has no partner or the partner is locked. | 1; 0 if refused. | `/luminary light syncpartner lamp1` |
| `light trackentity <light> <entity>` | Aims at a player or entity every tick, while the entity is in the light's dimension. Tracking is not saved. | 1; 0 if refused. | `/luminary light trackentity lamp1 @p` |
| `light trackstop <light>` | Stops tracking. | 1; 0 if refused. | `/luminary light trackstop lamp1` |
| `light attach <light> <entity> [ox oy oz]` | The light rides the entity, at the offset given. Without an offset a light placed in the world keeps its distance from the entity, and a camera relative light gets an offset of 0, so it moves onto the entity's position. An entity in another dimension takes the light there at once, and without an offset the light moves onto the entity. From then on the light goes wherever the entity goes, through portals and teleports. On a light already in `headlamp` mode an offset left out turns with the entity, and one typed here keeps the light's current setting: `light attachmode <light> headlamp` makes it turn with the entity, and `light attachoffset ... world` keeps it fixed in the world. Attaching turns camera relative off. Saved. | 1; 0 if refused. | `/luminary light attach lamp1 @p 0 2 0` |
| `light attachoffset <light> <ox> <oy> <oz> [local or world]` | A new offset. `local` turns it with the entity (+Z forward); `world` keeps it fixed, in `headlamp` mode as well. Left out, the light keeps the setting it had. | 1; 0 if refused. | `/luminary light attachoffset lamp1 0 1.5 0.5 local` |
| `light attachmode <light> <mode>` | `fixed` leaves the aim alone, `relative` turns it with the entity, `headlamp` follows where the entity looks, and makes the offset turn with the entity too. The light stays where it is as the mode changes, and rides round from there. To keep the offset fixed in the world, run `light attachoffset <light> <ox> <oy> <oz> world` afterwards. `fixed` and `relative` leave the offset as it is. | 1; 0 if refused. | `/luminary light attachmode lamp1 headlamp` |
| `light attachangles <light> <yaw> <pitch>` | Extra aim on top of relative or headlamp: yaw -180 to 180, pitch -90 to 90. | 1; 0 if refused. | `/luminary light attachangles lamp1 0 20` |
| `light detach <light>` | Ends the attachment; the light stays where it is. | 1; 0 if refused. | `/luminary light detach lamp1` |

### FX tab

These go past the top of the editor's sliders, as typing into the editor's boxes does.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `light setflare <light> <value>` | Lens flare, `true` or `false`. | 1; 0 if refused. | `/luminary light setflare lamp1 true` |
| `light setflarescale <light> <value>` | Flare scale, 0.1 to 64. | 1; 0 if refused. | `/luminary light setflarescale lamp1 2` |
| `light setflarelength <light> <value>` | Flare length, 0.1 to 64. | 1; 0 if refused. | `/luminary light setflarelength lamp1 3` |
| `light setflarewidth <light> <value>` | Flare width, 0.1 to 64. | 1; 0 if refused. | `/luminary light setflarewidth lamp1 1.5` |
| `light setflarerays <light> <count>` | Flare rays, 0 to 128. | 1; 0 if refused. | `/luminary light setflarerays lamp1 8` |
| `light setdust <light> <value>` | Dust motes, `true` or `false`. | 1; 0 if refused. | `/luminary light setdust lamp1 true` |
| `light setdustdensity <light> <value>` | Dust density, 0.1 to 64. | 1; 0 if refused. | `/luminary light setdustdensity lamp1 2` |
| `light setdustsize <light> <value>` | Dust size, 0.25 to 16. | 1; 0 if refused. | `/luminary light setdustsize lamp1 1` |
| `light setsss <light> <value>` | Subsurface scattering, `true` or `false`. | 1; 0 if refused. | `/luminary light setsss lamp1 true` |
| `light setsssamount <light> <value>` | Subsurface amount, 0 to 64. | 1; 0 if refused. | `/luminary light setsssamount lamp1 1.5` |

### Solo

| Command | What it does | Returns | Example |
|---|---|---|---|
| `light solo` | Says which light is soloed for every player, or that none is. Changes nothing. | 1 when a light is soloed; 0 when none is. | `/luminary light solo` |
| `light solo <light>` | Every player sees only this light. Not saved. Deleting the light ends the solo. To change only one player's own view, use `/luminary viewsolo`. | 1; 0 with no such light. | `/luminary light solo lamp1` |
| `light unsolo` | Ends the solo. | 1 | `/luminary light unsolo` |

## Projectors: `/luminary projector ...`

Operators, on the server. A projector is a spotlight with a gobo (a pattern it projects).

| Command | What it does | Returns | Example |
|---|---|---|---|
| `projector create [name]` | A projector where the command runs, in that dimension, aimed the way the command faces (a player's look, or the rotation from `/execute rotated`), with the Blinds gobo. With no name it is called `proj1`, `proj2` and so on. A name already in use, with case ignored, or one that breaks the rule under Light names is refused. The reply gives the aim as a direction and says where it came from: "where you're looking" when a player typed it with their own look, "the way Steve is facing" when the command kept the look of an entity that did not send it (`execute as Steve at Steve` from the console or a command block), and "along the command's rotation" otherwise, such as under `execute rotated` or from a command block. | 1; 0 if the name is taken or longer than 64 characters. | `/luminary projector create stage_gobo` |
| `projector list` | Every light that has a gobo, with its gobo, position, dimension and aim, then the gobo images the server holds. Changes nothing. | How many projectors; 0 with none. | `/luminary projector list` |
| `projector edit <light> gobo <pattern>` | As `light setgobo`. Giving any light a gobo makes it a projector. | 1; 0 if refused. | `/luminary projector edit stage_gobo gobo leaves` |
| `projector edit <light> aim` | Aims it the way the command faces. | 1; 0 if refused. | `execute as @p at @s run luminary projector edit stage_gobo aim` |
| `projector edit <light> aim <x y z>` | Aims it at a point. As in the game's own commands, a whole number for x or z written without a decimal point means the middle of that block: `aim 12 64 -8` aims at 12.5, 64, -7.5, and `aim 12.0 64 -8.0` at 12, 64, -8. y is taken as written. `~` and `^` are not moved like that, and start from where the command runs, which for a player is their feet: `aim ~ ~1 ~` aims one block above the feet, and `aim ~ ~1.62 ~` at a standing player's eyes. Refused when the point, after that change, is where the light is. | 1; 0 if refused. | `/luminary projector edit stage_gobo aim 12 64 -8` |
| `projector remove <light>` | Deletes the projector. A light without a gobo is refused, so a typo can't delete an ordinary light; use `light delete` for those. Works on a locked projector. | 1; 0 if refused. | `/luminary projector remove stage_gobo` |
| `projector removegobo <name>` | Removes a custom gobo image from the server, from memory and from `world/luminary/projectors/`. `<name>` is the file name as `projector list` shows it, such as `stars.png`. It is the rest of the line, so a name with a space needs no quotes. The built-in gobos `blinds`, `window`, `leaves` and `dots` are refused. Players who already have the image keep it until they leave. Lights that still name it are not changed: players who join later see them plain white, and the reply says how many there are. The name can also be given as an upload stores it, so `stars` finds `stars.png`; the reply names the file removed. | 1; 0 for a built-in gobo, an image the server doesn't hold, or a file that could not be deleted (the reply says so; check the server log). | `/luminary projector removegobo stars.png` |

**Gobo images.** A custom gobo is a `.png` or `.gif` in `config/luminary/projectors/`. When a
command names one the server doesn't hold yet, the server takes it from its own
`config/luminary/projectors/` folder (in single player that is your own), and otherwise an
operator who has the file shares it automatically when the change reaches them. If nobody has it a
few seconds later, the command says so, and other players see plain white until someone shares it.
Images the server holds are kept in `world/luminary/projectors/` and sent to every player who joins.
`projector removegobo` takes one off the server again.

## Presets: `/luminary preset ...`

Operators, on the server. The Adv tab's Light Presets. A preset is a light's look saved under a
name for the whole world: type, colour, brightness, radius, aim, cone, falloff, Bright R/G/B,
surface, fog and absolute multipliers, area size, roll, glass tint and gobo. The colour and
brightness are the light's base settings, never the value of a flicker, pulse or timeline on the
tick it was saved. A preset saved before presets held the gobo shows `not saved` for it and leaves
a light's gobo alone when applied. Preset names are case
sensitive and may have spaces: put such a name in quotes, as in
`/luminary preset save "Warm key" lamp1`. Presets are saved in `world/luminary/presets.json`, and
every player's editor list follows.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `preset list` | Every preset with its type, colour, brightness, radius, glass tint and gobo. Changes nothing. | How many presets; 0 with none. | `/luminary preset list` |
| `preset info <preset>` | Every value the preset holds: type, colour, brightness, radius, glass tint, gobo, aim, outer and inner cone, falloff method, hardness, exponent, seed spread, the surface, fog and absolute multipliers, Bright R/G/B, area size and roll. The name is trimmed, as for `apply`. Changes nothing. | 1; 0 with no such preset. | `/luminary preset info "Warm key"` |
| `preset save <preset> <light>` | Saves the light's look, with its base brightness and colour and its gobo. An existing preset of that name is replaced. The name is trimmed, and a blank one is refused. Works with a locked light, which it only reads. | 1; 0 if refused. | `/luminary preset save "Warm key" lamp1` |
| `preset apply <preset> <light>` | Puts the preset's look on the light, gobo included. The brightness and colour are set as `light setbrightness` and `light setcolor` set them: a fade in flight stops, a running flicker or pulse carries on around the new level (below 0 around the absorber's level), and exactly 0 parks it. A gobo image the server lacks is taken from `config/luminary/projectors/` where the command runs, as for `light setgobo`. Refused on a locked light. | 1; 0 if refused. | `/luminary preset apply "Warm key" lamp2` |
| `preset delete <preset>` | Deletes the preset. | 1; 0 with no such preset. | `/luminary preset delete "Warm key"` |
| `preset rename <preset> <newName>` | The same preset, every value kept, under a new name. The editor has no rename button. The new name is trimmed. Refused when no preset has the old name, when the new name is blank or is the preset's own name, or when another preset already has it. Names are case sensitive, so `Warm` can become `warm`. The renamed preset moves to the end of `preset list`. | 1; 0 if refused. | `/luminary preset rename "Warm key" "Warm fill"` |

## Scenes: `/luminary scene ...`

Operators, on the server. A scene is a named set of lights switched on and off together. Scene
names follow the rule under Light names and are found with case ignored. Several scenes can be
active at once.

**Stored looks.** A scene stores a look for each of its lights, taken when the light is added:
type, colour, brightness, flicker or pulse, radius, cone and falloff, multipliers, shadows, glass
tint, gobo, FX, area size and roll, camera relative, position and aim. For a light that a scene or
fade out has taken dark, the stored brightness is the level it will come back to, with the
flicker or pulse it paused. Activating the scene brings the look back: everything at once, and the
brightness with its flicker or pulse over the fade. Position is skipped for a light attached to an
entity, and aim for a light that is attached or tracking. Group, name, persistence, notes, lock,
link and the timeline are not part of a look. `scene capture <scene>` stores every light's look
again as it is now, and `scene capture <scene> <light>` one light's. A scene saved by an older
Luminary has no looks: activating it turns its lights back on to the level they had, as before.

A scene keeps a copy of each light as it was when you added it. If you change a light afterwards,
run /luminary scene capture <scene> [light] to update the scene.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `scene list` | Every scene, active or not, with how many lights it has. Changes nothing. | How many scenes; 0 with none. | `/luminary scene list` |
| `scene info <name>` | The scene: active or not, its default fade, its time trigger, its place in the sequence and how many of its lights have a stored look. Then a line for each light, saying whether it has a stored look and marking a locked one. A light that has been deleted shows as missing, with the name its stored look kept. Changes nothing. | How many lights the scene lists, missing ones included; 0 with no such scene, or one with no lights. | `/luminary scene info intro` |
| `scene create <name>` | A new, empty, inactive scene. The name follows the rule under Light names. A name already in use, with case ignored, is refused. | 1; 0 if the name is taken or breaks the rule. | `/luminary scene create intro` |
| `scene rename <name> <newName>` | Renames the scene. The new name follows the rule under Light names. Refused when another scene already has it, with case ignored; a rename that only changes the case works. The scene keeps its lights, looks, fade, time trigger, its place in the sequence and its part in a blend. | 1; 0 with no such scene, or if refused. | `/luminary scene rename intro opening` |
| `scene delete <name>` | Deletes the scene and takes it out of the sequence. It is also taken off each light's own list of scenes, which `light info` counts. The lights stay as they are otherwise. `scene restore` brings it back until the server stops. | 1; 0 with no such scene. | `/luminary scene delete intro` |
| `scene restore <name>` | Puts a scene back as it was just before it was last deleted or captured since the server started, named by its name or its id: its lights, looks, default fade and time trigger. A deleted scene comes back with the same id, marked on or off as it was (its lights are not changed) and in its place in the sequence when that place is still there. When another scene has its name now, it is called `name_copy`, then `name_copy2` and so on, and the reply says so. A scene that still exists keeps its name and whether it is on, and goes back to how it was before its last `scene capture`. The server keeps the 32 scenes deleted or captured last, newest first, in memory only. The editor's Ctrl+Z after a scene Delete or Capture uses it. | 1; 0 when nothing deleted or captured matches. | `/luminary scene restore intro` |
| `scene copy <name> [newName]` | An inactive copy with the same lights, looks and default fade, called `newName`. Without one it is named `name_copy`, then `name_copy2` and so on. A new name follows the rule under Light names and is refused when a scene already has it, with case ignored. Each of its lights lists the copy among its scenes, as `scene addlight` does. The time trigger is not copied. | 1; 0 with no such scene, or if the new name is refused. | `/luminary scene copy intro intro_b` |
| `scene addlight <scene> <light>` | Adds the light and stores its look as it is now. Works on a locked light. | 1; 0 if the light is already in the scene or either name is wrong. | `/luminary scene addlight intro lamp1` |
| `scene removelight <scene> <light>` | Takes the light out of the scene. Works on a locked light. | 1; 0 when the light is not in the scene, or either name is wrong. | `/luminary scene removelight intro lamp1` |
| `scene capture <name>` | Stores how every light in the scene looks now. Works on locked lights, which it only reads. | How many lights were captured; 0 with no such scene, or when the scene has none. | `/luminary scene capture intro` |
| `scene capture <name> <light>` | Stores how one light looks now, adding it to the scene if it is not in it yet. | 1; 0 if either name is wrong. | `/luminary scene capture intro lamp1` |
| `scene activate <name> [ticks]` | Turns the scene on and brings its lights back to their looks, over the scene's default fade or the ticks given (0 or more). Other active scenes stay on. Locked lights are left as they are and named in the reply. | 1; 0 with no such scene. | `/luminary scene activate intro 40` |
| `scene deactivate <name> [ticks]` | Turns the scene off and takes its lights dark, remembering their level: at once, or over the ticks given (0 or more). A light another active scene uses stays on. Locked lights are left as they are and named in the reply. | 1; 0 with no such scene. | `/luminary scene deactivate intro 40` |
| `scene crossfade <name> <ticks>` | This scene in, every other active scene out, over the ticks (from 1). | 1; 0 with no such scene. | `/luminary scene crossfade finale 100` |
| `scene setfade <name> <ticks>` | The default fade for `activate`, 0 or more ticks. | 1; 0 with no such scene. | `/luminary scene setfade intro 60` |
| `scene fadein <name> <ticks>` | Each unlocked light back up to the level a fade out remembered, with a flicker or pulse that the fade out paused running again. Unlike `light fadein`, a light whose remembered level is 0 stays dark: one that was already dark when a scene or group fade out, or a scene deactivate, took it dark. A light with nothing remembered comes up as with `light fadein`. Doesn't change whether the scene is active. Ticks from 1. | How many unlocked lights the scene has, changed or not; 0 with no such scene, or when the scene has no lights or only locked ones. | `/luminary scene fadein intro 40` |
| `scene fadeout <name> <ticks>` | Each unlocked light down to 0, remembering its level. Unlike `light fadeout`, it also goes through lights that are already dark: one with nothing remembered remembers 0, so a later scene or group `fadein` leaves it dark, while `light fadein` brings it up. Doesn't change whether the scene is active. Ticks from 1. | How many unlocked lights the scene has, changed or not; 0 with no such scene, or when the scene has no lights or only locked ones. | `/luminary scene fadeout intro 40` |
| `scene flicker <name> <amplitude>` | A flicker on each unlocked light, around its level as for `light flicker`, amplitude 0 to 1. Amplitude 0 does what `light flicker` 0 does. | How many unlocked lights the scene has, changed or not; 0 with no such scene, or when the scene has no lights or only locked ones. | `/luminary scene flicker intro 0.2` |
| `scene pulse <name> <amplitude> <periodTicks>` | A pulse on each unlocked light, around its level as for `light pulse`, amplitude 0 to 1, period from 1 tick. Amplitude 0 does what `light flicker` 0 does. | How many unlocked lights the scene has, changed or not; 0 with no such scene, or when the scene has no lights or only locked ones. | `/luminary scene pulse intro 0.3 60` |
| `scene animstop <name>` | `light animstop` on each unlocked light. | How many unlocked lights the scene has, changed or not; 0 with no such scene, or when the scene has no lights or only locked ones. | `/luminary scene animstop intro` |
| `scene settime <name> <ticks>` | Activates the scene with its default fade each day when the overworld's time passes this tick, 0 to 23999 (0 is 06:00), unless it is already active. | 1; 0 with no such scene. | `/luminary scene settime streetlights 12500` |
| `scene cleartime <name>` | Removes the time trigger. | 1; 0 with no such scene. | `/luminary scene cleartime streetlights` |
| `scene export <name> <file>` | Writes the scene, its lights and their looks, its default fade and its time trigger to `world/luminary/exports/<file>.lscene.json`. | 1; 0 with no such scene, or when the file can't be written. | `/luminary scene export intro intro_scene` |
| `scene import <file> [newName]` | Reads `world/luminary/exports/<file>.lscene.json` (`.json` or `.lscene.json` on the end is optional) as a new scene with new copies of its lights, which are persistent. A light name in use gets `_imported_2` and so on added; a scene name in use gets `_2` and so on. The fade, time trigger and looks come too. Every light in the file is read first: when one can't be read, no scene or light is made. | 1; 0 when the file can't be read. | `/luminary scene import intro_scene intro_b` |
| `scene blend <sceneA> <weightA> <sceneB> <weightB>` | Mixes two scenes' brightness, weights 0 to 1; a light in both takes the higher weight. Sent to every player, and to a player who joins while it is on, so they see it too. Not saved. Replaces an earlier blend. | 1; 0 with no such scene. | `/luminary scene blend day 0.3 night 1` |
| `scene blend` | Says which blend is in effect. Changes nothing. | How many lights the blend weights; 0 with none. | `/luminary scene blend` |
| `scene blend clear` | Ends the blend. | 1 | `/luminary scene blend clear` |
| `scene sequence add <name>` | Adds the scene to the end of the sequence. | 1; 0 if it is already there, or with no such scene. | `/luminary scene sequence add intro` |
| `scene sequence remove <name>` | Takes the scene out of the sequence. | 1; 0 when it is not in the sequence, or with no such scene. | `/luminary scene sequence remove intro` |
| `scene sequence next` | Activates the next scene in the sequence, going back to the first after the last. Other active scenes in the sequence fade out over the new scene's default fade; scenes not in the sequence are left alone. | 1; 0 when the sequence is empty. | `/luminary scene sequence next` |
| `scene sequence prev` | As `next`, going backwards. Before the first step it goes to the last scene in the sequence. | 1; 0 when the sequence is empty. | `/luminary scene sequence prev` |
| `scene sequence list` | The sequence, marking the current scene. Changes nothing. | How many scenes are in it; 0 when empty. | `/luminary scene sequence list` |
| `scene sequence clear` | Empties the sequence. Scenes and lights are not changed. | 1 | `/luminary scene sequence clear` |

The sequence, and the scene it last stepped to, are saved with the scenes in `scenes.json` and
come back when the world loads, so `next` carries on where it was. Deleting a scene takes it out
of the sequence.

## Groups: `/luminary group ...`

Operators, on the server. A light joins a group with `light setgroup`. Group names follow the rule
under Light names, and are found with case ignored. A group with child groups is a group even when
it has no lights of its own. `info`, `rename`, `delete`, `settint`, `cleartint`, `setparent` (for
the child), `unparent` and `exclusive add` fail with `No group named` for a group that no light
carries and no parent link, tint or exclusive set names.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `group list` | Every group name the lights carry. Changes nothing. | How many groups; 0 with none. | `/luminary group list` |
| `group info <name>` | Whether the group is on or off, judged as `group toggle` judges it, then its tint, parent, child groups and exclusive sets, then its own lights with the locked ones marked. Changes nothing. | 1 when the group is on; 0 when it is off, or with no such group. | `/luminary group info stage` |
| `group on <name>` | Turns the group on, as `group toggle` does when it is off: child groups come on with it, the other groups in its exclusive sets go off, and locked lights are left as they are and named in the reply. A group that is already on is left as it is. A group with no unlocked light in it or its child groups has nothing to switch: nothing changes, its exclusive sets included, and the reply says so. | 1, also when it was already on; 0 with no such group, or when it has no lights it can switch on. | `/luminary group on stage` |
| `group off <name>` | Turns the group off, as `group toggle` does when it is on: each light's level is remembered and its flicker, pulse or timeline paused, child groups included. A group that is already off is left as it is. | 1, also when it was already off; 0 with no such group. | `/luminary group off stage` |
| `group delete <name>` | Ends the group. Every light in it, locked or not, is left with no group, and the lights keep their look. Its tint and its parent link go, its child groups become top level, and it leaves every exclusive set; the sets stay. | 1; 0 with no such group. | `/luminary group delete stage` |
| `group toggle <name>` | All on or all off, with child groups. Off when any unlocked light in the group or its children is lit, otherwise on. Off remembers each light's level and pauses its flicker, pulse or timeline; on brings them back. The remembered levels are saved with the world, so a toggle after a restart still brings them back. Turning a group on turns off the other groups in its exclusive sets. | 1; 0 with no such group. | `/luminary group toggle stage` |
| `group setbrightness <name> <value>` | Sets each unlocked light in the group, not its child groups, to the value, as `light setbrightness` does: a fade in flight stops, below 0 makes absorbers, 0 parks a running flicker, pulse or timeline, and any other value brings back one that is parked. At 0 each light that was lit has its level remembered first, so a `group toggle` back on brings it back there. Below 0 a parked flicker or pulse starts again too, around the absorber's level. The value is stored as the level a `group toggle` on brings back. Where a timeline plays over one of them afterwards, the reply says it set that light's own level, which `light info` shows, and the timeline's levels keep showing while it plays. See Brightness at or below 0. | 1; 0 with no such group, or one with no lights of its own. | `/luminary group setbrightness stage 1.5` |
| `group setcolor <name> <colour>` | Sets the base colour of each unlocked light in the group, not its child groups, as `light setcolor` does. Where a timeline plays over one of them, the reply says it set that light's own colour, which `light info` shows, and the timeline's colours keep showing while it plays. | 1; 0 with no such group, one with no lights of its own, or a bad colour. | `/luminary group setcolor stage #88AAFF` |
| `group setkelvin <name> <kelvin>` | Colour from a colour temperature, 1000 to 12000 K, as `light setkelvin` works it out, set as `group setcolor` sets a colour: each unlocked light in the group, not its child groups. | 1; 0 with no such group, or one with no lights of its own. | `/luminary group setkelvin stage 3200` |
| `group fadein <name> <ticks>` | Each unlocked light in the group, not its child groups, back up to the level a fade out remembered, as `scene fadein` does. Unlike `light fadein`, a light whose remembered level is 0 stays dark. Ticks from 1. | How many unlocked lights the group has of its own, changed or not; 0 when it has no lights of its own, or only locked ones. | `/luminary group fadein stage 40` |
| `group fadeout <name> <ticks>` | Each unlocked light in the group, not its child groups, down to 0, remembering its level, as `scene fadeout` does. Unlike `light fadeout`, a light that is already dark with nothing remembered remembers 0, so a later scene or group `fadein` leaves it dark. Ticks from 1. | How many unlocked lights the group has of its own, changed or not; 0 when it has no lights of its own, or only locked ones. | `/luminary group fadeout stage 40` |
| `group flicker <name> <amplitude>` | A flicker on each unlocked light in the group, not its child groups, around its level as for `light flicker`, amplitude 0 to 1. Amplitude 0 does what `light flicker` 0 does. | How many unlocked lights the group has of its own, changed or not; 0 when it has no lights of its own, or only locked ones. | `/luminary group flicker stage 0.2` |
| `group pulse <name> <amplitude> <periodTicks>` | A pulse on each unlocked light in the group, not its child groups, around its level as for `light pulse`, amplitude 0 to 1, period from 1 tick. Amplitude 0 does what `light flicker` 0 does. | How many unlocked lights the group has of its own, changed or not; 0 when it has no lights of its own, or only locked ones. | `/luminary group pulse stage 0.4 30` |
| `group animstop <name>` | `light animstop` on each unlocked light in the group, not its child groups. | How many unlocked lights the group has of its own, changed or not; 0 when it has no lights of its own, or only locked ones. | `/luminary group animstop stage` |
| `group rename <name> <newName>` | Renames the group on every member, locked or not. Its tint, parent, children and exclusive sets come across. The new name follows the rule under Light names, and can't be `none` or `-`. Refused when the two names differ only in case. | 1; 0 with no such group, or if refused. | `/luminary group rename stage mainstage` |
| `group settint <name> <colour>` | A colour multiplier on top of the lights' own colours, which stay as they are. It is stored under the spelling the group's lights carry, so `settint STAGE` reaches lights in `stage`. Lights whose group is spelled another way again, and child groups, don't get it. | 1; 0 with no such group, or a bad colour. | `/luminary group settint stage #FFD0A0` |
| `group cleartint <name>` | Removes the tint. | 1; 0 with no such group, or when it has no tint. | `/luminary group cleartint stage` |
| `group setparent <child> <parent>` | Makes `child` a child group of `parent`: children follow their parent's toggles. `child` must be a group already; `parent` can be a new name, but not `none` or `-`. A loop, or a group as its own parent, is refused. | 1; 0 with no such child group, a refused parent name, or a loop. | `/luminary group setparent balcony stage` |
| `group unparent <name>` | Makes the group top level again. | 1; 0 with no such group, or when it has no parent. | `/luminary group unparent balcony` |
| `group exclusive create <set>` | A new exclusive set: only one group in a set is on at a time. Unlike `add` and `remove`, it matches set names with case mattering: with a set `looks` in place, `create Looks` makes a second set. | 1; 0 if a set has exactly that name. | `/luminary group exclusive create looks` |
| `group exclusive delete <set>` | Deletes the set. Its groups and lights are not changed. The name must match with case mattering, so `delete LOOKS` does not find `looks`. | 1; 0 with no set of exactly that name. | `/luminary group exclusive delete looks` |
| `group exclusive add <set> <group>` | Adds a group to the set, making the set if it does not exist. The set is found with case ignored. | 1; 0 with no such group, or when the group is already in the set. | `/luminary group exclusive add looks warm` |
| `group exclusive remove <set> <group>` | Takes a group out of the set. The set is found with case ignored. | 1; 0 with no such set, or when the group is not in it. | `/luminary group exclusive remove looks warm` |
| `group exclusive list` | Every exclusive set with its groups. Changes nothing. | How many sets; 0 with none. | `/luminary group exclusive list` |

## Palettes: `/luminary palette ...`

Operators, on the server. Named colour lists, kept in `world/luminary/palettes.json`. The editor
has no palette panel; these are for commands and the API. Palette and colour names are found with
case ignored. A name with a space in it goes in double quotes, such as the built-in colours Golden
Hour, Neon Blue, Neon Pink and Deep Red: `/luminary palette apply Cinematic "Golden Hour" lamp1`. A
single word needs no quotes. Pressing Tab suggests the palettes, and after a palette its colours,
quoted where needed. A blank name, `""`, is refused. The built-in palettes `Cinematic` and `Neon`
come back when the server starts, with any of their colours that were removed.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `palette list` | Every palette with its colours. Changes nothing. | How many palettes; 0 with none. | `/luminary palette list` |
| `palette create <name>` | A new, empty palette. | 1; 0 if the name is taken or blank. | `/luminary palette create show` |
| `palette delete <name>` | Deletes the palette. | 1; 0 with no such palette. | `/luminary palette delete show` |
| `palette addcolor <palette> <entry> <colour>` | Adds a named colour. | 1; 0 with no such palette, an entry of that name already there, a blank name, or a bad colour. | `/luminary palette addcolor show amber #FFB000` |
| `palette setcolor <palette> <entry> <colour>` | Changes a colour that is already in the palette; it keeps its place. A built-in colour changed this way keeps the new colour. | 1; 0 with no such palette or entry, or a bad colour. | `/luminary palette setcolor show amber #FFA000` |
| `palette removecolor <palette> <entry>` | Removes a colour. | 1; 0 if either name is wrong. | `/luminary palette removecolor show amber` |
| `palette rename <palette> <newName>` | Renames the palette; its colours keep their order. Refused when the new name is blank or another palette has it, with case ignored; a rename that only changes the case works. A built-in palette renamed comes back under its own name, with its colours, when the server next starts, and the reply says so. | 1; 0 with no such palette, or if refused. | `/luminary palette rename show night_show` |
| `palette apply <palette> <entry> <light>` | Sets the light's base colour to the entry, as `light setcolor` does, with the same reply under a timeline. Refused on a locked light. | 1; 0 if refused. | `/luminary palette apply Cinematic Tungsten lamp1` |

## The whole world

Operators, on the server.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `ambient` | Says what the ambient light is now. Changes nothing. | 1 | `/luminary ambient` |
| `ambient <value>` | The ambient light on surfaces, 0 to 4; 0 changes nothing. It needs no light in the world and never touches the sky or fog. A light below 0 takes it away inside its radius. Needs a patched Photon, Complementary, BSL, Super Duper Vanilla, Solas, Bliss, MakeUp or Mellow. Distant Horizons terrain takes it only with Photon and Bliss, and Voxy's terrain only with Photon. Far glass and ice drawn by Voxy don't take it. | 1 | `/luminary ambient 0.5` |
| `postprocess` | Says what the global post-processing is now. Changes nothing. | 1 | `/luminary postprocess` |
| `postprocess set <exposure> <saturation> <contrast> <bloom>` | The Global tab's Post-Processing, all four at once. Exposure -10 to 10, the others 0 to 10. Needs a patched Photon, Complementary, BSL, Super Duper Vanilla, Solas, Bliss, MakeUp or Mellow. | 1 | `/luminary postprocess set 0.5 1.1 1 1.2` |
| `postprocess exposure <value>` | Exposure only, -10 to 10; the rest kept. | 1 | `/luminary postprocess exposure -1` |
| `postprocess saturation <value>` | Saturation only, 0 to 10; the rest kept. | 1 | `/luminary postprocess saturation 0.8` |
| `postprocess contrast <value>` | Contrast only, 0 to 10; the rest kept. | 1 | `/luminary postprocess contrast 1.2` |
| `postprocess bloom <value>` | Bloom only, 0 to 10; the rest kept. | 1 | `/luminary postprocess bloom 1.5` |
| `postprocess reset` | Reset All: every value back to neutral, the shader pack's own look. | 1 | `/luminary postprocess reset` |
| `export <file>` | Every light and scene, with each scene's looks, default fade and time trigger, to `world/luminary/exports/<file>.json`. `.json` on the end of the name is optional, and characters other than letters, digits, `_` and `-` become `_`. The bare words `clipboard`, `list` and `delete` are the commands below, so they can't name a file this way; with `.json` they can, as in `export list.json`. | 1; 0 if it could not be written. | `/luminary export show_night1` |
| `export list` | Every file in `world/luminary/exports/`, with its size. Scene templates (`.lscene.json`) and clipboard fallbacks (`clipboard-<date>-<time>.json`) are marked; the others are exports of a whole setup or of one light. Changes nothing. | How many files there are; 0 with none. | `/luminary export list` |
| `export delete <file>` | Deletes one file from `world/luminary/exports/`. `<file>` is a name as `export list` shows it, such as `intro_scene.lscene.json`, or a bare name, which means the file `import <file>` would read: `export delete show_night1` deletes `show_night1.json`. Only names made of letters, digits, `_`, `-` and `.` are taken, and only files directly in that folder. | 1; 0 for a name it refuses, or with no such file. | `/luminary export delete show_night1` |
| `export clipboard` | Every light and scene as a string for `import clipboard`. See Clipboard exports below. | 1 when it was copied, shown or saved to a file; 0 when a file was needed and could not be written. | `/luminary export clipboard` |
| `import <file>` | Adds what `world/luminary/exports/<file>.json` holds. A light whose id is already in the world replaces that light in place, unless it is locked, which is kept as it is. A light whose name another light has gets `_imported_1` and so on added. A scene whose name is not taken yet is made with its lights, looks, default fade and time trigger; one whose name is already taken is kept as it is. Every light and scene in the file is read first: when one can't be read, nothing is imported and the reply says which entry it was. The bare word `clipboard` means the string form, so `import clipboard` can't name a file. `import clipboard.json` can: it reads `world/luminary/exports/clipboard.json`, and `export clipboard.json` writes that file. | How many lights and scenes were added, together. A light that replaced one with the same id counts, so importing an export back into the world it came from counts every light again. A locked light that was kept, and a scene kept because its name was taken, don't count. 0 when the file can't be read. | `/luminary import show_night1` |
| `import clipboard <string>` | The same, from a string made by an export, also all or nothing. Chat input stops at 256 characters, which is less than any export, so run it from a command block. | How many lights and scenes were added, together, counted as for `import <file>`; 0 when the string can't be read. | `/luminary import clipboard eyJsaWdodHMiOlt...` |

**Post-processing values.** Exposure is a bias in EV added to the shader pack's own exposure, so 0
changes nothing. Saturation, contrast and bloom are multipliers on the pack's own values, so 1
changes nothing. `postprocess reset`, and the editor's Reset All, put all four back to neutral,
the shader pack's own look. These are saved, and every player who has no values of their own gets
them (see `pp` below).

**Clipboard exports.** `/luminary export clipboard` and `/luminary light export <light>` make a
string for `/luminary import clipboard <string>`. Where it goes depends on who runs it:

- A player whose game runs the same Luminary as the server gets the string straight onto their
  clipboard over Luminary's own channel, at any size. Their game replies once it has tried, and says
  "Copied the ... to your clipboard" only when the copy really worked. Chat input stops at 256
  characters, far less than any export, so the string can't be pasted back into chat, and the reply
  says so. For a
  string of 32,000 characters or fewer it suggests a command block running
  `/luminary import clipboard <string>`, or the file commands. For a longer one it points only at
  the file commands: `export <file>` and `import <file>`, or for one light
  `light export <light> <file>` and `light importlight <file>`.
  If the player's clipboard refuses the string, it is saved to a file instead and the reply names
  it. In single player that is `world/luminary/exports/clipboard-<date>-<time>.json`, ready for
  `/luminary import <file>`. On a server it is the same name in the `luminary/exports` folder of
  the player's own game folder, and the reply gives the full path: copy the file to the server's
  `world/luminary/exports` folder to import it there.
- Any other player, without Luminary or with a version of it that doesn't match the server's, gets
  a `[Copy string]` button in chat when the string is 32,000 characters or fewer. A longer one is
  saved to a file, as below.
- The console and a command block always get a file, as they have no clipboard. The file is
  `world/luminary/exports/clipboard-<date>-<time>.json`, such as `clipboard-20261122-213000.json`,
  with `-2`, `-3` and so on added for more exports in the same second, so none is overwritten. The
  reply names the file, to read back with `/luminary import <file>` (or, for one light,
  `/luminary light importlight <file>`).

## For one player at a time

Operators, on the server.

`pp` gives a player their own post-processing, instead of the global values. `<player>` is a
player name, a selector, or `@s` for whoever runs it (for `@s` the console gets the game's own "a
player is required" error). It works for players who are offline but have joined before, and is
saved. A name that has never joined is refused with a line saying so. The values work as for
`postprocess`.

`plight` changes how one light looks to some players only. `<targets>` are online players. These
are not saved: they end when the server stops. They work on a locked light, since the light itself
does not change.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `pp list` | Who has their own post-processing, with their values. Changes nothing. | How many players have it; 0 when nobody does. | `/luminary pp list` |
| `pp <player> set <exposure> <saturation> <contrast> <bloom>` | The Players tab: all four values for the player. Exposure -10 to 10, the others 0 to 10. | How many players were changed. | `/luminary pp Steve set 1 1 1.2 1` |
| `pp <player> exposure <value>` | Exposure only, -10 to 10. The other three start from the player's own values, or the global ones when they have none. | How many players were changed. | `/luminary pp @s exposure 1.5` |
| `pp <player> saturation <value>` | Saturation only, 0 to 10, as for `exposure`. | How many players were changed. | `/luminary pp @a saturation 0.4` |
| `pp <player> contrast <value>` | Contrast only, 0 to 10, as for `exposure`. | How many players were changed. | `/luminary pp Steve contrast 1.3` |
| `pp <player> bloom <value>` | Bloom only, 0 to 10, as for `exposure`. | How many players were changed. | `/luminary pp Steve bloom 2` |
| `pp <player> reset` | Puts the player back on the global values. A player with no values of their own gets a line saying so. | How many players were reset. | `/luminary pp Steve reset` |
| `plight list` | Every player's light overrides. Changes nothing. | How many overrides; 0 when there are none. | `/luminary plight list` |
| `plight <targets> <light> setcolor <r> <g> <b>` | The light shows in this colour to those players, each part 0 to 1. | How many players. | `/luminary plight @a lamp1 setcolor 1 0 0` |
| `plight <targets> <light> setbrightness <value>` | The light shows at this brightness to those players, any number. | How many players. | `/luminary plight @p lamp1 setbrightness 0` |
| `plight <targets> <light> hide` | Hides the light from those players. | How many players. | `/luminary plight @a horror_reveal hide` |
| `plight <targets> <light> show` | Shows it to them again. | How many players. | `/luminary plight @a horror_reveal show` |
| `plight <targets> <light> clear` | Drops those players' overrides on this light. | How many players had one. | `/luminary plight @a lamp1 clear` |
| `plight clearall <targets>` | Drops all of those players' light overrides. | How many players had any. | `/luminary plight clearall @a` |

## A player's screen

Operators. These run on the server and change the screen of the player who runs them, so a
function uses `execute as <player> run luminary ...`. Run from the console or a command block
without `execute as`, they say they need a player and return 0. The player's game must run the
same Luminary as the server; otherwise the command says so and returns 0. The reply goes only to
whoever ran it.

A command that changes something returns 1 once the server has sent the request; the result shows
on the player's screen. Without a value, a command says the player's current setting, as their
game last reported it, and returns it as a number. A game reports its settings when they change,
at most twice a second; before the first report a query says so and returns 0.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `editor` | Opens the editor, as the editor key does, but never closes it. | 1 | `execute as Steve run luminary editor` |
| `editor open` | Opens the editor. | 1 | `/luminary editor open` |
| `editor close` | Closes the editor. | 1 | `/luminary editor close` |
| `editor toggle` | Opens or closes it, as the editor keys do. | 1 | `/luminary editor toggle` |
| `editor horizontal` | Switches to the horizontal layout and opens the editor. | 1 | `/luminary editor horizontal` |
| `editor vertical` | Switches to the vertical layout and opens the editor. | 1 | `/luminary editor vertical` |
| `editor undo` | The editor's undo. | 1 | `/luminary editor undo` |
| `editor redo` | The editor's redo. | 1 | `/luminary editor redo` |
| `editor layout` | Says the player's editor layout. When their game has not reported it yet, it fails and says so. | 0 `vertical`, 1 `horizontal`; 0 when it fails. | `/luminary editor layout` |
| `editor layout horizontal`, `editor layout vertical` | The Global tab's Horizontal layout box: sets the layout and leaves the editor open or shut, and the mouse with whichever has it, where `editor horizontal` and `editor vertical` also open it. On an open editor, while the player holds a mouse button in a Luminary window, drags the gizmo or types in a box, their game waits and changes the layout after. | 1 | `/luminary editor layout horizontal` |
| `editor isopen` | Says whether the editor is on the player's screen. | 1 open, 0 closed. | `execute as Steve store result score #ed luminary run luminary editor isopen` |
| `editor select` | Says which light is selected in the player's editor, and how many rows of the Lights list are ticked. | 1 when a light is selected, 0 when none is. | `/luminary editor select` |
| `editor select <light>` | Selects the light in the player's Lights list, as a click on its row does: only it is ticked and the tabs show it. Works with the editor open or shut. The list holds only the lights in the player's own dimension, so a light in another is refused. While the player holds a mouse button in a Luminary window, drags the gizmo or types in a box, their game waits and selects it after, so the edit in hand stays on its own light. A light called `none`, `all` or `add` is named in quotes. | 1; 0 with no such light, or one in another dimension. | `/luminary editor select lamp1` |
| `editor select add <light>` | As a Ctrl-click on a row that isn't ticked: ticks the light as well as the rows already ticked and selects it, ready for Delete Sel. and the Bulk controls. It waits as `editor select <light>` does. | 1; 0 as for `editor select <light>`. | `/luminary editor select add lamp2` |
| `editor select all` | The All button: ticks every row the Lights list shows, so the filter applies. The selected light stays as it is. | 1 | `/luminary editor select all` |
| `editor select none` | No light selected and no row ticked. The None button clears only the ticks; this clears the selected light too. | 1 | `/luminary editor select none` |
| `shadowquality` | Says the player's Shadow Quality. When their game has not reported it yet, it fails and says so. | 0 `off`, 1 `fast`, 2 `fancy`, 3 `ultra`, 4 `extreme`; 0 when it fails. | `execute as Steve store result score #q luminary run luminary shadowquality` |
| `shadowquality <level>` | Sets it: `off`, `fast`, `fancy`, `ultra` or `extreme`, the editor's levels. | 1; 0 for an unknown level. | `/luminary shadowquality fancy` |
| `glasstint` | Says the player's Global Glass Tint. | The value times 100, rounded (1.25 returns 125). | `/luminary glasstint` |
| `glasstint <value>` | Sets it, 0 to 3. | 1 | `/luminary glasstint 1.5` |
| `visualiser` | Says whether the player's visualiser (light wireframes and the gizmo) is on. | 1 on, 0 off. | `/luminary visualiser` |
| `visualiser on`, `visualiser off`, `visualiser toggle` | Turns it on, off, or the other way. | 1 | `execute as @a run luminary visualiser off` |
| `scenehud` | Says whether the player's scene HUD is shown. | 1 on, 0 off. | `/luminary scenehud` |
| `scenehud on`, `scenehud off`, `scenehud toggle` | Shows it, hides it, or the other way. | 1 | `/luminary scenehud on` |
| `timeline` | Opens the player's Timeline window with the mouse free, as the timeline key does. When it is already open and the game has the mouse, it frees the mouse for it, as `/luminary editor` does. It never closes the window. | 1 | `/luminary timeline` |
| `timeline isopen` | Says whether the Timeline window is on the player's screen. | 1 open, 0 closed. | `/luminary timeline isopen` |
| `timeline open`, `timeline close`, `timeline toggle` | `open` is the same as `timeline`. `close` closes it, and `toggle` opens or closes it as the timeline key does. Closing it gives the mouse back to the game when no other Luminary window is up; `close` on a window that is already shut leaves the mouse alone. | 1 | `/luminary timeline close` |
| `rangerings <light>` | Says whether the player sees Range Rings on the light. | 1 on, 0 off; 0 with no such light. | `/luminary rangerings lamp1` |
| `rangerings <light> on`, `rangerings <light> off`, `rangerings <light> toggle` | Shows, hides or flips the light's range rings on the player's screen. | 1; 0 with no such light. | `/luminary rangerings lamp1 on` |
| `conevisualiser <light>` | Says whether the player sees the Cone Visualiser on the light. | 1 on, 0 off; 0 with no such light. | `/luminary conevisualiser lamp1` |
| `conevisualiser <light> on`, `conevisualiser <light> off`, `conevisualiser <light> toggle` | Shows, hides or flips the light's cone wireframes on the player's screen. | 1; 0 with no such light. | `/luminary conevisualiser lamp1 toggle` |
| `viewsolo` | Says which light, if any, is soloed on the player's screen. A player's game keeps one solo, which `light solo` sets as well, so while `light solo` is on this names that light. | 1 when a light is soloed, 0 when off. | `/luminary viewsolo` |
| `viewsolo <light>` | Only this light shows, on this player's screen only. Deleting the light ends it. `light solo` does it for everyone, and a later `light solo` or `light unsolo` replaces or ends this one too. The player's game holds only the lights in their own dimension, so a light in another is refused. | 1; 0 with no such light, or one in another dimension. | `/luminary viewsolo lamp1` |
| `viewsolo off` | Every light shows again on the player's screen. It also ends a `light solo` on this player's screen. | 1 | `/luminary viewsolo off` |
| `gizmo` | Says the player's gizmo mode. When their game has not reported it yet, it fails and says so. | 0 `translate`, 1 `rotate`, 2 `scale`; 0 when it fails. | `/luminary gizmo` |
| `gizmo <mode>` | Sets it: `translate`, `rotate` or `scale`. | 1; 0 for an unknown mode. | `/luminary gizmo rotate` |
| `gizmo cycle` | The Cycle gizmo mode key: translate, rotate, scale, then translate again, with a line over the hotbar naming the mode. While the visualiser is on and the light selected in the editor is a point light, which has no aim, rotate is skipped, as with the key. With the visualiser off or no light selected, where the key does nothing, the mode still moves on, rotate included. The reply names the mode it moves to, from the player's last report. Several cycles in one function each move it on, and a `gizmo <mode>` after them sets that mode. | 1 | `/luminary gizmo cycle` |
| `refreshgobos` | The Adv tab's Refresh gobos: reloads the gobo images in the player's own `config/luminary/projectors/`. | 1 | `/luminary refreshgobos` |
| `patcher` | Opens the editor and the shader pack patcher. | 1 | `/luminary patcher` |
| `patcher open` | The same. | 1 | `/luminary patcher open` |
| `patcher close` | Closes the patcher. | 1 | `/luminary patcher close` |
| `patcher toggle` | Opens or closes it. | 1 | `/luminary patcher toggle` |
| `patcher refresh` | Opens the patcher if needed and does what its Refresh button does: looks at the player's shaderpacks folder again and fetches the online patch list again. | 1 | `/luminary patcher refresh` |
| `patcher patch <pack> [replace]` | Opens the patcher if needed, picks the pack and presses Patch. `<pack>` is the file name in the player's shaderpacks folder, with no `/` or `\`, and is the rest of the line, so it needs no quotes even with a space, brackets, an apostrophe, `&` or an accented letter: `Photon_v1.4(1).zip`. A last word `replace`, in any case, is read as `replace`. Quotes still work, with only `replace` allowed after them; the server can't see the player's folder, so a pack whose own name ends in ` replace` needs double quotes: `"Old replace"`. A name that starts with an apostrophe is kept as it is. Without `replace`, a patch already at the output name is asked about in their window, as the button does; with it, it is replaced. The result shows in the patcher window. This runs straight away only when the player types it themselves. Run any other way (a function, a command block, `execute as`, or another operator), nothing is patched: the player's chat says an operator asked to patch the pack, with a [Patch] to click that runs `/luminarypack patch <pack> [replace]`, which they can also type. That patches with no window and says how it went in chat. | 1; 0 for a name that can't be a file name, or a word other than `replace` after a quoted name. | `/luminary patcher patch Photon v1.4.zip replace` |
| `patcher patchselected` | Patches the pack selected in the player's shader pack options, as the Patch Shader Pack key does, without opening the editor. With shaders turned off it patches nothing and the chat line says to turn them on and pick a shader pack first. The online patch list is fetched first, once a session, as opening the patcher does, and the patch starts when it arrives. A selected pack that is already a patch, or holds an old or partial Luminary patch, is patched again from its download, and a patch already at the output name is replaced. The shader pack options are then turned to the patched pack, as the patcher's Patch does. The result shows as a line in the player's chat. This runs straight away only when the player types it themselves. Run any other way, nothing is patched: the player's chat says an operator asked to patch their selected shader pack, with a [Patch] to click that runs `/luminarypack patch`, which they can also type. | 1 | `/luminary patcher patchselected` |
| `gobodesigner` | Opens the editor and the Gobo Designer. | 1 | `/luminary gobodesigner` |
| `gobodesigner open` | The same. | 1 | `/luminary gobodesigner open` |
| `gobodesigner close` | Closes the Gobo Designer. | 1 | `/luminary gobodesigner close` |
| `gobodesigner toggle` | Opens or closes it. | 1 | `/luminary gobodesigner toggle` |
| `gobodesigner clear` | Opens the editor and the Gobo Designer if needed and presses Clear: every cell goes black, which is no light. | 1 | `/luminary gobodesigner clear` |
| `gobodesigner fill <colour>` | Opens them if needed, makes the colour the paint colour and presses Fill, so every cell takes it. Black is no light. | 1; 0 for a colour it can't read. | `/luminary gobodesigner fill #FFFFFF` |
| `gobodesigner save <file> [light]` | Saves the player's canvas as `config/luminary/projectors/<file>.png` on their computer and shares it with the server. The file name can only use letters, digits, `_` and `-`, with no `.png` on the end; any other name is refused. With a light named, it is also put on that light as its gobo; without one, no light changes. A light in another dimension than the player is refused, as their game holds only the lights in their own. The sharing and the gobo change are sent by the player's own game, and the server takes them only from a player with operator permission. Run as a player without it, for example through `execute as`, the command still returns 1 and says it applied the gobo, but only the file on their computer is written: the server gets no image and the light does not change. | 1; 0 for a file name it refuses, with no such light, a locked one, or one in another dimension. | `/luminary gobodesigner save stars lamp1` |
| `mouse` | Says whether the player's mouse is free for Luminary's windows or with the game. | 1 free, 0 with the game. | `/luminary mouse` |
| `mouse free`, `mouse lock`, `mouse toggle` | The Free or lock the mouse key. `free` frees the mouse for Luminary's windows and does nothing while none is on screen, `lock` gives it back to the game, and `toggle` does whichever the key would. The player's game waits until no screen is open, so typed in chat it acts once the chat has closed. Several in one function act in turn, in the order they ran. | 1 | `execute as Steve run luminary mouse lock` |
| `shadowslots` | The numbers behind the Shadow tab's slot line, from the player's game: for point lights, and for directional and area lights, how many cast a shadow now, how many slots there are at the player's Shadow Quality, and how many lights wanted one and got none; and the light selected in their editor when it is one of those. Each game picks its slots every frame, nearest its own camera first, so two players can get different numbers. When their game has not reported them yet, it fails and says so. | How many lights got no slot; 0 when it fails. | `/luminary shadowslots` |

**The patcher and ethrocky.net.** The first time in a session that the patcher opens, or that a
pack is patched without it (the Patch Shader Pack key, `patcher patchselected`, or
`/luminarypack patch` with or without a pack named), the player's game fetches the online patch list
from ethrocky.net, and
`patcher refresh` fetches it again. `/luminarypack repatch` and the automatic repatch of a pack
another build patched never fetch it. A game
started with `-Dluminary.patcher.online=false` never fetches it: it uses the copy saved by an
earlier session, if there is one, and the patches built into Luminary.

## Help: `/luminary help`

Operators, on the server. The forms come from the running server's command tree, so they always
match what it accepts.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `help` | One line for each `/luminary` subcommand, then one each for `/luminarypack patch`, `/luminarypack repatch` and `/luminarypack request`. | How many subcommand lines it printed. | `/luminary help` |
| `help <command>` | Every form of one subcommand, or of a longer path such as `light setcolor`. A leading `/luminary` is allowed. Each word is found with case ignored, so `help light FADEORIGIN` finds `fadeOrigin`. | How many forms it printed; 0 when a word is not found. | `/luminary help light timeline` |

## `/luminarypack`

Any player, on the player's own game only. It needs no permission and can't run in a function, a
command block or the console, so `execute store` can't use it. This table gives the full command,
as it is not under `/luminary`.

`/luminarypack patch` patches a shader pack on the player's own computer, as the Patch Shader Pack
key does. Both forms say how it went in chat, whether the pack was patched or not, and
neither opens the editor or the patcher window. For a pack Luminary can't patch yet the line ends
"request it in the patcher.", as the key's does. A patch an operator asks for with
`/luminary patcher patch` or `patchselected`, without the player typing it, shows in the player's
chat with a [Patch] that runs one of these.

`/luminarypack repatch` patches the selected pack again with the patches Luminary already has, and
never goes online. When the pack in use was patched by another Luminary build, so it shows no
Luminary lights, chat says so once a session with a [Patch again] that runs it with that pack's
name, so a button clicked after another pack was selected patches nothing. With
`/luminarypack autorepatch` on, as it is unless turned off, a pack an older build patched is patched
again by itself instead, once a session, when it is called `X + Luminary` and its download `X` or
`X.zip` is beside it in the shaderpacks folder and Luminary's patches fit that download. Nothing is
fetched for it, shaders reload with the result, and one chat line names the pack and the download.
A pack a newer build patched is never patched again by itself, and a repatch that fails is not
tried again that session: chat offers [Patch again] instead. When the pack is why it wasn't patched
again by itself, that line also says what to do: with no download beside it, or a download that holds
a patch itself, which download to put there; for a download of a release Luminary has no patch for,
the line the patcher gives such a pack, ending "request it in the patcher.", then "The patcher and
/luminarypack patch check online for new patches first."; for a pack the patch list doesn't include,
the patcher's line alone, ending "Refresh the list or request it in the patcher."; and in both cases
no [Patch again]. The setting is
kept in `config/luminary-patcher.json` as `autoRepatch`.

Without Iris, or with shaders off, no Luminary light reaches the world. Once a launch, in a world
that has Luminary lights, chat says the lights need Iris and a shader pack Luminary has patched.

`/luminarypack request` asks for a shader pack to be supported by the patcher, as the patcher
window's request fields do. It sends what you type, with your Luminary and Minecraft versions and
your loader's name, to ethrocky.net, where it is filed as a new issue on
https://ethrocky.net/issues.

| Command | What it does | Returns | Example |
|---|---|---|---|
| `/luminarypack` | Prints how to use `patch`, `repatch`, `autorepatch` and `request`. | 1 | `/luminarypack` |
| `/luminarypack patch` | Patches the pack selected in the shader pack options, as the Patch Shader Pack key does: with shaders turned off it patches nothing and says to turn them on and pick a shader pack first. Otherwise the online patch list is fetched first, once a session, then the pack (or, for a pack that is already a patch or holds an old or partial one, its download) is patched, an earlier patch under the same name is replaced, and the shader pack options are turned to the result. The result shows in chat, and no window opens. | 1 | `/luminarypack patch` |
| `/luminarypack patch <pack> [replace]` | Patches that pack from the player's shaderpacks folder, as the Patch Shader Pack key does, without opening the editor or the patcher. `<pack>` is its file name, in any case; a `+ Luminary` pack's name patches the download it was made from again. It is the rest of the line, so a name with a space, brackets or an apostrophe needs no quotes, such as `Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip`, and a last word `replace`, in any case, is read as `replace`. A pack in the shaderpacks folder whose own name ends in ` replace` is still that pack. Quotes still work, with only `replace` allowed after them. Tab suggests the packs in the shaderpacks folder, then `replace` after a whole name. The online patch list is fetched first, once a session. A pack that holds an old or partial Luminary patch is patched again from its download, found by name, or for a folder renamed after it was patched, by pack and release. Without `replace`, a pack already at the output name is left as it is and chat says to add `replace`; with it, it is replaced. Shaders need not be on. The shader pack options are then turned to the patched pack. The result, or why nothing was patched, is one line in chat. The first patch in a session may come after a line saying new patches are being checked for, and a pack holding an old patch gets a line naming the download patched in its place. For example `Can't patch 'Mystery.zip'. Luminary's patch list doesn't include this pack yet. Refresh the list or request it in the patcher.` | 1, also when chat then says why nothing was patched; 0 for a name that can't be a file name, or a word other than `replace` after a quoted name. | `/luminarypack patch Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip replace` |
| `/luminarypack repatch` | Patches the pack selected in the shader pack options again, as `/luminarypack patch` with no pack does, but only with the patches Luminary already has: its own, and the online patch list saved by an earlier session or fetched earlier in this one. It never goes online, so it works offline. A `+ Luminary` pack is patched again from its download, the earlier patch is replaced, and the shader pack options are turned to the result. For a release those patches don't cover, the line adds that the patcher and `/luminarypack patch` check online for new patches first. | 1, also when chat then says why nothing was patched. | `/luminarypack repatch` |
| `/luminarypack repatch <pack>` | The same, only while `<pack>` is still the pack selected in the shader pack options; otherwise nothing is patched and chat names the pack that is selected. `<pack>` is the rest of the line, as the shader pack options name it, in any case; a name wholly in quotes is read as the game reads one. The [Patch again] in the chat line about a pack another build patched runs this with that pack's name. | 1, also when chat then says why nothing was patched; 0 for a name that can't be a file name. | `/luminarypack repatch "Photon v1.4 + Luminary"` |
| `/luminarypack autorepatch` | Says whether a pack in use that an older Luminary patched is patched again by itself. | 1 when it is on, 0 when off. | `/luminarypack autorepatch` |
| `/luminarypack autorepatch on\|off` | Turns that on or off for this game folder, in `config/luminary-patcher.json`. When the file can't be written, chat says the change lasts until the game closes. | 1 | `/luminarypack autorepatch off` |
| `/luminarypack request` | Prints how to use `request`. | 1 | `/luminarypack request` |
| `/luminarypack request <pack> [version] [note]` | Sends the request. `<pack>` is the pack's name, up to 80 characters. `[version]` is up to 40 characters; use `""` or `-` for a version you don't know. Both need quotes unless they use only letters, digits, `_`, `-`, `.` and `+`, so a space, brackets or an apostrophe need them. `[note]` is the rest of the line, up to 500 characters. Refused for an empty name, the same pack and version already requested this session (with case ignored, and `""`, `-` and `?` counting as the same unknown version), a second request within a minute, or more than 5 in an hour. The same pack with another version can be sent again once the minute has passed. The answer shows in chat when it arrives. | 1 when it is sent; 0 if refused. | `/luminarypack request "Bliss Shaders" v2.1 Lights don't show through glass` |

## What has no command

Every editor control, window button, key and gizmo handle that changes something has a command; the
sections above and the Key bindings table name them. What is left changes nothing outside the
player's own windows:

- the Lights list's filter text, and which tab is open;
- which scene, group or preset is picked in its list, and which key in the Timeline window (their
  commands name the scene, group, preset or key's tick instead);
- where windows sit and how big they are;
- the colour history under Recent colours (a click on one of its swatches is `light setcolor`);
- the Copy Props clipboard (Copy Props then Paste is `light copyprops <source> <target>`, in one step);
- the gobo designer's brush, its paint colour on its own and single cells (`gobodesigner fill` and
  `gobodesigner clear` set every cell at once);
- the Timeline window's preview playhead: its Reset button and dragging on its ruler (playing the
  timeline is `light animation play` and `light animation stop`);
- the Players tab's Player list, which picks whose grade the sliders show (`pp <player>` names the
  player);
- the patcher's pack list, which picks a pack (`patcher patch <pack>` names it), and the Cancel in
  its question about replacing a patch.

Delete Sel., Bulk colour, Bulk brightness and Bulk group act on the lights ticked in the Lights list.
Their commands take one light at a time (`light delete`, `light setcolor`, `light setbrightness`,
`light setgroup`) or a group (`group setcolor`, `group setbrightness`); `editor select add` and
`editor select all` tick the rows for a player who goes on in the editor.

`/luminarypack request` stays a command on the player's own game, not a server command, so that a
server or a function can never make a player's machine post to ethrocky.net.

## Key bindings

Luminary's key bindings are under Luminary in Controls, and a player sets them for their own game.

| Key binding | Before 1.21.11 | From 1.21.11 | Command | What it does |
|---|---|---|---|---|
| Open editor | I | U | `editor toggle` | Opens or closes the editor. Opening it frees the mouse. With the editor up it closes it whoever has the mouse, also after Y or Toggle Pane overlay locked it; only after a click on the world gave the game the mouse does a press free the mouse again instead, and the next one closes it. Held down, it counts once. |
| Open editor (alternate key) | U | none | `editor toggle` | A second key for the editor. Held down, it counts once. On the same key as the editor key, or as the timeline key while you have operator permission, it leaves the press to that key. |
| Toggle light wireframes | V | V | `visualiser toggle` | Shows or hides the light wireframes, on your own screen. |
| Grab selected light | N | N | `light setposition <light> here` | Picks up the light selected in the editor with the gizmo; a second press puts it down. The command puts a light down where it runs, at a fixed point such as three blocks in front of the eyes with `execute as <player> at @s anchored eyes positioned ^ ^ ^3`; Grab instead drags it at its own distance. |
| Cycle gizmo mode | M | M | `gizmo cycle` | Switches the gizmo between move, turn and size. |
| Scene HUD | H | H | `scenehud toggle` | Shows or hides the scene HUD. |
| Timeline window | J | J | `timeline toggle` | Opens the timeline window with the mouse free, as the editor key does, or closes it. Closing it, with the key or its x, gives the mouse back to the game when no other Luminary window is up. Held down, it counts once. On the same keyboard key as Toggle Pane overlay, it takes the press from Toggle Pane overlay while you have operator permission, so Pane doesn't lock the mouse again on it. |
| Patch the selected shader pack | none | none | `patcher patchselected` | Patches the pack selected in the shader pack options, as `/luminarypack patch` does. |
| Free or lock the mouse | Y | Y | `mouse toggle` | Frees the mouse to click in Luminary's windows, the timeline included, or locks it back to the game. It does nothing unless a Luminary window is on screen or the mouse is already Pane's. |

None of these starts on the same key as another, or as a game bind, an Iris key or Pane's key on the
same version, apart from the game's F3 debug keys below. Grab used to start on G, which the game's
Quick Actions key uses from 1.21.6, so it starts on N now. A game folder that saved Grab on G moves it to
N once, when a bind that is not one of the game's F3 debug keys, such as Quick Actions, is on G and no
such bind is on N, and the log says so; a player who puts it back on G keeps it. From 1.21.11, where the game's F3+I is a bind in Controls, a game
folder that saved the editor on I moves it to U once, when no bind but the editor's own keys is on U.
Otherwise the editor stays on I and the log says so.

N works with Ctrl held, so you can grab and put down a light while you sprint or hold Ctrl to snap the
gizmo. Ctrl+Z and Ctrl+Y are the editor's undo and redo while the editor or the timeline window has the
mouse, so Grab put on Z or Y does nothing with Ctrl held there.

Escape, a fixed key, closes the editor as the editor key does (`editor close` from a command), whoever has the mouse: the edit still
open is kept and the mouse goes back to the game. A focused box, an open dialog and an open list or
menu take Escape first, one press each, then the editor closes with the windows opened from it. With
only the timeline up, Escape closes the timeline. While a Luminary window is up Escape never opens the
Game Menu; F3+Escape still pauses as the game does.

**Undo and redo.** Ctrl+Z undoes the editor's edits one at a time, newest first, and Ctrl+Y does them
again; `editor undo` and `editor redo` do the same. A drag, or a run of edits to the same thing a moment apart, is one step. A new edit clears what
Ctrl+Y could still redo, so redo never writes an older edit over a newer one. The history is the
player's own, keeps the last 64 steps and is not saved. It covers every control that changes the
world: the light's properties, Anim presets and tuning, the timeline window's edits and Play/Stop,
Projector Gobo and the gobo designer's apply, link, track and attach, presets (Save, Apply, Delete),
edits to several selected lights, the Scenes and Groups tab buttons, Ambient, the grade sliders and
Reset All, a player's grade, gizmo drags, and making, copying and deleting lights and scenes (a deleted
light or scene comes back through `light restore` or `scene restore`). Deleting more than 64 selected
lights at once makes no step, as the server keeps only the last 64 deleted lights; the dialog says so.
Undoing a delete of both lights of a linked pair brings the link back too. Global Glass Tint and Shadow
Quality are steps too. Scene show controls go back at once: undoing Activate turns the scene off with
no fade, and undoing a fade, flicker or pulse over a scene or group puts each light's level and
animation back. A step over several lights skips locked ones and says how many; a step on one locked
light is refused, as editing it is. A redo is not made when what its undo put back has been changed
since, by a command, a command block or another player: it would write over that change, so what Ctrl+Y
could still redo is cleared, with a notice. Undoing Group Brightness puts each light's level back, but
not the level the group's Toggle turns a dark light back on at: a group that was switched off and is
toggled on after the undo comes back at the Group Brightness level. Left out: the selection, the filter, the tab, the layout, the
visualiser, Range Rings, Cone Visualiser, Solo, Copy Props, TP, Export, Patch Shader Pack and gobo
image files. The sequence's Clear can't be undone, as the order isn't sent to players. An Import
clears the history.

Y also works with Ctrl held while the game has the mouse, so it frees the mouse while you sprint or fly
fast. While the mouse is free, Ctrl+Y is the editor's redo, so Y with Ctrl held never locks the mouse
back; let go of Ctrl, or click the world. Put on the same key as an editor key, the timeline key or Toggle Pane overlay, it
leaves the press to that key, so one press never frees the mouse and locks it again. It keeps the press, and acts as it would
alone, for the timeline key without operator permission, as that key can't open the timeline then and only shows a
message saying so (if you lost permission with the timeline open, that key still closes it). The editor's Global
tab names the key it is on now.

The game's F3 combos use some of the same letters: F3+H, F3+N, and F3+I while the editor is on I, on
every version, and F3+V from 1.21.6. Luminary's keys do nothing while F3 is held, so a press never does both.
From 1.21.11 the combos are binds in Controls, and NeoForge's Controls screen marks the pairs, as it
marks the game's own keys that F3 also uses.

## Pane

The editor's windows are drawn by Pane, the GUI library Luminary uses. Pane registers no commands.
It has one key binding:

| Key binding | Default | What it does |
|---|---|---|
| Toggle Pane overlay | Z | Frees the mouse to click in Pane windows, or locks it back to the game. It does nothing unless a Pane window is on screen or the mouse is already Pane's, so a press in the world never frees the mouse for nothing. |

Z is free of every game and Luminary bind on every version. It used to be P, the game's Social
Interactions key. A key the game has already saved stays as it is, so a game folder that ran an
earlier build keeps P until the bind is reset in Controls. With Ctrl held, Z frees the mouse but never
locks it back, so Ctrl+Z stays an undo in a window, and Z still works while you sprint or fly fast with
Ctrl. While the editor has the mouse, Ctrl+Z is the editor's undo; Ctrl is also the game's Sprint key, so
Z pressed while sprinting there undoes too. Let go of Ctrl, or click the world, to give the mouse back.

It is under Miscellaneous in Controls from 1.21.9 on, and under its own Pane heading before that.

Luminary's own Free or lock the mouse key (Y) does the same for Luminary's windows, and is under
Luminary in Controls. In a game folder where Toggle Pane overlay is still on P, P also opens Social
Interactions; press Reset beside Toggle Pane overlay in Controls to put it back on Z.
With `toggleKey=false` in `config/pane.properties`, Pane registers no key binding at all; the
change applies on the next game start. Inside a Pane window, Tab moves to the next field
(Shift+Tab to the one before) and Escape closes a dialog that can be closed. These are fixed keys,
not key bindings. In Luminary's windows Escape also closes the editor or the timeline once nothing in
them takes it (see Key bindings above).

## Checking functions with Spyglass

Spyglass, the datapack language server, can check and complete Luminary's commands in functions.
How to set it up is in [spyglass/README.md](spyglass/README.md).
