"""Export an isolated, review-only candidate for accepted collection additions."""

import argparse
import csv
from hashlib import sha256
import json
from pathlib import Path
import runpy
import sqlite3
from contextlib import closing


ROOT = Path(__file__).resolve().parents[1]
CATALOG = runpy.run_path(str(ROOT / 'scripts/verify-p3d1-collections.py'))
SOURCE = ROOT / 'research/prototypes/sqlite_poc/editorial_collection_extension.psv'


def write(path, content):
    with path.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(content, stream, ensure_ascii=False, sort_keys=True, indent=2)
        stream.write('\n')
    return sha256(path.read_bytes()).hexdigest()


def prepare(pair, output):
    manifest = CATALOG['accepted_manifest'](pair)
    original = CATALOG['original_inventory']()
    extra = {sense: ref for sense, ref in CATALOG['verify_catalog'](pair).items() if sense not in original}
    if len(extra) != 28:
        raise ValueError('Expected exactly 28 additional accepted senses')
    with SOURCE.open(encoding='utf-8', newline='') as stream:
        rows = list(csv.DictReader(stream, delimiter='|'))
    drafts = {(row['language'], row['spelling']): row for row in rows}
    if len(drafts) != len(rows):
        raise ValueError('Duplicate editorial draft')
    with closing(sqlite3.connect((pair / 'dictionary.sqlite').resolve().as_uri() + '?mode=ro', uri=True)) as db:
        inventory = list(CATALOG['inventory_rows'](db, manifest, extra))
    review = []
    for row in inventory:
        draft = drafts.pop((row['language'], row['spelling']))
        if not all(value.strip() for value in draft.values()):
            raise ValueError('Draft contains an empty field')
        metadata = {field[0] for field in row['metadata']}
        examples = [{'text': draft['example'], 'russian': draft['russian']},
                    {'text': draft['example2'], 'russian': draft['russian2']}]
        if examples[0]['text'] == examples[1]['text']:
            raise ValueError('Duplicate example')
        review.append({
            'entry_id': row['entry_id'], 'sense_id': row['sense_id'], 'language': row['language'],
            'spelling': row['spelling'], 'pos': row['pos'], 'translations': row['translations'],
            'accepted_attribution': row['attribution'],
            'draft_definition': None if 'definition' in metadata or row['extensions'].get('source_entry_notes')
            else draft['definition'],
            'draft_examples': examples, 'draft_usage': draft['usage'],
            'decision': 'pending',
        })
    if drafts:
        raise ValueError('Drafts exist outside the exact accepted extension')
    output.mkdir(parents=True, exist_ok=False)
    pins = {'inventory_sha256': write(output / 'inventory.json', inventory),
            'review_sha256': write(output / 'review.json', review)}
    fingerprint = write(output / 'manifest.json', {
        **pins, 'version': 'stage2-collection-extension-v1', 'scope': '28-added-collection-senses',
        'usage': 'review-only', 'apk_allowed': False, 'baseline_sha256': CATALOG['PIN'],
        'original_inventory_sha256': CATALOG['EDITORIAL_PIN'],
        'source_credit': 'LexiFlow editorial draft · AI-assisted',
        'review_status': 'pending; requires separate owner decision and import support',
    })
    print(fingerprint)
    print(f'{len(review)} senses, {sum(bool(row["draft_definition"]) for row in review)} new definitions, '
          f'{sum(len(row["draft_examples"]) for row in review)} pairs of examples, {len(review)} usage notes')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('pair', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    prepare(args.pair,args.output)
