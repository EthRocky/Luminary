# Third-party notices for Luminary's shader pack patch list

This folder is Luminary's online shader pack patch list, `manifest.json`, which Luminary reads from
<https://ethrocky.net/luminary/shaderpacks/v1/manifest.json>. Luminary itself is under the MIT licence.

The list includes no shader pack. Luminary's patcher edits a copy of the pack the player downloaded and
keeps the original as it is. To find the places it edits, each patch in the list quotes a few short
lines of the pack it is for. Those lines belong to the pack's authors, under the pack's own licence, as
set out below. The rest of the list (Luminary's own GLSL and the lines it adds) is Luminary's.

Luminary is not made by, affiliated with or endorsed by any of the authors named here.

## Photon Shaders

Copyright (c) 2021-2025 Benjamin Stott (SixthSurge). Photon Shaders License Agreement.
<https://github.com/sixthsurge/photon>

The Photon patches quote lines from Photon. Its licence, word for word:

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

## MakeUp - Ultra Fast

By Javier Garduño (javiergcim). GNU Lesser General Public License v3.0 (LGPL-3.0).
<https://github.com/javiergcim/MakeUpUltraFast>

Its program files (`.vsh` and `.fsh`) carry the line "Javier Garduño - GNU Lesser General Public License
v3.0", and the pack's `LICENSE`, the LGPL v3, covers the whole pack. The lines the MakeUp patches quote
stay under the LGPL, version 3. The LGPL adds to the GNU General Public License, version 3, so both texts
are beside this file in full:

- `THIRD_PARTY_LGPL-3.0.txt`: the GNU Lesser General Public License, version 3, the pack's own `LICENSE`
  word for word.
- `THIRD_PARTY_GPL-3.0.txt`: the GNU General Public License, version 3, as the Free Software Foundation
  publishes it at <https://www.gnu.org/licenses/gpl-3.0.txt>.

The patches for 9.6, 9.6a and 9.6b change MakeUp. Luminary made these changes in December 2026. Each hunk
in the list names the file it changes and gives the pack's lines and Luminary's side by side. The changed
MakeUp files are under the LGPL, version 3, too.

## Mellow

Copyright (c) 2026 TheCMK. MIT licence. <https://codeberg.org/TheCMK/mellow-shader>

None of the lines the Mellow v3.5 and v3.5.1 patches quote come from the parts of Mellow under other
notices (functions by Luracasmus, Advanced Micro Devices and Damien Seguin under MIT, and one by the
Khronos Group under the Apache License 2.0). Its notice, word for word:

> MIT License
>
> Copyright (c) 2026 TheCMK
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

## Complementary Reimagined and Complementary Unbound

By Complementary Development. The r5.9.3 downloads the patches were made from carry the Complementary
License Agreement 1.7, and the r5.10 and r5.10.1 downloads version 1.8 (`License.txt` in each pack). The
lines each patch quotes stay under the licence of the download it was made from.
<https://modrinth.com/shader/complementary-reimagined>, <https://modrinth.com/shader/complementary-unbound>

## Rethinking Voxels

By gri573, built on Complementary. The r0.1-beta9 download the patch was made from carries the
Complementary License Agreement 1.5 (`License.txt` in the pack). The lines the patch quotes stay under it.
<https://modrinth.com/shader/rethinking-voxels>

## BSL Shaders

By Capt Tatsu. <https://modrinth.com/shader/bsl-shaders> The v10.1.8, v10.1.9 and v10.1.10 downloads the
patches were made from carry no licence file; the lines the patches quote belong to its author.

## Solas Shader

By Septonious. <https://modrinth.com/shader/solas-shader> The v3.9 and v3.10 downloads the patches
were made from carry no licence file; the lines the patches quote belong to its author.

## Bliss

By X0nk, an edit of Chocapic13' Shaders. <https://modrinth.com/shader/bliss-shader> The v2.1.2 download
the patch was made from carries Chocapic13's licence (`LICENSE.md` in the pack), and credits Chocapic13
and the other authors it names in `CREDITS.txt`. The lines the patch quotes stay under that licence.

## Super Duper Vanilla

Copyright (C) 2023 Eldeston. <https://modrinth.com/shader/super-duper-vanilla> 1.3.8 is under the
FlameRender (C) Studios License, version 1.6, and 1.3.9.h and 1.3.9.h2 under the FlameRender Studios
TM License, version 1.8 (`LICENSE` in each pack). The lines the patches quote stay under them.
