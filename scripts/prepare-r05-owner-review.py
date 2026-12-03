"""Extend the pending R05 review from accepted English Tatoeba examples."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import runpy
import sqlite3
from contextlib import closing


ROOT = Path(__file__).resolve().parents[1]
CATALOG = runpy.run_path(str(ROOT / 'scripts/verify-p3d1-collections.py'))
RESEARCH = ROOT / 'research/prototypes/sqlite_poc'
EXAMPLES = {
    'd8058d19-d03b-5faa-a713-67a08700d919': (
        'read', 'Читать написанный текст глазами.', 'Read slowly.', ['own', 'belong', 'know']),
    '5681bc7e-c33a-56e8-9fdb-be4b1032120b': (
        'write', 'Писать буквы или слова, создавая текст.', 'Write legibly!', ['arrive', 'stand', 'wait']),
}


def write(path, content):
    with path.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(content, stream, ensure_ascii=False, sort_keys=True, indent=2)
        stream.write('\n')
    return sha256(path.read_bytes()).hexdigest()


def source_policy(manifest, key, language):
    policy_index, locator, _ = manifest['attributions'][key]
    policy = manifest['policies'][policy_index]
    prefix, number, actual_language = locator.split('/')
    if (prefix != 'sentences' or actual_language != language or policy['source'] != 'Tatoeba API v1'
            or not policy['attribution'].startswith('Tatoeba · ')):
        raise ValueError('Example has no compatible Tatoeba attribution')
    return int(number), policy['attribution'].split(' · ',1)[1], policy


def prepare(pair, output):
    manifest = CATALOG['accepted_manifest'](pair)
    original = CATALOG['verify'](pair)
    previous = json.loads((RESEARCH / 'reviewed_cues_r05_defence_draft.json').read_text(encoding='utf-8'))
    if previous['manifest_sha256'] != CATALOG['PIN'] or any(row['reviewed'] for row in previous['cues']):
        raise ValueError('Unexpected original draft')
    for sense, (word, cue, sentence, options) in EXAMPLES.items():
        language, entry = original[sense]
        if language != 'en' or sentence.casefold().count(word) != 1 or word in options:
            raise ValueError('Missing canonical answer or cue ambiguity')
        with closing(sqlite3.connect((pair/'dictionary.sqlite').resolve().as_uri()+'?mode=ro', uri=True)) as db:
            for option in options:
                exists = db.execute("SELECT 1 FROM entry WHERE spelling=? AND language='en' AND pos='v'",(option,))
                if exists.fetchone() is None:
                    raise ValueError(f'Option lacks a matching accepted part of speech: {option}')
        row = next(item for item in manifest['entry_usage_examples']['entries'][entry]
                   if item['en']['text'] == sentence and item['token'] == word and item['relationship'] == 'lemma')
        evidence, russian = row['en']['evidence'], row['ru']['evidence']
        source_id, author, license_policy = source_policy(manifest,evidence,'en')
        translation_id, translator, _ = source_policy(manifest,russian,'ru')
        start = sentence.casefold().index(word)
        previous['cues'].append({
            'entry_id': entry, 'sense_id': sense, 'reviewed': False, 'written': True, 'cue': cue,
            'accepted_spellings': [word],
            'context': {'sentence': sentence, 'start_code_point': start, 'end_code_point': start + len(word),
                        'license': license_policy['license_id'], 'author': author, 'tatoeba_id': source_id,
                        'reviewed_distractors': options},
            'candidate_evidence': {'original': evidence, 'translation': russian, 'translation_author': translator,
                                   'translation_tatoeba_id': translation_id, 'terms_url': license_policy['terms_url'],
                                   'status': 'separate-r05-review-required'},
        })
    output.mkdir(parents=True, exist_ok=False)
    fingerprint = write(output/'cues.json',previous)
    print(write(output/'manifest.json', {
        'version': 'stage2-r05-owner-review-v2', 'dictionary_manifest_sha256': CATALOG['PIN'],
        'cues_sha256': fingerprint, 'exact_senses': sorted(row['sense_id'] for row in previous['cues']),
        'decision': 'pending', 'apk_allowed': False,
    }))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('pair', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    prepare(args.pair,args.output)
