"""Exclude ambiguous contexts from the immutable R05 v2 review."""

import argparse
from pathlib import Path
import runpy


ROOT = Path(__file__).resolve().parents[1]
CORE = runpy.run_path(str(ROOT / 'scripts/review-stage2-editorial.py'))
digest, read, write = (CORE[name] for name in ('digest','read','write'))
V2_PIN = '4b864e11f0fe7c8385e83e5e6ef98a5acace2f818b4e1e1ae3e4af15b189ec3d'
EXCLUDED = {
    'Read slowly.':'Без предмета чтения возможно несколько команд, например Speak slowly и Walk slowly.',
    'Write legibly!':'Без письменного объекта или уточнения допустимы другие глаголы, например Print или Type.',
}


def build(previous, output):
    if digest(previous/'manifest.json') != V2_PIN:
        raise ValueError('Unexpected R05 v2 manifest')
    manifest = read(previous/'manifest.json')
    if digest(previous/'cues.json') != manifest['cues_sha256']:
        raise ValueError('Changed R05 v2 cues')
    catalog = read(previous/'cues.json')
    excluded = {}
    for row in catalog['cues']:
        sentence = row['context']['sentence']
        if row['reviewed']:
            raise ValueError('Unexpected approval in the input draft')
        if sentence in EXCLUDED:
            excluded[sentence] = {
                'sense_id':row['sense_id'],'reason':EXCLUDED[sentence],
                'context':row.pop('context'),'source_evidence':row.pop('candidate_evidence'),
            }
    remaining = [row['context']['sentence'] for row in catalog['cues'] if 'context' in row]
    if set(excluded) != EXCLUDED.keys() or remaining != ['Slice the bread.']:
        raise ValueError('Unexpected context inventory')
    output.mkdir(parents=True,exist_ok=False)
    write(output/'cues.json',catalog)
    write(output/'excluded-contexts.json',excluded)
    write(output/'manifest.json',dict(version='stage2-r05-owner-review-v3',
        previous_candidate_sha256=V2_PIN,dictionary_manifest_sha256=manifest['dictionary_manifest_sha256'],
        cues_sha256=digest(output/'cues.json'),excluded_sha256=digest(output/'excluded-contexts.json'),
        exact_senses=manifest['exact_senses'],decision='pending',apk_allowed=False))
    print(digest(output/'manifest.json'))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('previous',type=Path)
    parser.add_argument('output',type=Path)
    args = parser.parse_args()
    build(args.previous,args.output)
