"""Builds the online shader pack patch list that ethrocky.net serves at
https://ethrocky.net/luminary/shaderpacks/v1/manifest.json (format: docs/SHADERPACK-MANIFEST.md),
and the jar's own list of built-in packs other than Photon.

    python tools/build_patch_list.py [--date YYYY-MM-DD] [--signed]

Reads shaderpacks/packs.json (packs, releases, status), shaderpacks/hunks/<release id>.json (from
tools/generate_pack_patch.py), the shared GLSL in shaderpacks/, and, for Photon's releases,
src/main/resources/assets/luminary/photon_patch/<id>.json. Writes
site/luminary/shaderpacks/v1/manifest.json, which the site publishes once it is signed, and
photon_patch/built_in_packs.json, which goes in the jar.

A release marked "builtIn" is carried by the jar, so it patches with no online list. It must be
live. Photon's built-in releases are their own manifests, photon_patch/<id>.json, made by
tools/generate_photon_patch.py and listed in PatchCatalog. Any other pack's built-in releases are
written to photon_patch/built_in_packs.json (PatchCatalog.BUILT_IN_LIST), in the online list's own
format, with the pack's detect, exclude and patchedFiles. None is built in now, so that file holds
"packs": []. Every release, built in or not, also goes in the online list.

BRIDGE and LIBRARY are read from PatchCatalog.java and PATCH_GEN from ShaderPackPatcher.java, so the
list always matches the Java it is for. Every release is stamped with "patchVersion": PATCH_GEN, which
must match the LUMINARY_PATCH_GEN of Luminary's GLSL (shaderpacks/luminary_lights.glsl, the shader
library shaderpacks/luminary_core.glsl and the jar's copies), or this stops. A list release with the id
of a release a jar carries replaces the jar's copy only when its patch version is higher than that
jar's PATCH_GEN; otherwise the jar's own is used. So an older saved or online list never brings back an
older patch, and a fix for a built-in release goes out through the list only with a higher patch
version: give that release "patchVersion" in packs.json, at least PATCH_GEN (it goes in the online list
only; the jar's copy always says PATCH_GEN). Lists written before this called it "generation", and
Luminary still reads that from them; this tool writes only "patchVersion".

Every release also gets "library": the lowest API level of Luminary's shader library
(PatchCatalog.LIBRARY, #define LUMINARY_LIBRARY in luminary_core.glsl) its hunks call. It is LIBRARY
unless packs.json gives the release a lower "library". A Luminary with a lower LIBRARY leaves the
release out. A release that uses the shader library (its hunks or files name luminary_core.glsl) gets
the library in its newFiles, as the file the jar carries at shaders/luminary/luminary_core.glsl. Photon's
own manifests must list it themselves, or this stops: a jar uses its own manifest, not the list's.

The same checks Luminary makes when it reads the list are made here first, so a list that would be
refused in game never gets written.

New files: shaderpacks/<name> is bundled as photon_patch/files/shaders/lib/<name>, and
shaderpacks/luminary_core.glsl as photon_patch/files/shaders/luminary/luminary_core.glsl; each pair
must match. A release whose shared file the jar doesn't carry as it is in shaderpacks/ gets the text in
the list instead, with its sha256 beside it in the release. Luminary takes that text from an unsigned
list only for a testing release read with the testing property, and from a signed release whatever its
status. So such text in a live release needs --signed, which says the list will be signed with
tools/SignPatchList.java before it is published; without it this stops.

This tool never signs, and a rebuilt list carries no signatures: sign it after every build.
"""
import datetime
import hashlib
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SOURCES = os.path.join(ROOT, 'shaderpacks')
BUILT_IN = os.path.join(ROOT, 'src/main/resources/assets/luminary/photon_patch')
OUT = os.path.join(ROOT, 'site/luminary/shaderpacks/v1/manifest.json')
# The jar's list of built-in packs other than Photon (PatchCatalog.BUILT_IN_LIST).
JAR_LIST_NAME = 'built_in_packs'
JAR_LIST = os.path.join(BUILT_IN, JAR_LIST_NAME + '.json')
# Where the jar carries the shared GLSL from shaderpacks/, under photon_patch/files/.
SHARED_BUNDLED = 'shaders/lib/'
# Luminary's shader library: its name in shaderpacks/ and its path in the jar and in every patched pack
# (PatchCatalog.CORE_FILE).
CORE_NAME = 'luminary_core.glsl'
CORE_PATH = 'shaders/luminary/luminary_core.glsl'

CATALOG_JAVA = os.path.join(ROOT, 'src/main/java/net/luminary/patcher/PatchCatalog.java')
PATCHER_JAVA = os.path.join(ROOT, 'src/main/java/net/luminary/patcher/ShaderPackPatcher.java')
GLSL_GEN = re.compile(r'#[ \t]*define[ \t]+LUMINARY_PATCH_GEN[ \t]+(\d+)')
GLSL_LIBRARY = re.compile(r'#[ \t]*define[ \t]+LUMINARY_LIBRARY[ \t]+(\d+)')
# Luminary's GLSL, which must all carry PATCH_GEN: the shared file and the jar's three, plus the shader
# library and its jar copy once they exist.
GLSL_FILES = [os.path.join(SOURCES, 'luminary_lights.glsl')] + [os.path.join(BUILT_IN, 'files', rel) for rel in (
    'shaders/lib/luminary_lights.glsl', 'shaders/include/lighting/lpv/luminary.glsl',
    'shaders/include/post_processing/luminary_post.glsl')]
CORE_FILES = [os.path.join(SOURCES, CORE_NAME), os.path.join(BUILT_IN, 'files', CORE_PATH)]
STATUSES = {'live', 'testing', 'review', 'withdrawn'}
ID = re.compile(r'[a-z0-9][a-z0-9._-]{0,63}$')
PATH = re.compile(r'[A-Za-z0-9_./-]+$')
HUNK_TYPES = {'glsl', 'fsh', 'vsh', 'gsh', 'csh', 'tcs', 'tes', 'properties', 'lang'}
NEW_FILE_TYPES = {'glsl', 'fsh', 'vsh', 'gsh', 'csh', 'tcs', 'tes'}
# --signed: the list will be signed before it is published, so a live release may carry its own text.
SIGNED = '--signed' in sys.argv


def safe_path(p, types):
    if not isinstance(p, str) or len(p) > 200 or not p.startswith('shaders/') or not PATH.match(p):
        return False
    if any(part in ('', '.', '..') for part in p.split('/')):
        return False
    return types is None or p.rsplit('.', 1)[-1].lower() in types


def lines_of(text):
    return text.replace('\r\n', '\n').split('\n')


def sha256(text):
    return hashlib.sha256(text.encode('utf-8')).hexdigest()


def load_json(path):
    with open(path, encoding='utf-8') as f:
        return json.load(f)


def read_text(path):
    with open(path, encoding='utf-8', newline='') as f:
        return f.read().replace('\r\n', '\n')


def write_json(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8', newline='\n') as f:
        json.dump(data, f, indent=1, ensure_ascii=False)
        f.write('\n')


def java_int(path, name):
    """A 'static final int NAME = N;' from a Java source file, so the list follows the Java."""
    found = re.search(r'\bstatic\s+final\s+int\s+' + name + r'\s*=\s*(\d+)\s*;', read_text(path))
    if not found:
        raise SystemExit(f'no {name} in {os.path.relpath(path, ROOT)}')
    return int(found.group(1))


def bundled_name(name):
    """Where the jar carries shaderpacks/<name>, under photon_patch/files/."""
    return CORE_PATH if name == CORE_NAME else SHARED_BUNDLED + name


def shared_new_file(release, nf, files):
    """A new file for a release that isn't one of Photon's own manifests. It names the jar's copy of
    the shared GLSL when the jar carries that file as it is in shaderpacks/. Otherwise the text goes in
    the list, with its sha256 in the release too (a signature covers the release, not the shared
    table), which only a testing release may do in an unsigned list."""
    source = os.path.join(SOURCES, nf['file'])
    if not os.path.exists(source):
        raise SystemExit(f'{release["id"]}: shaderpacks/{nf["file"]} is missing')
    text = read_text(source)
    bundled = bundled_name(nf['file'])
    jar = os.path.join(BUILT_IN, 'files', bundled)
    if os.path.exists(jar) and read_text(jar) == text:
        return {'path': nf['path'], 'bundled': bundled}
    why = 'is not in the jar' if not os.path.exists(jar) else 'differs from the jar copy'
    if release['status'] != 'testing' and not SIGNED:
        raise SystemExit(f'{release["id"]}: shaderpacks/{nf["file"]} {why} ({os.path.relpath(jar, ROOT)}). '
                         'Copy it there, or build with --signed and sign the list with tools/SignPatchList.java: '
                         'in an unsigned list only a testing release may carry its own text.')
    note = 'testing only' if release['status'] == 'testing' and not SIGNED else 'the list must be signed'
    print(f'{release["id"]}: shaderpacks/{nf["file"]} {why}, so its text goes in the list ({note})')
    files[nf['file']] = {'sha256': sha256(text), 'lines': lines_of(text)}
    return {'path': nf['path'], 'file': nf['file'], 'sha256': sha256(text)}


def patch_generation():
    """PATCH_GEN from ShaderPackPatcher.java, once every Luminary GLSL file is checked to carry it."""
    gen = java_int(PATCHER_JAVA, 'PATCH_GEN')
    for path in GLSL_FILES + [p for p in CORE_FILES if os.path.exists(p)]:
        found = GLSL_GEN.search(read_text(path)) if os.path.exists(path) else None
        if not found or int(found.group(1)) != gen:
            raise SystemExit(f'{os.path.relpath(path, ROOT)} is patch version {found.group(1) if found else "none"} '
                             f'but ShaderPackPatcher.PATCH_GEN is {gen}: make them the same')
    return gen


def library_level():
    """LIBRARY from PatchCatalog.java, once the shader library, where there is one, is checked to say
    the same in #define LUMINARY_LIBRARY."""
    library = java_int(CATALOG_JAVA, 'LIBRARY')
    for path in CORE_FILES:
        if not os.path.exists(path):
            continue
        found = GLSL_LIBRARY.search(read_text(path))
        if not found or int(found.group(1)) != library:
            raise SystemExit(f'{os.path.relpath(path, ROOT)} says LUMINARY_LIBRARY {found.group(1) if found else "none"} '
                             f'but PatchCatalog.LIBRARY is {library}: make them the same')
    return library


def release_generation(release, gen):
    """The patch version a release goes in the online list with: PATCH_GEN, or a higher one packs.json
    gives it as "patchVersion" ("generation" in older copies of packs.json), so a fix to a release the
    jar carries is used in place of the jar's copy."""
    g = release.get('patchVersion', release.get('generation', gen))
    # Luminary reads a patch version of up to six digits and anything else as none (PatchListParser), so
    # a bigger number would quietly lose to the jar's copy.
    if not isinstance(g, int) or isinstance(g, bool) or g < gen or g > 999999:
        raise SystemExit(f'{release["id"]}: patchVersion {g!r} in packs.json must be a whole number from '
                         f'PATCH_GEN ({gen}) to 999999; leave it out to use PATCH_GEN')
    return g


def release_library(release, library):
    """The library level a release goes in the list with: LIBRARY, or a lower one packs.json gives it,
    for a release whose hunks call nothing newer, so older Luminary builds can use it too."""
    lib = release.get('library', library)
    if not isinstance(lib, int) or isinstance(lib, bool) or lib < 1 or lib > library:
        raise SystemExit(f'{release["id"]}: library {lib!r} in packs.json must be a whole number from 1 to '
                         f'PatchCatalog.LIBRARY ({library}); leave it out to use LIBRARY')
    return lib


def own_manifest(rid):
    """True when the jar has a manifest of its own for this release, as Photon's are."""
    return os.path.exists(os.path.join(BUILT_IN, rid + '.json'))


def built_in_release(release):
    m = load_json(os.path.join(BUILT_IN, release['id'] + '.json'))
    for rel in m['newFiles']:
        if not os.path.exists(os.path.join(BUILT_IN, 'files', rel)):
            raise SystemExit(f'{release["id"]}: bundled file missing: {rel}')
    # A string names a file the jar carries, so the list doesn't repeat Luminary's own GLSL.
    return m['requires'], list(m['newFiles']), m['hunks']


def new_file_text(nf, files):
    """The text a new file entry puts in a pack, to see whether it calls the shader library."""
    if isinstance(nf, str):
        path = os.path.join(BUILT_IN, 'files', nf)
    elif 'bundled' in nf:
        path = os.path.join(BUILT_IN, 'files', nf['bundled'])
    else:
        return '\n'.join(files.get(nf.get('file'), {}).get('lines', nf.get('lines', [])))
    return read_text(path) if os.path.exists(path) else ''


def with_core(release, new_files, hunks, files, own):
    """new_files with the shader library first when the hunks or the other files name it and it isn't
    there yet, as shared_new_file gives it. Photon's own manifests must list it themselves: a jar uses
    its own manifest, not the list's copy of the same patch version, so this stops for one that doesn't."""
    paths = [nf if isinstance(nf, str) else nf['path'] for nf in new_files]
    if CORE_PATH in paths:
        return new_files
    uses = any(CORE_NAME in line for h in hunks for line in h['replace']) \
        or any(CORE_NAME in new_file_text(nf, files) for nf in new_files)
    if not uses:
        return new_files
    if own:
        # The list's release has the same patch version as the jar's, so PatchCatalog.merge keeps the
        # jar's manifest; adding the library here would only fix the list's copy, which no jar uses.
        raise SystemExit(f'{release["id"]}: photon_patch/{release["id"]}.json uses the shader library without '
                         f'listing {CORE_PATH} in newFiles, so a jar built from it patches a pack that lacks an '
                         f'included file. Run tools/generate_photon_patch.py again from the edited Photon copy, '
                         f'with {CORE_PATH} in it, so the manifest lists the library.')
    return [shared_new_file(release, {'path': CORE_PATH, 'file': CORE_NAME}, files)] + new_files


def pack_entry(pack, versions):
    """A pack as the list writes it, with the releases given."""
    out = {'id': pack['id'], 'name': pack['name']}
    if pack.get('modrinth'):
        out['modrinth'] = pack['modrinth']
    if pack.get('page'):
        out['page'] = pack['page']
    out['detect'] = pack['detect']
    if pack.get('exclude'):
        out['exclude'] = pack['exclude']
    if pack.get('patchedFiles'):
        out['patchedFiles'] = pack['patchedFiles']
    out['versions'] = versions
    return out


def main():
    date = datetime.date.today().isoformat()
    if '--date' in sys.argv:
        date = sys.argv[sys.argv.index('--date') + 1]
    gen = patch_generation()
    bridge = java_int(CATALOG_JAVA, 'BRIDGE')
    library = library_level()
    spec = load_json(os.path.join(SOURCES, 'packs.json'))
    files, packs, jar_packs, seen_packs = {}, [], [], set()

    for pack in spec['packs']:
        if not ID.match(pack['id']) or pack['id'] in seen_packs:
            raise SystemExit('bad or repeated pack id: ' + pack['id'])
        seen_packs.add(pack['id'])
        if not pack.get('detect'):
            raise SystemExit(pack['id'] + ': no detect markers')
        if 'versions' in pack and 'releases' not in pack:
            raise SystemExit(pack['id'] + ': packs.json lists the releases of a pack under "releases", not "versions"')
        for marker in pack['detect'] + pack.get('exclude', []):
            if not safe_path(marker['file'], None) or len(marker['text']) < 4:
                raise SystemExit(f'{pack["id"]}: bad detect or exclude marker {marker}')
        versions, jar_versions, seen = [], [], set()
        for release in pack.get('releases', []):
            rid = release['id']
            if not ID.match(rid) or rid in seen:
                raise SystemExit(f'{pack["id"]}: bad or repeated release id {rid}')
            seen.add(rid)
            if rid == JAR_LIST_NAME:
                raise SystemExit(f'{rid}: that id is the jar list\'s own file name, pick another')
            if release['status'] not in STATUSES:
                raise SystemExit(f'{rid}: unknown status {release["status"]}')
            built_in = bool(release.get('builtIn'))
            # The jar reads only live releases from its own list, so anything else marked builtIn
            # would quietly not be in the game.
            if built_in and release['status'] != 'live':
                raise SystemExit(f'{rid}: builtIn needs status live, not {release["status"]}')
            own = built_in and own_manifest(rid)
            if own:
                requires, new_files, hunks = built_in_release(release)
            else:
                path = os.path.join(SOURCES, 'hunks', rid + '.json')
                if not os.path.exists(path):
                    raise SystemExit(f'{rid}: no hunks yet, run tools/generate_pack_patch.py')
                generated = load_json(path)
                requires, hunks = release.get('requires', []), generated['hunks']
                new_files = [shared_new_file(release, nf, files) for nf in generated['newFiles']]
            new_files = with_core(release, new_files, hunks, files, own)
            for h in hunks:
                if not safe_path(h['file'], HUNK_TYPES) or not '\n'.join(h['find']):
                    raise SystemExit(f'{rid}: bad hunk for {h["file"]}')
            for r in requires:
                if not safe_path(r['file'], None) or not r['text']:
                    raise SystemExit(f'{rid}: bad required line {r}')
            for nf in new_files:
                path = nf if isinstance(nf, str) else nf['path']
                if not safe_path(path, NEW_FILE_TYPES):
                    raise SystemExit(f'{rid}: bad new file path {path}')
                if isinstance(nf, dict) and 'bundled' in nf and not safe_path(nf['bundled'], None):
                    raise SystemExit(f'{rid}: bad bundled file name {nf["bundled"]}')
                # The jar reads its own list with no keys, so a built-in release can't carry its own text.
                if built_in and not own and isinstance(nf, dict) and 'bundled' not in nf:
                    raise SystemExit(f'{rid}: a built-in release may only add files the jar carries, '
                                     f'but {nf["path"]} would carry its own text')
            entry = {'id': rid, 'name': release['name'], 'status': release['status'], 'bridge': bridge,
                     'library': release_library(release, library), 'patchVersion': release_generation(release, gen)}
            for key in ('minLuminary', 'release', 'smokeTest', 'covers', 'notes'):
                if key in release:
                    entry[key] = release[key]
            entry.update({'requires': requires, 'newFiles': new_files, 'hunks': hunks})
            versions.append(entry)
            if built_in and not own:
                # A built-in release names only files the jar carries (checked above), so the jar's copy
                # needs nothing from the list's shared table.
                jar_versions.append(dict(entry, patchVersion=gen))
        packs.append(pack_entry(pack, versions))
        if jar_versions:
            jar_packs.append(pack_entry(pack, jar_versions))

    manifest = {
        'format': 1,
        'about': 'Luminary shader pack patch list. Format: docs/SHADERPACK-MANIFEST.md in the Luminary repo. '
                 'Licence notices for the lines the hunks quote: THIRD_PARTY_NOTICES.md beside this file.',
        'updated': date,
        'packs': packs,
        'files': dict(sorted(files.items())),
    }
    write_json(OUT, manifest)
    write_json(JAR_LIST, {
        'format': 1,
        'about': 'Shader pack patches built into Luminary besides Photon, read by PatchCatalog. Written by '
                 'tools/build_patch_list.py from shaderpacks/packs.json; same format as the online patch list '
                 '(docs/SHADERPACK-MANIFEST.md). Do not edit by hand.',
        'updated': date,
        'packs': jar_packs,
        'files': {},
    })
    live = sum(1 for p in packs for v in p['versions'] if v['status'] == 'live')
    total = sum(len(p['versions']) for p in packs)
    print(f'{os.path.relpath(OUT, ROOT)}: {len(packs)} packs, {total} releases ({live} live), '
          f'{len(files)} files with their text in the list, patch version {gen}, bridge {bridge}, '
          f'library {library}, {os.path.getsize(OUT)} bytes')
    built = ', '.join(v['id'] for p in jar_packs for v in p['versions']) or 'none'
    print(f'{os.path.relpath(JAR_LIST, ROOT)}: {len(jar_packs)} packs built into the jar besides Photon '
          f'({built}), {os.path.getsize(JAR_LIST)} bytes')
    print('Not signed: sign the list with tools/SignPatchList.java before publishing it.')


if __name__ == '__main__':
    main()
