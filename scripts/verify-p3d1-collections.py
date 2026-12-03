"""Verify the checked-in collection IDs against the immutable P3D1 package."""
import argparse
from collections import Counter
from hashlib import file_digest, sha256
import json
from pathlib import Path
import re
import sqlite3
from xml.etree import ElementTree


ROOT = Path(__file__).resolve().parents[1]
PIN = '44edcacb53eee7646ef86f84787157d6f5a34c69eb669c892e718e6a5bdcdfa4'
EXPECTED = {'en': 5, 'de': 3, 'es': 3, 'fr': 2, 'it': 3}
EDITORIAL = {'en': 27, 'de': 18, 'es': 19, 'fr': 13, 'it': 19}
EDITORIAL_PIN = '3d7ce0c1f7fd33f180724fc8c5d6f2fd90cda69e131a817d7cb2c7da6ecf35ee'
TOPIC = re.compile(r'new Topic\((?:"([a-z]+)",)?R\.string\.(\w+),R\.drawable\.\w+,([^)]*)\)')


def accepted_manifest(pair):
    with (pair / 'manifest.json').open('rb') as stream:
        if file_digest(stream, 'sha256').hexdigest() != PIN:
            raise ValueError('Expected the pinned P3D1 manifest')
        stream.seek(0)
        manifest = json.load(stream)
    with (pair / 'dictionary.sqlite').open('rb') as stream:
        if file_digest(stream, 'sha256').hexdigest() != manifest['database_sha256']:
            raise ValueError('SQLite differs from the accepted package')
    return manifest


def original_inventory():
    path = ROOT / 'research/prototypes/sqlite_poc/editorial_inventory_p3d1.tsv'
    source = path.read_text(encoding='utf-8')
    if sha256(source.encode()).hexdigest() != EDITORIAL_PIN:
        raise ValueError('The original editorial inventory differs from its pin')
    rows = (line.split('\t') for line in source.splitlines()[1:])
    audited = {sense: (language, entry) for sense, language, entry in rows}
    if Counter(lang for lang, _ in audited.values()) != EDITORIAL:
        raise ValueError('Unexpected original editorial counts')
    return audited


def checked_reference(db, allowed, language, entry, sense):
    row = db.execute(
        """SELECT e.spelling FROM entry e JOIN sense s ON s.entry_id=e.id
           WHERE e.id=? AND s.id=? AND e.language=? AND EXISTS
           (SELECT 1 FROM translation t WHERE t.sense_id=s.id AND t.language='ru'
            AND length(trim(t.wording))>0 AND t.attribution_id IS NOT NULL)""",
        (entry, sense, language)).fetchone()
    if row is None or (language != 'en' and sense not in allowed[language]):
        raise ValueError(f'Invalid or unapproved reference {language}/{entry}/{sense}')
    return row[0]


def verify(pair, coverage=False, inventory=None):
    """Keep admission tied to the immutable original inventory independently of the visible catalog."""
    manifest = accepted_manifest(pair)
    allowed = {lang: set(record['sense_ids'])
               for lang, record in manifest['multilingual_admission']['languages'].items()}
    audited = original_inventory()
    with sqlite3.connect((pair / 'dictionary.sqlite').resolve().as_uri() + '?mode=ro', uri=True) as db:
        for sense, (language, entry) in audited.items():
            checked_reference(db, allowed, language, entry, sense)
        if coverage:
            print_coverage(db, manifest, audited)
        if inventory is not None:
            inventory.write_text(json.dumps(list(inventory_rows(db, manifest, audited)), ensure_ascii=False,
                                            indent=2) + '\n', encoding='utf-8')
    return audited


def verify_catalog(pair, *, verbose=True):
    manifest = accepted_manifest(pair)
    allowed = {lang: set(record['sense_ids'])
               for lang, record in manifest['multilingual_admission']['languages'].items()}
    source = (ROOT / 'app/src/main/java/app/lexiflow/ui/CuratedCollections.java').read_text(encoding='utf-8')
    strings = ElementTree.parse(ROOT / 'app/src/main/res/values/learning_guides.xml').getroot()
    titles = {row.attrib['name']: row.text for row in strings}
    topics = TOPIC.findall(source)
    if len(topics) != source.count('new Topic(') or Counter(lang or 'en' for lang, _, _ in topics) != EXPECTED:
        raise ValueError('The collection inventory differs from the expected catalog')
    seen = set()
    audited = {}
    with sqlite3.connect((pair / 'dictionary.sqlite').resolve().as_uri() + '?mode=ro', uri=True) as db:
        for language, title, references in topics:
            language = language or 'en'
            pairs = re.findall(r'"([a-f0-9-]{36})/([a-f0-9-]{36})"', references)
            if ((language, title) in seen or len(pairs) != len(set(pairs))
                    or len(pairs) != references.count('"') // 2 or not 7 <= len(pairs) <= 15):
                raise ValueError(f'Invalid topic {language}/{title}')
            seen.add((language, title))
            spellings = []
            for entry, sense in pairs:
                spellings.append(checked_reference(db, allowed, language, entry, sense))
                audited[sense] = (language, entry)
            if len({word.casefold() for word in spellings}) != len(spellings):
                raise ValueError(f'Duplicate spelling in {language}/{title}')
            if verbose:
                print(f'{language.upper()} · {titles[title]} · {len(pairs)} · {", ".join(spellings)}')
    if not original_inventory().items() <= audited.items():
        raise ValueError('The visible catalog lost an original editorial word')
    return audited


def inventory_rows(db, manifest, audited):
    for sense, (language, entry) in sorted(audited.items()):
        spelling, pos, entry_source, sense_source = db.execute(
            """SELECT e.spelling,coalesce(nullif(s.pos,''),e.pos),e.attribution_id,s.attribution_id
               FROM entry e JOIN sense s ON e.id=s.entry_id WHERE e.id=? AND s.id=?""",
            (entry, sense)).fetchone()
        translations = db.execute(
            "SELECT wording,attribution_id,origin_attribution_id FROM translation "
            "WHERE sense_id=? AND language='ru' ORDER BY id", (sense,)).fetchall()
        extensions = {}
        for key in ('entry_cefr','entry_usage_examples','source_entry_notes'):
            value = manifest[key]['entries'].get(entry)
            if value:
                extensions[key] = value
        yield dict(sense_id=sense, entry_id=entry, language=language, spelling=spelling, pos=pos,
                   translations=[row[0] for row in translations],
                   metadata=db.execute("SELECT kind,value,attribution_id FROM lexical_metadata "
                                       "WHERE entry_id=? OR sense_id=? ORDER BY id", (entry,sense)).fetchall(),
                   forms=db.execute("SELECT spelling,attribution_id FROM form WHERE entry_id=? ORDER BY id",
                                    (entry,)).fetchall(),
                   examples=db.execute("SELECT e.body,t.body,e.attribution_id,t.attribution_id FROM example e "
                                       "LEFT JOIN example_translation t ON t.example_id=e.id WHERE e.sense_id=? "
                                       "ORDER BY e.id,t.id", (sense,)).fetchall(),
                   extensions=extensions, attribution=[entry_source,sense_source],
                   translation_attribution=[row[1:] for row in translations])


def print_coverage(db, manifest, audited):
    """Count fields the Android article can display, grouped by distinct sense ID."""
    notes = manifest['source_entry_notes']['entries']
    cefr = manifest['entry_cefr']['entries']
    usage = manifest['entry_usage_examples']['entries']
    attribution = manifest['attributions']
    rows = {language: Counter() for language in EXPECTED}
    for sense, (language, entry) in audited.items():
        metadata = {row[0] for row in db.execute(
            'SELECT kind FROM lexical_metadata WHERE entry_id=? OR sense_id=?', (entry, sense))}
        pos, entry_source, sense_source = db.execute(
            'SELECT coalesce(nullif(s.pos,\'\'),e.pos), e.attribution_id, s.attribution_id '
            'FROM entry e JOIN sense s ON e.id=s.entry_id WHERE e.id=? AND s.id=?',
            (entry, sense)).fetchone()
        translations = db.execute(
            'SELECT attribution_id,origin_attribution_id FROM translation '
            "WHERE sense_id=? AND language='ru' AND length(trim(wording))>0", (sense,)).fetchall()
        examples = db.execute(
            'SELECT count(DISTINCT e.id) FROM example e JOIN example_translation t ON t.example_id=e.id '
            'WHERE e.sense_id=? AND length(trim(e.body))>0 AND length(trim(t.body))>0',
            (sense,)).fetchone()[0]
        usage_rows = usage.get(entry, [])
        examples += len(usage_rows) if isinstance(usage_rows, list) else 1
        forms = db.execute('SELECT 1 FROM form WHERE entry_id=? LIMIT 1', (entry,)).fetchone()
        counts = rows[language]
        sources = [entry_source, sense_source, *(source for pair in translations for source in pair)]
        counts.update({
            'senses': 1,
            'translation': bool(translations),
            'pos': bool(pos),
            'definition': 'definition' in metadata or entry in notes,
            'ipa': 'ipa' in metadata,
            'paired_examples': examples > 0,
            'two_paired_examples': examples >= 2,
            'grammar_forms': forms is not None,
            'cefr': 'cefr' in metadata or entry in cefr,
            'provenance': all(source in attribution for source in sources),
        })
    print(json.dumps(rows, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('pair', type=Path)
    parser.add_argument('--coverage', action='store_true', help='include per-language article coverage')
    parser.add_argument('--inventory', type=Path, help='write the exact reference inventory as JSON')
    args = parser.parse_args()
    verify_catalog(args.pair)
    verify(args.pair, args.coverage, args.inventory)
