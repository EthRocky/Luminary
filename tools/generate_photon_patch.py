"""Writes a Photon patch manifest by comparing a clean Photon with an edited copy of it.

    python tools/generate_photon_patch.py <clean zip or folder> <edited folder> <id> "<name>"
    python tools/generate_photon_patch.py photon_v1.4.zip run/shaderpacks/Photon-v1.4 photon_v1.4 "Photon v1.4"

Output goes to src/main/resources/assets/luminary/photon_patch/:
  <id>.json   every changed line as a find/replace hunk. Each find is widened until it matches
              exactly once in the clean file. Also the lines in REQUIRES, and the first and last
              stained glass lines of block.properties, word for word.
  files/...   every .glsl file only the edited copy has. All versions share these, so a change
              here needs testing on the other supported versions too.

The hunks are then applied to the clean text and must rebuild the edited copy exactly, otherwise
the script stops before writing anything. Add the id to PHOTON_MANIFESTS in
src/main/java/net/luminary/patcher/PatchCatalog.java afterwards.

Luminary's own files (luminary.glsl, luminary_post.glsl, the shader library luminary_core.glsl and
shaderpacks/luminary_lights.glsl) must all carry the same LUMINARY_PATCH_GEN, equal to PATCH_GEN in
ShaderPackPatcher.java. The game reads it from a patched pack to tell whether this build patched it.
tools/patch_generations.json keeps the text of those files for each generation, so changing one without
raising the number stops the script. A generation that no player has had yet can be dropped from that
file instead.

Raise the number too when only the hunks change, though nothing here stops you: every release the jar
carries counts as PATCH_GEN, and a saved or online patch list's release of the same id is used in its
place only when the list's "generation" is higher (PatchCatalog.merge). Then run
tools/build_patch_list.py, which stamps every list release with the new number.
"""
import difflib
import filecmp
import hashlib
import json
import os
import re
import shutil
import sys
import tempfile
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, 'src/main/resources/assets/luminary/photon_patch')
TEXT = ('.glsl', '.fsh', '.vsh', '.gsh', '.csh', '.properties', '.lang', '.json')
MAX_CONTEXT = 12

GENERATION = re.compile(r'#[ \t]*define[ \t]+LUMINARY_PATCH_GEN[ \t]+(\d+)')
PATCHER_JAVA = os.path.join(ROOT, 'src/main/java/net/luminary/patcher/ShaderPackPatcher.java')
OTHER_PACKS_GLSL = os.path.join(ROOT, 'shaderpacks/luminary_lights.glsl')
GENERATIONS = os.path.join(ROOT, 'tools/patch_generations.json')

FLOODFILL = 'shaders/include/lighting/lpv/floodfill.glsl'
VOXELS = 'shaders/include/lighting/lpv/voxelization.glsl'
# What luminary.glsl uses from Photon outside the hunks. A release that changes one of these shows as
# not supported, and is not patched by an older manifest whose anchors happen to still fit.
REQUIRES = [
    (FLOODFILL, r'bool is_translucent\(uint block_id\) \{\s*return [^;]*;'),
    (VOXELS, r'const ivec3 voxel_volume_size = ivec3\(VOXEL_VOLUME_SIZE\);'),
    (VOXELS, r'vec3 scene_to_voxel_space\(vec3 scene_pos\)'),
    (VOXELS, r'bool is_inside_voxel_volume\(vec3 voxel_pos\)'),
    ('shaders/world0/deferred4.fsh', r'#define PROGRAM_DEFERRED4'),
    ('shaders/world-1/deferred4.fsh', r'#define PROGRAM_DEFERRED4'),
    ('shaders/world1/deferred4.fsh', r'#define PROGRAM_DEFERRED4'),
    ('shaders/program/d4_deferred_shading.fsh', r'vec3 direction_world'),
    ('shaders/program/d4_deferred_shading.fsh', r'uniform int frameCounter;'),
    ('shaders/include/surface/material.glsl', r'float sss_amount'),
    # Light in the air without the light volume's fog (get_luminary_fog): the fog pass and its uniforms.
    ('shaders/world0/composite.fsh', r'#define PROGRAM_COMPOSITE0'),
    ('shaders/world-1/composite.fsh', r'#define PROGRAM_COMPOSITE0'),
    ('shaders/world1/composite.fsh', r'#define PROGRAM_COMPOSITE0'),
    ('shaders/include/fog/lpv_fog.glsl', r'mat2x3 get_lpv_fog_coefficients\(vec3 position_world\)'),
    ('shaders/program/c0_vl.fsh', r'uniform vec3 cameraPosition;'),
    ('shaders/program/c0_vl.fsh', r'uniform float blindness;'),
    ('shaders/program/c0_vl.fsh', r'uniform float darknessFactor;'),
    # The light volume read with Colored Lights off (luminary_volume_blocklight in blocklight.glsl).
    ('shaders/include/lighting/lpv/blocklight.glsl', r'vec3 read_lpv_linear\(vec3 pos\)'),
    ('shaders/include/lighting/lpv/blocklight.glsl', r'float lpv_distance_fade\(vec3 scene_pos\)'),
    # The ambient override on far glass and ice Distant Horizons draws.
    ('shaders/program/dh_water.fsh', r'uniform vec3 cameraPosition;'),
    ('shaders/program/dh_water.fsh', r'vec3 world_pos = scene_pos \+ cameraPosition;'),
]


def read(path):
    with open(path, encoding='utf-8', newline='') as f:
        return f.read().replace('\r\n', '\n')


def count_of(text, find):
    """Counts overlapping matches, the way the patcher does."""
    count, i = 0, text.find(find)
    while i >= 0:
        count += 1
        i = text.find(find, i + 1)
    return count


def walk(root):
    found = set()
    for folder, _, names in os.walk(root):
        for name in names:
            found.add(os.path.relpath(os.path.join(folder, name), root).replace(os.sep, '/'))
    return found


def pack_root(folder):
    """A zip may wrap everything in one folder. The pack root is the folder holding shaders/."""
    if os.path.isdir(os.path.join(folder, 'shaders')):
        return folder
    children = os.listdir(folder)
    if len(children) == 1 and os.path.isdir(os.path.join(folder, children[0], 'shaders')):
        return os.path.join(folder, children[0])
    raise SystemExit('no shaders folder in ' + folder)


def hunks_for(rel, clean_text, edited_text):
    a, b = clean_text.split('\n'), edited_text.split('\n')
    hunks = []
    matcher = difflib.SequenceMatcher(None, a, b, autojunk=False)
    for tag, i1, i2, j1, j2 in matcher.get_opcodes():
        if tag == 'equal':
            continue
        for ctx in range(1, MAX_CONTEXT):
            f1, f2 = max(0, i1 - ctx), min(len(a), i2 + ctx)
            block = '\n'.join(a[f1:f2])
            if block and count_of(clean_text, block) == 1:
                hunks.append({'file': rel, 'find': a[f1:f2],
                              'replace': a[f1:i1] + b[j1:j2] + a[i2:f2]})
                break
        else:
            raise SystemExit(f'no unique anchor for {rel} line {i1 + 1}')
    return hunks


def required_lines(clean):
    requires = []
    for rel, pattern in REQUIRES:
        path = os.path.join(clean, rel)
        match = re.search(pattern, read(path)) if os.path.exists(path) else None
        if not match:
            raise SystemExit(f'{rel} no longer has {pattern}. luminary.glsl relies on it: '
                             'update luminary.glsl and REQUIRES for this release.')
        requires.append({'file': rel, 'text': match.group(0)})
    return requires


def check_tint_ids(edited):
    """The seed in luminary.glsl has to pass the same voxels the floodfill it is patched into passes with a
    tint: the glass ids and the ids the patch stores panes at. The patch may correct Photon's own glass
    range (it does for v1.4), so this reads the edited copy."""
    found = re.search(REQUIRES[0][1], read(os.path.join(edited, FLOODFILL)))
    line = found.group(0) if found else '(no is_translucent in the edited ' + FLOODFILL + ')'
    ids = re.search(r'(\d+)u <= block_id && block_id < (\d+)u', line)
    if not ids:
        raise SystemExit('cannot read the glass ids from: ' + line)
    # The patch puts stained glass panes into the light volume with the same range (voxelization.glsl).
    vox = read(os.path.join(edited, VOXELS))
    for name in ('is_light_tinting_block', 'keeps_id'):
        pair = re.search(r'bool %s = (\d+)u <= block_id && block_id < (\d+)u;' % name, vox)
        if not pair or pair.groups() != ids.groups():
            raise SystemExit(f'{VOXELS}: {name} must use the floodfill\'s glass ids {ids.group(1)}-{ids.group(2)}, '
                             f'found {pair.groups() if pair else "none"}')
    # Panes are stored shifted into a free id range, which the floodfill reads as a pane.
    shift = re.search(r'if \(keeps_id && !vertex_at_grid_corner\) block_id \+= (\d+)u;', vox)
    flood = read(os.path.join(edited, FLOODFILL))
    pane = re.search(r'bool luminary_is_pane\(uint block_id\) \{\s*return (\d+)u <= block_id && block_id < (\d+)u;', flood)
    if not shift or not pane:
        raise SystemExit('the pane shift in voxelization.glsl or luminary_is_pane in floodfill.glsl is missing')
    s, first, end = int(shift.group(1)), int(ids.group(1)), int(ids.group(2))
    if (first + s, end + s) != (int(pane.group(1)), int(pane.group(2))) or end + s > 128:
        raise SystemExit(f'panes are shifted by {s} to {first + s}-{end + s} but luminary_is_pane reads '
                         f'{pane.group(1)}-{pane.group(2)} (and must stay below 128)')
    if 'int(block_id) - %d' % (first + s) not in flood:
        raise SystemExit(f'get_tint must read a pane\'s colour row as block_id - {first + s}')
    # luminary.glsl's seed takes one range, so it runs from the first glass id to the last pane id. What
    # lies between the two is checked in check_pane_ids_free.
    csh = read(os.path.join(edited, 'shaders/program/lpv/floodfill.csh'))
    seed_first = re.search(r'#define LUMINARY_TINT_ID_FIRST (\d+)u', csh)
    seed_end = re.search(r'#define LUMINARY_TINT_ID_END (\d+)u', csh)
    used = (int(seed_first.group(1)), int(seed_end.group(1))) if seed_first and seed_end else (64, 80)
    if used != (first, end + s):
        raise SystemExit(f'the floodfill passes glass ids {first}-{end - 1} and panes {first + s}-{end + s - 1}, '
                         f'but luminary.glsl is given {used[0]}-{used[1] - 1}: define LUMINARY_TINT_ID_FIRST '
                         f'{first}u and LUMINARY_TINT_ID_END {end + s}u in floodfill.csh.')
    return first, end, first + s, end + s


def check_pane_ids_free(clean, edited, ids):
    """The ids panes are moved to must be ids the pack's block.properties gives no block. The ids between
    the glass and the panes are inside the seed's range too, so each must be either unused or one the
    voxelization never stores (is_transparent_block)."""
    text = read(os.path.join(clean, 'shaders/block.properties'))
    for n in range(ids[2], ids[3]):
        if re.search(r'^block\.%d\s*=' % (10000 + n), text, re.M):
            raise SystemExit(f'block.properties uses block id {n}, which the patch stores panes at')
    vox = read(os.path.join(edited, VOXELS))
    found = re.search(r'bool is_transparent_block\s*=(.*?);', vox, re.S)
    never_stored = {int(n) for n in re.findall(r'block_id == (\d+)u', found.group(1))} if found else set()
    for n in range(ids[1], ids[2]):
        if re.search(r'^block\.%d\s*=' % (10000 + n), text, re.M) and n not in never_stored:
            raise SystemExit(f'block id {n} lies between the glass and the panes, so Luminary\'s seed would let '
                             f'light through it, but block.properties gives it a block the light volume stores')


def tint_requires(clean, ids):
    """The ids are only glass because block.properties says so. Pin its first and last tinting line, so a
    release that renumbers the glass there is not patched by a manifest built for these ids."""
    rel = 'shaders/block.properties'
    text = read(os.path.join(clean, rel))
    out = []
    for n in (ids[0], ids[1] - 1):
        line = re.search(r'^block\.%d = [^\n]*stained_glass_pane[^\n]*$' % (10000 + n), text, re.M)
        if not line:
            raise SystemExit(f'{rel} has no stained glass line for block id {n}')
        out.append({'file': rel, 'text': line.group(0)})
    return out


def check_generation(edited, new_files):
    """Stops unless every Luminary file has the same LUMINARY_PATCH_GEN as PATCH_GEN in the patcher, and
    the files are the text recorded for that generation (which is recorded the first time it is seen)."""
    texts = {os.path.basename(rel): read(os.path.join(edited, rel)) for rel in new_files
             if 'luminary' in os.path.basename(rel)}
    texts['luminary_lights.glsl'] = read(OTHER_PACKS_GLSL)
    found = {}
    for name, text in texts.items():
        m = GENERATION.search(text)
        if not m:
            raise SystemExit(f'{name} has no #define LUMINARY_PATCH_GEN')
        found[name] = int(m.group(1))
    if len(set(found.values())) != 1:
        raise SystemExit(f'LUMINARY_PATCH_GEN differs between the files: {found}')
    gen = next(iter(found.values()))
    java = re.search(r'PATCH_GEN = (\d+);', read(PATCHER_JAVA))
    if not java or int(java.group(1)) != gen:
        raise SystemExit(f'the GLSL is generation {gen} but ShaderPackPatcher.PATCH_GEN is '
                         f'{java.group(1) if java else "missing"}: make them the same')
    digest = {name: hashlib.sha256(text.encode('utf-8')).hexdigest() for name, text in sorted(texts.items())}
    record = json.load(open(GENERATIONS, encoding='utf-8')) if os.path.exists(GENERATIONS) else {}
    known = record.get(str(gen))
    if known is None:
        record[str(gen)] = digest
        with open(GENERATIONS, 'w', encoding='utf-8', newline='\n') as f:
            json.dump(record, f, indent=1, sort_keys=True)
            f.write('\n')
        print(f'recorded generation {gen} in tools/patch_generations.json')
    elif known != digest:
        changed = ', '.join(sorted(n for n in digest if known.get(n) != digest[n]))
        raise SystemExit(f'{changed} changed since generation {gen} was recorded. Raise LUMINARY_PATCH_GEN in '
                         f'every Luminary file and PATCH_GEN in ShaderPackPatcher.java. If no one has had generation '
                         f'{gen} yet, remove it from tools/patch_generations.json instead.')


def main():
    if len(sys.argv) != 5:
        raise SystemExit(__doc__)
    clean_arg, edited, manifest_id, name = sys.argv[1:]

    with tempfile.TemporaryDirectory() as tmp:
        if os.path.isdir(clean_arg):
            clean = pack_root(clean_arg)
        else:
            with zipfile.ZipFile(clean_arg) as z:
                z.extractall(tmp)
            clean = pack_root(tmp)

        clean_files, edited_files = walk(clean), walk(edited)
        missing = sorted(clean_files - edited_files)
        if missing:
            raise SystemExit('files missing from the edited copy: ' + ', '.join(missing[:10]))
        new_files = []
        for rel in sorted(edited_files - clean_files):
            if not rel.startswith('shaders/'):
                print('ignored, not under shaders/:', rel)
            elif rel.endswith('.glsl'):
                new_files.append(rel)
            else:
                raise SystemExit('new file that is not .glsl, remove it from the edited copy: ' + rel)

        hunks = []
        for rel in sorted(clean_files & edited_files):
            if filecmp.cmp(os.path.join(clean, rel), os.path.join(edited, rel), shallow=False):
                continue
            if not rel.endswith(TEXT):
                raise SystemExit('binary file changed: ' + rel)
            clean_text, edited_text = read(os.path.join(clean, rel)), read(os.path.join(edited, rel))
            if clean_text != edited_text:   # line endings alone are not a change
                hunks += hunks_for(rel, clean_text, edited_text)
        if not hunks:
            raise SystemExit('the edited copy has no edits: ' + edited)

        # The patcher works hunk by hunk on the running text, so this does too.
        for rel in sorted({h['file'] for h in hunks}):
            text = read(os.path.join(clean, rel))
            for h in (h for h in hunks if h['file'] == rel):
                find, replace = '\n'.join(h['find']), '\n'.join(h['replace'])
                if count_of(text, find) != 1:
                    raise SystemExit(f'{rel}: a hunk stops matching once the one before it is applied')
                text = text.replace(find, replace)
            if text != read(os.path.join(edited, rel)):
                raise SystemExit('hunks do not rebuild ' + rel)

        requires = required_lines(clean)
        ids = check_tint_ids(edited)
        check_pane_ids_free(clean, edited, ids)
        requires += tint_requires(clean, ids)
        check_generation(edited, new_files)

        for rel in new_files:
            dst = os.path.join(OUT, 'files', rel)
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            if os.path.exists(dst) and read(dst) != read(os.path.join(edited, rel)):
                print('changed shared file, retest the other versions:', rel)
            shutil.copyfile(os.path.join(edited, rel), dst)

        manifest = {'name': name, 'requires': requires, 'newFiles': new_files, 'hunks': hunks}
        with open(os.path.join(OUT, manifest_id + '.json'), 'w', encoding='utf-8', newline='\n') as f:
            json.dump(manifest, f, indent=1)
            f.write('\n')

    print(f'{manifest_id}: {len(hunks)} hunks, {len(requires)} required lines, {len(new_files)} new files, '
          'rebuilds the edited copy')


if __name__ == '__main__':
    main()
