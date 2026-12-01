"""Verify the published 1.3.0 source freeze from Git blobs or the working tree."""
import argparse
import hashlib
import json
import pathlib
import subprocess

parser = argparse.ArgumentParser(description=__doc__)
group = parser.add_mutually_exclusive_group()
group.add_argument('--working-tree', action='store_true')
group.add_argument('--index', action='store_true')
parser.add_argument('--ref', default='HEAD')
args = parser.parse_args()
repo = pathlib.Path(__file__).resolve().parents[1]
manifest = json.loads((repo / 'docs/releases/v1.3.0-source-freeze.json').read_text(encoding='utf-8'))
files = manifest['files']
if args.working_tree:
    data = {name: (repo / name).read_bytes() for name in files}
else:
    specs = [(':' if args.index else args.ref + ':') + name for name in files]
    proc = subprocess.run(['git', 'cat-file', '--batch'], cwd=repo,
                          input=('\n'.join(specs) + '\n').encode(), capture_output=True, check=True)
    data = {}
    offset = 0
    for name in files:
        end = proc.stdout.index(b'\n', offset)
        header = proc.stdout[offset:end].split()
        if len(header) != 3 or header[1] != b'blob':
            raise SystemExit('Missing Git blob: ' + name)
        size = int(header[2])
        offset = end + 1
        data[name] = proc.stdout[offset:offset + size]
        offset += size + 1
bad = [name for name, raw in data.items() if hashlib.sha256(raw).hexdigest() != files[name]['sha256']]
if bad:
    raise SystemExit('SOURCE_FREEZE_MISMATCH: ' + ', '.join(bad))
print('SOURCE_FREEZE_OK files=' + str(len(files)) + ' frozen_app_main=' + str(manifest['frozen_app_main_files']))
