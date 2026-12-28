# Third-party notices

Luminary itself is under the MIT licence (`LICENSE` in the repository, `LICENSE_luminary` in each jar).

Luminary includes no shader pack. Its patcher edits a copy of the pack the player downloaded and keeps
the original as it is. To find the places it edits, a patch file quotes a few short lines of the pack it
is for. Those lines belong to the pack's authors, under the pack's own licence.

Luminary is not made by, affiliated with or endorsed by any of the authors named here.

Every Luminary jar carries the patch files for one pack, Photon, under `assets/luminary/photon_patch/`
(`photon_v1.4.json` and `photon_v1.2.json`), with Photon's licence beside them, word for word. The
patches for every other pack are only in Luminary's online patch list, which ethrocky.net serves at
<https://ethrocky.net/luminary/shaderpacks/v1/manifest.json>. The notices those patches need are in
`THIRD_PARTY_NOTICES.md` beside the list, with the full texts of the licences that ask for them.

## Photon Shaders

Copyright (c) 2021-2025 Benjamin Stott (SixthSurge). Photon Shaders License Agreement.
<https://github.com/sixthsurge/photon>

The Photon patch files are in every Luminary jar, under `assets/luminary/photon_patch/`, with a copy of
this licence as `photon_shaders_license.txt`:

> Photon Shaders License Agreement
>
> Copyright © 2021-2025 Benjamin Stott ("SixthSurge")
>
> All rights reserved unless otherwise explicitly stated.
>
> Any person obtaining a copy of this software package ("Photon Shaders") may:
> - Use Photon Shaders, including for commercially published screenshots and videos.
> - Modify Photon Shaders for personal use.
> - Examine and learn from Photon Shaders's source code.
> - Redistribute modified or unmodified portions of Photon Shaders with the following exceptions:
>     - You may not redistribute Photon Shaders or derivative works on platforms that provide direct or indirect monetary compensation to creators (e.g. Modrinth, CurseForge) without my explicit written permission.
>     - You may not demand money in exchange for copies of Photon Shaders or derivative works without my explicit written permission.
> - Redistribute Photon Shaders as part of a (commercial) Modpack.
>
> This license document is to be included in all substantial copies of Photon Shaders.
>
> PHOTON SHADERS IS PROVIDED “AS IS”, WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH PHOTON SHADERS OR THE USE OR OTHER DEALINGS IN PHOTON SHADERS.

## Other packs in the online patch list

The online patch list has patches for MakeUp - Ultra Fast, Mellow, Complementary Reimagined and
Unbound, BSL, Solas, Bliss, Rethinking Voxels and Super Duper Vanilla. The lines quoted from each belong
to its authors, under that pack's own terms. None of them are in the jars. The list says which of the
patches are offered to players and which are still in testing.

### MakeUp - Ultra Fast

By Javier Garduño (javiergcim). GNU Lesser General Public License v3.0 (LGPL-3.0).
<https://github.com/javiergcim/MakeUpUltraFast>

The lines quoted from MakeUp - Ultra Fast are in Luminary's online patch list. They stay under the
LGPL, version 3. The list carries the pack's own `LICENSE` (the LGPL v3, word for word) beside it as
`THIRD_PARTY_LGPL-3.0.txt`, and the GNU General Public License, version 3, that it builds on as
`THIRD_PARTY_GPL-3.0.txt`. In the repository they are the files of the same names beside this one and in
`site/luminary/shaderpacks/v1/`.

### Mellow

Copyright (c) 2026 TheCMK. MIT licence. <https://codeberg.org/TheCMK/mellow-shader>

The lines quoted from Mellow are in Luminary's online patch list. None of them come from the parts of
Mellow under other notices (functions by Luracasmus, Advanced Micro Devices and Damien Seguin under MIT,
and one by the Khronos Group under the Apache License 2.0). Its MIT notice is beside the list, in
`THIRD_PARTY_NOTICES.md`, word for word.

## IRL-editor

The idea of light shadows was inspired by IRL-editor by qualet (https://github.com/quaIett/irl-editor). None of their code is used in Luminary.
