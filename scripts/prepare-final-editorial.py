"""Prepare a review-only overlay for exact P3D1 editorial senses."""
import argparse
import csv
from hashlib import file_digest
import json
from pathlib import Path
import runpy
import sqlite3
import sys

ROOT = Path(__file__).resolve().parents[1]
PIPELINE = ROOT / 'research/prototypes/sqlite_poc'
sys.path.insert(0, str(PIPELINE))
from research_german_package import ARCHIVES, compile_language, source_inputs  # noqa: E402

CATALOG = runpy.run_path(str(ROOT / 'scripts/verify-p3d1-collections.py'))
LANGUAGES = ('de', 'es', 'fr', 'it')


def digest(path):
    with path.open('rb') as stream:
        return file_digest(stream, 'sha256').hexdigest()


def dump(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2, sort_keys=True) + '\n', encoding='utf-8')


def prepare(pair, staging, archives, output):
    output.mkdir(parents=True, exist_ok=True)
    inventory = output / 'inventory.json'
    CATALOG['verify'](pair, coverage=True, inventory=inventory)
    records = json.loads(inventory.read_text(encoding='utf-8'))
    language_words = [(row['language'], row['spelling']) for row in records if row['language'] in LANGUAGES]
    with (PIPELINE / 'editorial_final_drafts.psv').open(encoding='utf-8', newline='') as stream:
        drafts = list(csv.DictReader(stream, delimiter='|'))
    draft_map = {(row['language'], row['spelling']): row for row in drafts}
    if len(draft_map) != len(drafts) or len(set(language_words)) != len(language_words) or set(language_words) != draft_map.keys():
        raise ValueError('Drafts and accepted reference inventory must match one-to-one')
    with sqlite3.connect((pair / 'dictionary.sqlite').resolve().as_uri() + '?mode=ro', uri=True) as db:
        if db.execute('PRAGMA quick_check').fetchall() != [('ok',)] or db.execute('PRAGMA foreign_key_check').fetchone():
            raise ValueError('P3D1 failed SQLite integrity checks')
        if db.execute('SELECT count(*) FROM sense').fetchone()[0] != 61445:
            raise ValueError('Unexpected P3D1 sense count')
    admitted_manifest = json.loads((pair / 'manifest.json').read_text(encoding='utf-8'))
    manifest = dict(version='stage2-final-editorial-v1', usage='review-only', apk_allowed=False,
                    base_manifest_sha256=CATALOG['PIN'], inventory_sha256=digest(inventory),
                    accepted_fields_changed=False, languages={})
    for language in LANGUAGES:
        entries, ranks, source, _, license_text = source_inputs(staging, archives, language)
        compiled = compile_language(entries, ranks, source, language, ARCHIVES[source['pair']])
        queue = {row['sense_id']: row for row in compiled[3]}
        source_senses = {sense['id']: (entry, sense) for entry in entries for sense in entry['senses']}
        license_file = output / f'{language}-COPYING.txt'
        license_file.write_bytes(license_text)
        for_source = []
        for target in sorted((row for row in records if row['language'] == language), key=lambda row: row['spelling']):
            reference = queue[target['sense_id']]
            if (reference['entry_id'], reference['spelling'], reference['pos']) != (
                    target['entry_id'], target['spelling'], target['pos']):
                raise ValueError('Recompiled source and P3D1 IDs diverge')
            entry, sense = source_senses[reference['original_sense']]
            draft = draft_map[(language, target['spelling'])]
            if not all(draft[key].strip() for key in ('definition', 'example', 'russian')):
                raise ValueError('Incomplete original draft')
            examples = [dict(text=draft['example'], russian=draft['russian'])]
            if bool(draft['example2']) != bool(draft['russian2']):
                raise ValueError('Second example must include its Russian translation')
            if draft['example2']:
                examples.append(dict(text=draft['example2'], russian=draft['russian2']))
            source_forms = [form for form in entry['forms']
                            if target['spelling'] in form['orth'] and form['pron_unreviewed']]
            attribution = {key: admitted_manifest['attributions'][key] for key in target['attribution']}
            for_source.append(dict(
                sense_id=target['sense_id'], entry_id=target['entry_id'], spelling=target['spelling'],
                pos=target['pos'], translations=target['translations'], decision='pending',
                admitted_base_attribution=attribution,
                source_hints=dict(status='source-derived-unreviewed', source_entry=entry['id'],
                                  source_sense=sense['id'], definitions=sense['definitions_unreviewed'],
                                  pronunciation_forms=source_forms),
                editorial=dict(status='ai-assisted-original-unreviewed', credit='LexiFlow editorial draft · AI-assisted',
                               definition=draft['definition'],
                               examples=examples)))
        packet = output / f'{language}-candidate.json'
        dump(packet, for_source)
        review = output / f'{language}-review.csv'
        with review.open('w', encoding='utf-8-sig', newline='') as stream:
            writer = csv.writer(stream)
            writer.writerow(('sense_id','entry_id','spelling','field','decision','reviewer','notes'))
            for row in for_source:
                fields = ['editorial-definition','editorial-example']
                if row['source_hints']['definitions']: fields.append('source-definition')
                if row['source_hints']['pronunciation_forms']: fields.append('source-ipa')
                for field in fields:
                    writer.writerow((row['sense_id'],row['entry_id'],row['spelling'],field,'pending','',''))
        manifest['languages'][language] = dict(
            values=len(for_source), draft_definitions=len(for_source), draft_translated_examples=len(for_source),
            example_pairs=sum(len(row['editorial']['examples']) for row in for_source),
            senses_with_two_examples=sum(len(row['editorial']['examples']) == 2 for row in for_source),
            source_definitions=sum(bool(row['source_hints']['definitions']) for row in for_source),
            source_pronunciation=sum(bool(row['source_hints']['pronunciation_forms']) for row in for_source),
            source=source, source_archive_sha256=ARCHIVES[source['pair']], copying_sha256=digest(license_file),
            candidate_sha256=digest(packet), review_template_sha256=digest(review))
    dump(output / 'manifest.json', manifest)
    print(json.dumps({lang: {key: row[key] for key in ('values','source_definitions','source_pronunciation')}
                      for lang,row in manifest['languages'].items()}))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for parameter in ('pair','staging','archives','output'):
        parser.add_argument(parameter, type=Path)
    args = parser.parse_args()
    prepare(args.pair,args.staging,args.archives,args.output)
