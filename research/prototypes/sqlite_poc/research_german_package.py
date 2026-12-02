"""Build and validate the local, review-only P3B1 EN/RU + DE/RU package."""
import argparse
import csv
import hashlib
import io
import json
import re
import sqlite3
import sys
import tarfile
import unicodedata
from collections import Counter
from contextlib import closing
from itertools import zip_longest
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import quote
from uuid import NAMESPACE_URL, uuid5
import xml.etree.ElementTree as ET

from prototype import integrity, normalize
from release_package import (DISTRIBUTION_BILINGUAL, MAX_DATABASE, MAX_MANIFEST, RESEARCH_POLICY, TABLES,
                             checksum, connect, read_manifest, schema_objects)
from research_package import validate_research_pair

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from stage2_tei_staging import LANGUAGES, LICENSE_URL, TEI, VERSION, nodes, read_source, values


TABLE_NAMES = (*TABLES, 'lexical_metadata')
DDL = DISTRIBUTION_BILINGUAL.replace('user_version=3', 'user_version=4').replace(
    "DEFAULT 'en' CHECK(language IN ('en','ru'))", "DEFAULT 'en' CHECK(language IN ('en','ru','de'))")
BASELINE = {
    'dictionary.sqlite': 'ce5f168671e3c6474899829716ae343e6ad29d764a13e6546d2848c05429369b',
    'manifest.json': '668eba5e5af192cc5e83017a621773a1088a8630ec884d46e7d9451e346a0fe1',
}
STAGING = {
    'manifest.json': '74da8f2fd04ceca1cd01a18728bd55868061904a6afba3876071845145e4e6fc',
    'de-entries.jsonl': 'e190c3f5fdf37e6846009f24284374eb3356c47e4f9c8ee5e52503ce6a89c5c5',
    'de-rank.jsonl': 'f9fc71a363fd4593ee0f64ee445248272b544223a3c45fa77ca5988cf503d3fe',
}
ARCHIVES = {
    'deu-rus': '8bd193eeb058e65d9085beb7e90ef48e8ea7de16afaae4af637821c40de9ed4c',
    'rus-deu': '7318feb01527ea8d1ecf7b10903a983866852ce631ee97535aa046effbb943b8',
    'spa-rus': '1a64b0d8b3af5ec9258c91adf9b1b099c36fc62e9d474a9862b81e2d813bba67',
    'rus-spa': '3e8d5f3d28b98382d28b6e3be8e248bc61cfbe8eaee680b80f98b13adb84a795',
    'fra-rus': 'b54d42d111328d57d2f101bb250fc62028f4808f95ffd924803d858b2ed8b371',
    'rus-fra': '755b0700d24616d08cf7e7392be044abe00b4c303f375f885f87d904b64e17eb',
    'ita-rus': '8f922871ab613613ed43952a831d35c58e31bda59975e86a87c135ec2c64c823',
    'rus-ita': 'e530089d511b4bc435d506e96fa90bb4dfbd26244d4cf4822debea1ffadc176d',
}
STAGING_BY_LANGUAGE = {
    'de': (STAGING['de-entries.jsonl'], STAGING['de-rank.jsonl']),
    'es': ('b2397500fb493a4cfc966a4545a1dbfc42b66ce6755d5731551ae39f53836646',
           'fbee953834b46d91a0efb30af806e7a1a34eaaae45feeb9d8b7e2898cbc20d41'),
    'fr': ('2809610a8e8568523718f436e09593ce1834f46a96265bd53323d1c9f1bc4960',
           'ea4ad797da8ab2dab97def08fb66a8048438635ba630dd17e541170f720d307e'),
    'it': ('0b9b8ab116bda5e0af36da357fcb62d7cc142e8c30659b8debf3ad9b98c42c95',
           'b44f3cd7c89a909d46be6e20839a3d72caa1aa575cfef9806c84ce294e1129c9'),
}


def staging_pins(language):
    entries, ranks = STAGING_BY_LANGUAGE[language]
    return {'manifest.json': STAGING['manifest.json'], f'{language}-entries.jsonl': entries,
            f'{language}-rank.jsonl': ranks}
COPYING_SHA = '41a8f57655bae359bea4a7e99c7a2aed171687d3dfb49614214538ba6dcbe75b'
ARTIFACTS = {'dictionary.sqlite', 'manifest.json', 'COPYING-DE.txt', 'NOTICE-DE.txt', 'editorial-de.csv'}
CORE_SOURCE = 'FreeDict+WikDict (DE–RU)'
LICENSE = 'CC BY-SA 3.0'
MODIFICATION = (RESEARCH_POLICY + ': selected headwords and direct Russian quotes; normalized whitespace/NFC; '
                'removed technical records, quotes and exact duplicates; indexed for retrieval')
RUSSIAN = re.compile(r'[а-яё]', re.IGNORECASE)
REFERENCE = re.compile(r'^(?:см\.|см |смотри |перенаправление|форма слова)', re.IGNORECASE)


def verify_hashes(folder, files):
    for name, digest in files.items():
        path = folder / name
        if path.is_symlink() or not path.is_file() or checksum(path) != digest:
            raise ValueError(f'pinned input mismatch: {path}')


def source_evidence(staging, archives, source):
    pair = source['pair']
    if pair not in ARCHIVES or source['version'] != VERSION or source['license_url'] != LICENSE_URL:
        raise ValueError('unexpected German source or license')
    name = f'freedict-{pair}-{VERSION}.src.tar.xz'
    if source['archive'] != name or source['tei_member'] != f'{pair}/{pair}.tei':
        raise ValueError('unexpected source member')
    verify_hashes(archives, {name: ARCHIVES[pair]})
    verify_hashes(staging, {f'{pair}-COPYING.txt': COPYING_SHA})
    with (archives / name).open('rb') as stream:
        if hashlib.file_digest(stream, 'sha512').hexdigest() != source['archive_sha512']:
            raise ValueError('TEI archive SHA-512 does not match staging evidence')
    with tarfile.open(archives / name, 'r:xz') as archive:
        with archive.extractfile(f'{pair}/COPYING') as stream:
            license_text = stream.read()
        with archive.extractfile(source['tei_member']) as stream:
            header = next(node for _, node in ET.iterparse(stream) if node.tag == TEI+'teiHeader')
    if license_text != (staging / f'{pair}-COPYING.txt').read_bytes() or source['license_sha256'] != COPYING_SHA:
        raise ValueError('COPYING mismatch')
    desc = nodes(header, 'fileDesc')[0]
    publication = nodes(desc, 'publicationStmt/availability')
    origins = nodes(desc, 'sourceDesc/p')
    if (values(nodes(desc, 'editionStmt/edition')) != [VERSION]
            or values(nodes(desc, 'titleStmt/title')) != source['title']
            or values(nodes(desc, 'titleStmt/respStmt')) != source['credits']
            or values(origins) != source['source_description']
            or [link.get('target') for paragraph in origins for link in paragraph.iter(TEI+'ref')] != source['source_urls']
            or not any(link.get('target') == LICENSE_URL
                       for item in publication for link in item.iter(TEI+'ref'))):
        raise ValueError('TEI source credits or terms do not match')
    return license_text


def json_lines(path):
    with path.open(encoding='utf-8') as stream:
        return [json.loads(line) for line in stream]


def source_inputs(staging, archives, language):
    verify_hashes(staging, staging_pins(language))
    manifest = read_manifest(staging / 'manifest.json')
    if manifest.get('status') != 'research_only' or manifest.get('app_package') is not False:
        raise ValueError('German staging is not marked research-only')
    source, reverse = manifest['languages'][language]['sources']
    code = LANGUAGES[language]
    if (source['pair'], reverse['pair']) != (f'{code}-rus', f'rus-{code}'):
        raise ValueError('unexpected source directions')
    license_text = source_evidence(staging, archives, source)
    source_evidence(staging, archives, reverse)
    with TemporaryDirectory() as tmp:
        _, records, _ = read_source(archives, Path(tmp), source['pair'], language, 'ru')
    indexed = {row['id']: row for row in records}
    selected = json_lines(staging / f'{language}-entries.jsonl')
    ranks = json_lines(staging / f'{language}-rank.jsonl')
    frequencies = {row['spelling']: row['rank'] for row in ranks}
    if len(ranks) != len(frequencies) or any(type(rank) is not int or rank < 1 for rank in frequencies.values()):
        raise ValueError('invalid German frequency cutoff')
    expected = [dict(row, selected_spellings=[word for word in row['spellings'] if word in frequencies])
                for row in indexed.values() if any(word in frequencies for word in row['spellings'])]
    if selected != expected or {word for row in selected for word in row['selected_spellings']} != set(frequencies):
        raise ValueError('German JSONL diverges from original TEI or ranking')
    return selected, frequencies, source, reverse, license_text


def load_inputs(base, staging, archives):
    verify_hashes(base, BASELINE)
    return validate_research_pair(base), *source_inputs(staging,archives,'de')


def persistent_id(kind, locator, snapshot=ARCHIVES['deu-rus']):
    return str(uuid5(NAMESPACE_URL, f'lexiflow/research/{snapshot}/{kind}/{locator}'))


def usable(text):
    return (len(text) <= 240 and RUSSIAN.search(text) and '://' not in text and not REFERENCE.search(text)
            and not any(token in text for token in ('[[', ']]', '{{', '}}', '\ufffd')))


def compile_german(records, frequencies, source, snapshot=ARCHIVES['deu-rus']):
    return compile_language(records,frequencies,source,'de',snapshot)


def compile_language(records, frequencies, source, language, snapshot, policy=None, modification=MODIFICATION):
    sources = {}
    entries, senses, translations, editorial = [], [], [], []
    rejected = Counter()
    if policy is None:
        title = 'Deutsch–Русский 2025.11.23' if language == 'de' else source['title'][0]
        policy = dict(source=f'FreeDict+WikDict ({language.upper()}–RU)', snapshot=snapshot,
                      source_url=source['release_url'], license_id=LICENSE, terms_url=LICENSE_URL,
                      attribution='FreeDict + WikDict · '+title+' · Karl Bartel (Maintainer) · '
                      'Wiktionary contributors via DBnary')

    def credit(locator):
        record = dict(policy, locator=locator, modification=modification)
        digest = hashlib.sha256(json.dumps(record, sort_keys=True).encode()).hexdigest()
        sources[digest] = locator
        return digest

    for row in records:
        prior = set()
        retained = []
        children = {}
        for sense in row['senses']:
            identifier, parent = sense['id'], sense['parent_id']
            if identifier in prior or (parent is not None and parent not in prior):
                raise ValueError('duplicate sense or invalid parent in German source')
            prior.add(identifier)
            if parent is not None and sense.get('definitions_unreviewed'):
                children.setdefault(parent, []).append(identifier + ' · ' + ' | '.join(sense['definitions_unreviewed']))
            quotes = [(i, text) for i, text in enumerate(sense['translations'], 1) if usable(text)]
            rejected['translations'] += len(sense['translations']) - len(quotes)
            if quotes:
                retained.append((sense, quotes))
            elif sense['translations']:
                rejected['senses'] += 1
        if not retained:
            rejected['entries'] += 1
            continue
        for spelling in row['selected_spellings']:
            entry_locator = row['id'] + '/headword/' + quote(spelling, safe='')
            entry = persistent_id('entry', entry_locator,snapshot)
            entries.append((entry, spelling, ', '.join(row['pos']) or None, normalize(spelling), credit(entry_locator), language))
            for position, (sense, quotes) in enumerate(retained, 1):
                sense_locator = entry_locator + '/sense/' + sense['id']
                identifier = persistent_id('sense', sense_locator,snapshot)
                senses.append((identifier, entry, position, credit(sense_locator)))
                for i, text in quotes:
                    ref = credit(f'{sense_locator}/quote/{i}')
                    translations.append((identifier, text, normalize(text), ref, ref, 'ru'))
                editorial.append(dict(entry_id=entry, sense_id=identifier, spelling=spelling,
                                      pos=', '.join(sense['pos'] or row['pos']),
                                      translations=' | '.join(text for _, text in quotes),
                                      original_sense=sense['id'], original_parent=sense['parent_id'] or '',
                                      direct_definitions_unreviewed=' | '.join(sense.get('definitions_unreviewed', [])),
                                      child_definitions_unreviewed=' | '.join(children.get(sense['id'], [])),
                                      rank=frequencies[spelling], source_url=source['release_url'],
                                      license=LICENSE, reviewer='', decision='', notes=''))
    return entries, senses, translations, editorial, policy, sources, dict(rejected)


def sample(rows, language='de'):
    # Keep case-sensitive examples, marks and several senses of the same headword.
    cases = {'Schal', 'schal', 'Zittern', 'zittern'} if language == 'de' else set()
    multiples = Counter(row['spelling'] for row in rows)
    entries = {}
    for row in rows:
        entries.setdefault(row['spelling'], set()).add(row['entry_id'])
    ordered = sorted(rows, key=lambda row: (row['rank'], row['original_sense'], row['spelling']))
    strata = [
        ('case', [row for row in ordered if row['spelling'] in cases]),
        ('diacritics', [row for row in ordered if
                        (bool(re.search('[äöüÄÖÜß]',row['spelling'])) if language == 'de'
                         else any(unicodedata.category(char).startswith('M')
                                  for char in unicodedata.normalize('NFD',row['spelling'])))][:25]),
        ('homographs', [row for row in ordered if len(entries[row['spelling']]) > 1][:20]),
        ('several_senses', [row for row in ordered if multiples[row['spelling']] > 2][:25]),
        ('nested', [row for row in ordered if row['original_parent']][:15]),
        ('frequency', ordered[::max(1, len(ordered)//50)][:50]),
    ]
    result = {}
    for label, group in strata:
        for row in group:
            result.setdefault(row['sense_id'], dict(row, stratum=label))
    return list(result.values())


def csv_bytes(rows):
    stream = io.StringIO(newline='')
    writer = csv.DictWriter(stream, fieldnames=list(rows[0]), quoting=csv.QUOTE_ALL)
    writer.writeheader()
    for row in rows:
        writer.writerow({key: "'" + value if isinstance(value, str) and value.startswith(('=', '+', '-', '@'))
                         else value for key, value in row.items()})
    return stream.getvalue().encode('utf-8-sig')


def populate(dest, base, compiled):
    dest.executescript(DDL)
    dest.execute('PRAGMA foreign_keys=ON')
    dest.execute('ATTACH DATABASE ? AS baseline', ((base / 'dictionary.sqlite').resolve().as_uri()+'?mode=ro',))
    entries, senses, translations, *_ = compiled
    with dest:
        for table in TABLE_NAMES:
            dest.execute(f'INSERT INTO {table} SELECT * FROM baseline.{table} ORDER BY id')
        dest.executemany('INSERT INTO entry VALUES (?,?,?,?,?,?)', entries)
        dest.executemany('INSERT INTO sense VALUES (?,?,?,?)', senses)
        dest.executemany('INSERT INTO translation(sense_id,wording,search_key,attribution_id,origin_attribution_id,language) '
                         'VALUES (?,?,?,?,?,?)', translations)


def render_manifest(baseline, compiled, source, reverse, db, sample_data):
    entries, senses, translations, _, policy, links, rejected = compiled
    policy_index = len(baseline['policies'])
    change_index = len(baseline['modifications'])
    counts = dict(baseline['counts'])
    for key, rows in zip(('entry', 'sense', 'translation'), (entries, senses, translations)):
        counts[key] += len(rows)
    return dict(baseline, schema_version=4, corpus_version=baseline['corpus_version']+'-de-p3b1-review',
                language_pairs=['en-ru', 'ru-en', 'de-ru', 'ru-de'], counts=counts, database_sha256=checksum(db),
                sources=sorted([*baseline['sources'], [policy['source'], policy['snapshot'], policy['source_url']]]),
                policies=[*baseline['policies'], policy], modifications=[*baseline['modifications'], MODIFICATION],
                attributions={**baseline['attributions'], **{ref: [policy_index, loc, change_index]
                                                              for ref, loc in links.items()}},
                german_admission=dict(status='pending_linguistic_review', apk_allowed=False,
                                      baseline=BASELINE, staging=STAGING, source=source,
                                      reverse_source_diagnostic_only=reverse, rejected=rejected,
                                      de_normalization_unicode=unicodedata.unidata_version,
                                      unique_spellings=len({row[1] for row in entries}),
                                      editorial_sha256=hashlib.sha256(sample_data).hexdigest(),
                                      editorial_rows=len(sample(compiled[3]))))


def notice(source):
    return ('LexiFlow P3B1 · local review copy · German appendix\n'
            + source['title'][0] + '\n' + '\n'.join(source['credits']+source['source_description']+source['source_urls'])
            + '\n' + source['release_url'] + '\n' + LICENSE+' · '+LICENSE_URL+'\n'
            + 'License text: COPYING-DE.txt\n' + MODIFICATION+'\n'
            + 'Only DE→RU quotes are imported. RU→DE searches the same quotes.\n'
            + 'Linguistic decision pending. Keep this package out of APK builds.\n').encode()


def canonical_json(data):
    return json.dumps(data, ensure_ascii=True, sort_keys=True, separators=(',', ':'))


def validate_candidate(package, base, inputs, compiled):
    if (package.is_symlink() or {p.name for p in package.iterdir()} != ARTIFACTS
            or any(p.is_symlink() or not p.is_file() for p in package.iterdir())):
        raise ValueError('unexpected German candidate files')
    db, meta = package/'dictionary.sqlite', package/'manifest.json'
    if db.stat().st_size > MAX_DATABASE or meta.stat().st_size > MAX_MANIFEST:
        raise ValueError('German package exceeds size limit')
    baseline, _, _, source, reverse, license_text = inputs
    sample_data = csv_bytes(sample(compiled[3]))
    if (package/'COPYING-DE.txt').read_bytes() != license_text or (package/'NOTICE-DE.txt').read_bytes() != notice(source):
        raise ValueError('German package license or notice differs from source')
    if (package/'editorial-de.csv').read_bytes() != sample_data:
        raise ValueError('German package editorial sample mismatch')
    actual = read_manifest(meta)
    expected_manifest = render_manifest(baseline, compiled, source, reverse, db, sample_data)
    if canonical_json(actual) != canonical_json(expected_manifest):
        raise ValueError('German manifest, checksum or provenance mismatch')
    with connect(db, 'ro') as candidate, closing(sqlite3.connect(':memory:', uri=True)) as expected:
        populate(expected, base, compiled)
        integrity(candidate)
        if candidate.execute('PRAGMA user_version').fetchone()[0] != 4 or schema_objects(candidate) != schema_objects(expected):
            raise ValueError('unexpected German distribution schema')
        if candidate.execute('SELECT id FROM entry INTERSECT SELECT id FROM sense').fetchone():
            raise ValueError('duplicate persistent ID')
        for table in TABLE_NAMES:
            query = f'SELECT * FROM {table} ORDER BY id'
            if any(row != reference for row, reference in
                   zip_longest(candidate.execute(query), expected.execute(query))):
                raise ValueError(f'German package row mismatch in {table}')
    return actual


def run(mode, base, staging, archives, output):
    inputs = load_inputs(base, staging, archives)
    baseline, records, frequencies, source, reverse, license_text = inputs
    compiled = compile_german(records, frequencies, source)
    if mode == 'validate':
        return validate_candidate(output, base, inputs, compiled)
    if output.exists():
        raise FileExistsError(output)
    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output.parent) as tmp:
        candidate = Path(tmp)/'candidate'
        candidate.mkdir()
        db = candidate/'dictionary.sqlite'
        with closing(sqlite3.connect(db, uri=True)) as dest:
            populate(dest, base, compiled)
        editorial = csv_bytes(sample(compiled[3]))
        (candidate/'editorial-de.csv').write_bytes(editorial)
        (candidate/'NOTICE-DE.txt').write_bytes(notice(source))
        (candidate/'COPYING-DE.txt').write_bytes(license_text)
        manifest = render_manifest(baseline, compiled, source, reverse, db, editorial)
        (candidate/'manifest.json').write_text(canonical_json(manifest)+'\n', encoding='utf-8', newline='\n')
        validate_candidate(candidate, base, inputs, compiled)
        candidate.rename(output)
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=('build', 'validate'))
    for key in ('baseline', 'staging', 'archives', 'output'):
        parser.add_argument('--'+key, type=Path, required=True)
    args = parser.parse_args()
    result = run(args.mode, args.baseline, args.staging, args.archives, args.output)
    admission = result['german_admission']
    print(json.dumps(dict(counts=result['counts'], editorial_rows=admission['editorial_rows'],
                          unique_de_spellings=admission['unique_spellings'], rejected=admission['rejected'])))


if __name__ == '__main__':
    main()
