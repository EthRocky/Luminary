"""Writes the hunks for one shader pack release by comparing a clean pack with an edited copy of it.
For packs other than Photon, which go out through the online patch list, and any of them built into
the jar too (marked builtIn in packs.json; none is now). Only a release with a manifest of its own in
the jar, photon_patch/<release id>.json, is refused: that is Photon's tool.

    python tools/generate_pack_patch.py <clean zip or folder> <edited folder> <release id>
    python tools/generate_pack_patch.py BSL_v10.1.8.zip run/shaderpacks/BSL-v10.1.8 bsl_v10.1.8

The release must already be listed in shaderpacks/packs.json, with the lines it relies on under
"requires"; each must be in the clean pack word for word.

Output: shaderpacks/hunks/<release id>.json, with every changed line as a find/replace hunk (each
find widened until it matches exactly once in the clean file) and the files only the edited copy
has. Every such file must be byte for byte one of the GLSL files in shaderpacks/, which the jar
carries under photon_patch/files/ for all packs: luminary_core.glsl as shaders/luminary/luminary_core.glsl,
the others under shaders/lib/ (see tools/build_patch_list.py). The
hunks are then applied to the clean text and must rebuild the edited copy exactly, otherwise the
script stops before writing anything.

Then run tools/build_patch_list.py.
"""
import json
import os
import sys
import tempfile
import zipfile

sys.dont_write_bytecode = True   # no __pycache__ left in tools/
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from generate_photon_patch import TEXT, count_of, hunks_for, pack_root, read, walk  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SOURCES = os.path.join(ROOT, 'shaderpacks')
PACKS = os.path.join(SOURCES, 'packs.json')
# Where the jar keeps Photon's own manifests, photon_patch/<release id>.json.
BUILT_IN = os.path.join(ROOT, 'src/main/resources/assets/luminary/photon_patch')


def find_release(release_id):
    with open(PACKS, encoding='utf-8') as f:
        packs = json.load(f)['packs']
    for pack in packs:
        for release in pack.get('releases', []):
            if release['id'] == release_id:
                return pack, release
    raise SystemExit(f'{release_id} is not in shaderpacks/packs.json: add it there first')


def shared_file_for(path):
    """The shaderpacks/*.glsl file this new file is a copy of."""
    data = open(path, 'rb').read().replace(b'\r\n', b'\n')
    for name in sorted(os.listdir(SOURCES)):
        if name.endswith('.glsl'):
            src = open(os.path.join(SOURCES, name), 'rb').read().replace(b'\r\n', b'\n')
            if src == data:
                return name
    return None


def main():
    if len(sys.argv) != 4:
        raise SystemExit(__doc__)
    clean_arg, edited, release_id = sys.argv[1:]
    pack, release = find_release(release_id)
    # Only a release with a manifest of its own in the jar (Photon's) is made by the Photon tool. Any
    # other built-in release comes from shaderpacks/hunks like any other, and tools/build_patch_list.py
    # copies it into the jar's list.
    if release.get('builtIn') and os.path.exists(os.path.join(BUILT_IN, release_id + '.json')):
        raise SystemExit(f'{release_id} has its own manifest in the jar: use tools/generate_photon_patch.py')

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
                raise SystemExit('new file outside shaders/: ' + rel)
            shared = shared_file_for(os.path.join(edited, rel))
            if not shared:
                raise SystemExit(f'{rel} is not a copy of a file in shaderpacks/: put the file there first')
            new_files.append({'path': rel, 'file': shared})

        hunks = []
        for rel in sorted(clean_files & edited_files):
            a, b = os.path.join(clean, rel), os.path.join(edited, rel)
            if open(a, 'rb').read() == open(b, 'rb').read():
                continue
            if not rel.endswith(TEXT):
                raise SystemExit('binary file changed: ' + rel)
            clean_text, edited_text = read(a), read(b)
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

        for req in release.get('requires', []):
            path = os.path.join(clean, req['file'])
            if not os.path.exists(path) or req['text'] not in read(path):
                raise SystemExit(f'required line not in the clean pack: {req["file"]}: {req["text"]!r}')
        for marker in pack['detect']:
            path = os.path.join(clean, marker['file'])
            if not os.path.exists(path) or marker['text'] not in read(path):
                raise SystemExit(f'detect marker not in the clean pack: {marker["file"]}: {marker["text"]!r}')
        for marker in pack.get('exclude', []):
            path = os.path.join(clean, marker['file'])
            if os.path.exists(path) and marker['text'] in read(path):
                raise SystemExit(f'exclude marker found in the clean pack: {marker["file"]}: {marker["text"]!r}')

        out = os.path.join(SOURCES, 'hunks', release_id + '.json')
        os.makedirs(os.path.dirname(out), exist_ok=True)
        with open(out, 'w', encoding='utf-8', newline='\n') as f:
            json.dump({'newFiles': new_files, 'hunks': hunks}, f, indent=1)
            f.write('\n')

    print(f'{release_id}: {len(hunks)} hunks in {len({h["file"] for h in hunks})} files, '
          f'{len(new_files)} new files, rebuilds the edited copy')


if __name__ == '__main__':
    main()
