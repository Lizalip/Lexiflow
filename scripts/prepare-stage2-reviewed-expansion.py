"""Verify the editorial return and stage exact-ID proposals without admitting records."""
import argparse
import csv
import hashlib
import io
import json
import re
import runpy
import sqlite3
import unicodedata
from collections import Counter, defaultdict
from contextlib import closing
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ORIGINAL = '1c3f76e30c2f07728fa09113b006d92082559d282b01a6a1899bf84880850db1'
RETURNED = '6d5af74f73ea2b6ef0d4438569c2a30e087a51436d1bc3a46870325caf696815'
LANGUAGES = ('de', 'es', 'fr', 'it')
AUDIT_SHA256 = 'cb1f2af2b50a59f4d1ea0474b7b61f52e605f6ab0e121fc6baf5d2f79207d293'
REVIEWED_SHA256 = 'cdf5b6009e2f7a48766910c4ec22db16497cd4e3918e7fef97c18bd060efd73e'
ONE_CHILD = re.compile(r'\b[a-z]{3}-rus:2025\.11\.23:\d+(?::\d+)+ · ')
REVIEW_INSTRUCTIONS = """# Редакторская проверка · LexiFlow Stage 2

Одна строка соответствует одному точному значению. Сверяйте перевод с собственным
TEI-узлом. Родительские и дочерние определения даны как контекст. Сохраняйте границы
значений и исходную часть речи. Не заполняйте пропуски вымышленными сведениями.

Верните JSONL по `sense_id` с полями `reviewer_decision`, `proposed_correction`
и `reviewer_notes`. Допустимы `recommend_keep_contextual`, `recommend_revise`,
`needs_review` и `reject`. Заполняйте предлагаемую правку только при
`recommend_revise`. Кратко объясняйте решение и указывайте точные координаты
при неоднозначности. Смысловую замену описывайте отдельно от технической правки.
Редакторский пакет ожидает отдельного допуска владельца.
"""
TABLES = dict(zip([*(f'{lang}-review.csv' for lang in LANGUAGES), 'p0-review.csv',
                   'editorial-conflicts.csv'],
                  [(96, 5, 30), (76, 4, 9), (60, 5, 10), (83, 2, 14), (0, 21, 9), (3, 3, 14)]))
DECISIONS = ('recommend_keep_contextual', 'recommend_revise', 'needs_review')
EDITABLE = {'reviewer_decision', 'proposed_correction', 'reviewer_notes'}
# Apply only confined character substitutions to Russian text. Stress marks and punctuation stay intact.
CONFUSABLE = str.maketrans('acekopxyABCEHKMOPTXY', 'асекорхуАВСЕНКМОРТХУ')
CONSTRUCTION = {'deu-rus:2025.11.23:20868:3', 'spa-rus:2025.11.23:5600:3',
                'spa-rus:2025.11.23:7737:1', 'fra-rus:2025.11.23:15412:4',
                'ita-rus:2025.11.23:14044:4'}
SENSE_SPLIT = {'ita-rus:2025.11.23:9927:1', 'spa-rus:2025.11.23:6067:3'}
POS_REVIEW = {'spa-rus:2025.11.23:1502:3'}


def require(condition, detail):
    if not condition:
        raise ValueError(detail)


def digest(blob):
    return hashlib.sha256(blob).hexdigest()


def files(path, sha):
    require(digest(path.read_bytes()) == sha, f'ZIP fingerprint differs: {path.name}')
    with ZipFile(path) as archive:
        names = archive.namelist()
        require(len(names) == len(set(names)) and all(Path(name).name == name for name in names),
                f'Unexpected archive member: {path.name}')
        result = {name: archive.read(name) for name in names}
    sealed = {}
    for line in result['SHA256SUMS.txt'].decode('utf-8-sig').splitlines():
        pin, name = line.split(maxsplit=1)
        require(name not in sealed, f'Duplicate checksum: {name}')
        sealed[name] = pin
    require(sealed == {name: digest(raw) for name, raw in result.items() if name != 'SHA256SUMS.txt'},
            f'File inventory or checksum differs: {path.name}')
    return result


def csv_rows(data):
    reader = csv.DictReader(io.StringIO(data.decode('utf-8-sig'), newline=''))
    require(reader.fieldnames and len(set(reader.fieldnames)) == len(reader.fieldnames), 'Invalid CSV header')
    rows = {}
    for row in reader:
        require(None not in row and None not in row.values() and row['sense_id'] not in rows,
                'Invalid or duplicate CSV record')
        rows[row['sense_id']] = row
    return reader.fieldnames, rows


def jsonl(data):
    def unique_fields(pairs):
        require(len(dict(pairs)) == len(pairs), 'Duplicate JSONL field')
        return dict(pairs)
    result = {}
    for line in data.splitlines():
        item = json.loads(line, object_pairs_hook=unique_fields)
        require(item['sense_id'] not in result, 'Duplicate JSONL ID')
        result[item['sense_id']] = item
    return result


def verify(original, returned, extracted):
    require(set(returned) == {*TABLES, 'SHA256SUMS.txt', 'review-decisions.jsonl',
                              'review-summary.json', 'README_RU.md'}, 'Unexpected return inventory')
    require({p.name for p in extracted.iterdir() if p.is_file()} == set(returned),
            'Extracted return inventory differs')
    require(all((extracted / name).read_bytes() == raw for name, raw in returned.items()),
            'Extracted return differs from the verified ZIP')
    summary = json.loads(returned['review-summary.json'])
    require(summary['source_zip_sha256'] == ORIGINAL and
            summary['source_manifest_sha256'] == digest(original['review-manifest.json']) and
            summary['admitted'] == 0 and summary['apk_allowed'] is False, 'Invalid return summary')
    decisions = jsonl(returned['review-decisions.jsonl'])
    evidence = jsonl(original['source-context.jsonl'])
    combined = {}
    for name, expected in TABLES.items():
        columns, source = csv_rows(original[name])
        returned_columns, reviewed = csv_rows(returned[name])
        require(columns == returned_columns and source.keys() == reviewed.keys(), f'CSV inventory differs: {name}')
        counts = Counter(row['reviewer_decision'] for row in reviewed.values())
        require(counts == Counter(dict(zip(DECISIONS, expected))) and counts == Counter(summary['counts'][name]),
                f'Decision counts differ: {name}')
        for sid, row in reviewed.items():
            require(sid not in combined and sid in evidence and row['reviewer_notes'].strip(),
                    f'Duplicate ID, missing source or missing review note: {sid}')
            require(all(row[key] == source[sid][key] for key in columns if key not in EDITABLE),
                    f'Immutable field changed: {name}/{sid}')
            require(all(not source[sid][key] for key in EDITABLE), f'Original was already edited: {sid}')
            require(sid in decisions and all(row.get(key) == value for key, value in decisions[sid].items())
                    and EDITABLE <= decisions[sid].keys(), f'JSONL disagrees with CSV: {sid}')
            require(row['reviewer_decision'] != 'recommend_revise' or row['proposed_correction'].strip(),
                    f'Missing proposed revision: {sid}')
            combined[sid] = (name, row)
    require(len(combined) == summary['unique_senses'] == 444 and combined.keys() == evidence.keys() == decisions.keys()
            and Counter(row['reviewer_decision'] for _, row in combined.values()) == summary['totals'],
            'Combined inventory differs')
    return combined, evidence


def technical(original, proposal, identifier):
    before = original.split(' | ')
    normalized = [unicodedata.normalize('NFC', item) for item in before]
    normalized = [item.translate(CONFUSABLE) if re.search('[а-яёА-ЯЁ]', item) else item
                  for item in normalized]
    after = proposal.split(' | ')
    if any(re.search('[a-zA-Z]', word) for word in normalized + after):
        return False
    return (any(word != prior for word, prior in zip(normalized, before))
            and Counter(normalized).keys() == Counter(after).keys() and len(after) == len(set(after))) or (
        identifier == 'spa-rus:2025.11.23:11510:1' and ''.join(before) == ''.join(after)
        and len(after) == 2 and all(after))


def disposition(table, row, evidence, exists):
    decision = row['reviewer_decision']
    if exists:
        return 'existing-v5', False
    if decision == 'needs_review':
        return 'additional-linguistic-review', False
    if table == 'editorial-conflicts.csv':
        return 'conflict-reconciliation', False
    if decision == 'recommend_revise':
        source, proposed, locator = (row[key] for key in
                                     ('original_russian_translation', 'proposed_correction', 'source_locator'))
        if locator in POS_REVIEW:
            return 'pos-or-scope-review', False
        if locator in SENSE_SPLIT:
            return 'sense-separation-review', False
        if locator in CONSTRUCTION:
            return 'context-or-construction-review', False
        if technical(source, proposed, locator):
            return 'unambiguous-technical-correction', True
        if locator in {'fra-rus:2025.11.23:11563:1', 'ita-rus:2025.11.23:9285:1'}:
            return 'technical-plus-editorial-review', False
        return 'semantic-translation-review', False
    target = evidence['source_context']['target']
    raw_ru = [quote for citation in target['translations'] if citation['language'] == 'ru'
              for quote in citation['quotes']]
    translation = row['original_russian_translation']
    if translation in {unicodedata.normalize('NFC', ' '.join(text.split())) for text in raw_ru}:
        return 'source-attested-unchanged', True
    return 'insufficient-direct-source-evidence', False


def write_json(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n', encoding='utf-8', newline='\n')


def pending_inventory(specs):
    senses, spellings = set(), set()
    for spec in specs:
        filename, separator, pin = spec.rpartition('=')
        require(bool(separator and filename) and re.fullmatch('[0-9a-f]{64}',pin),
                'Use path=sha256 for each prior batch inventory')
        path = Path(filename)
        raw = path.read_bytes()
        require(digest(raw) == pin, f'Prior batch fingerprint differs: {path.name}')
        if path.suffix.casefold() == '.jsonl':
            rows = jsonl(raw).values()
        else:
            rows = json.loads(raw)['records']
        seen = set()
        for row in rows:
            sid = row['sense_id']
            language, spelling = row['language'], row['spelling']
            require(sid not in seen and language in LANGUAGES and isinstance(spelling,str) and spelling,
                    f'Invalid or repeated row in prior batch: {path.name}')
            seen.add(sid)
            spellings.add((language,spelling))
        require(seen, f'Empty prior batch: {path.name}')
        senses.update(seen)
    return senses,spellings


def baseline_inventory(directory, manifest_pin):
    raw = (directory / 'manifest.json').read_bytes()
    require(digest(raw) == manifest_pin, 'Editorial baseline manifest fingerprint differs')
    doc = json.loads(raw)
    require(doc.get('schema_version') == 5
            and doc.get('editorial_admission', {}).get('decision') == 'owner-approved',
            'Editorial selection requires an approved v5 package')
    path = directory / 'dictionary.sqlite'
    with path.open('rb') as stream:
        require(hashlib.file_digest(stream, 'sha256').hexdigest() == doc['database_sha256'],
                'Editorial baseline SQLite fingerprint differs')
    with closing(sqlite3.connect(path.resolve().as_uri()+'?mode=ro', uri=True)) as db:
        senses = {row[0] for row in db.execute('SELECT id FROM sense')}
        spellings = set(db.execute("SELECT language,spelling FROM entry WHERE language IN ('de','es','fr','it')"))
    return {'manifest.json':manifest_pin,'dictionary.sqlite':doc['database_sha256']}, senses, spellings


def selection_pool(rows, blocked_ids, blocked_spellings, reviewed, previously_exported):
    excluded = Counter()
    pool = {}
    for row in sorted(rows,key=lambda r:(int(r['rank']), not r['direct_definitions_unreviewed'],r['sense_id'])):
        key = row['language'],row['spelling']
        if row['sense_id'] in blocked_ids or key in blocked_spellings:
            excluded['baseline'] += 1
        elif row['sense_id'] in reviewed[0] or key in reviewed[1]:
            excluded['reviewed'] += 1
        elif row['sense_id'] in previously_exported[0] or key in previously_exported[1]:
            excluded['previously_exported'] += 1
        elif row['priority'] == 'P0_source_check' or not row['translations']:
            excluded['source_defect_queue'] += 1
        elif not row['pos'] or ', ' in row['pos']:
            excluded['missing_or_mixed_pos'] += 1
        elif ' | ' in row['translations']:
            excluded['multiple_translations'] += 1
        elif row['priority'] != 'P2_metadata_context':
            excluded['other_review_priority'] += 1
        elif not row['direct_definitions_unreviewed'] and len(ONE_CHILD.findall(row['child_definitions_unreviewed'])) != 1:
            excluded['no_unambiguous_scoped_definition'] += 1
        elif key in pool:
            excluded['same_spelling_other_sense'] += 1
        else:
            pool[key] = row
    return pool.values(),dict(sorted(excluded.items()))


def next_batch(data, destination, manifest, old_senses, old_spellings, per_language, prior_batches, *, baseline=None):
    review = data / 'review'
    def checked(folder, name, pin):
        found = list((review / folder).rglob(name))
        require(len(found) == 1, f'Missing or ambiguous source: {name}')
        raw = found[0].read_bytes()
        require(digest(raw) == pin, f'Unexpected next-pool input hash: {name}')
        return csv_rows(raw)[1]
    audit = checked('LexiFlow_Stage2_Dictionary_Full_Audit', 'all-queue-index.csv',
                    AUDIT_SHA256)
    reviewed = checked('LexiFlow_Stage2_Dictionary_Expansion_final', 'combined-2523-unique-review-register.csv',
                       REVIEWED_SHA256)
    pending_senses, pending_spellings = pending_inventory(prior_batches)
    unavailable_senses = reviewed.keys() | old_senses | pending_senses
    unavailable_spellings = old_spellings | pending_spellings
    extractor = runpy.run_path(str(Path(__file__).with_name('export-stage2-editorial-handoff.py')))
    destination.mkdir()
    sizes = {}
    pools = {}
    exclusions = {}
    with (destination / 'source-context.jsonl').open('w', encoding='utf-8', newline='\n') as contexts:
        for lang in LANGUAGES:
            ordered = sorted((r for sid, r in audit.items() if sid not in unavailable_senses
                              and r['language'] == lang and r['priority'] == 'P2_metadata_context'
                              and r['pos'] and ' | ' not in r['translations']
                              and (lang, r['spelling']) not in unavailable_spellings
                              and (r['direct_definitions_unreviewed'] or len(re.findall(
                                  r'\b[a-z]{3}-rus:2025\.11\.23:\d+(?::\d+)+ · ',
                                  r['child_definitions_unreviewed'])) == 1)),
                             key=lambda r: (int(r['rank']), not r['direct_definitions_unreviewed'], r['sense_id']))
            pool = {}
            for row in ordered:
                pool.setdefault(row['spelling'], row)
            eligible = pool.values()
            if baseline:
                eligible, exclusions[lang] = selection_pool(
                    (row for row in audit.values() if row['language']==lang),
                    old_senses,old_spellings,(reviewed.keys(),{(r['language'],r['spelling']) for r in reviewed.values()}),
                    (pending_senses,pending_spellings))
            pools[lang] = len(eligible)
            chosen = list(eligible)[:per_language]
            sizes[lang] = len(chosen)
            source = manifest['sources'][lang]
            archives = data / 'interim/stage2-r01-freedict'
            license_text = extractor['source_evidence'](review / 'stage2-tei-staging-20261202-final',
                                                        archives, source)
            (destination / f'{lang}-COPYING.txt').write_bytes(license_text)
            by_id = {sid: context for sid, context, _ in extractor['source_rows'](
                archives / source['archive'], source, chosen, source['archive_sha256'])}
            columns = ('language','spelling','entry_id','sense_id','pos','translations','original_sense',
                       'original_parent','direct_definitions_unreviewed','child_definitions_unreviewed',
                       'source_url','license','reviewer_decision','proposed_correction','reviewer_notes')
            with (destination / f'{lang}-review.csv').open('w', encoding='utf-8-sig', newline='') as stream:
                writer = csv.DictWriter(stream, fieldnames=columns, lineterminator='\n')
                writer.writeheader()
                for row in chosen:
                    summary = {field: row.get(field, '') for field in columns}
                    writer.writerow(summary)
                    contexts.write(json.dumps({**summary, 'source_context': by_id[row['sense_id']]},
                                              ensure_ascii=False, sort_keys=True) + '\n')
    package_manifest = dict(status='editorial-review-only', apk_allowed=False,
                            counts=sizes, screened_candidate_spellings=pools, sources=manifest['sources'],
                            selection='unreviewed and absent from v5; frequency-first; one sense per spelling; scoped TEI context')
    if baseline:
        package_manifest.update(baseline=baseline,remaining_after_export={lang:pools[lang]-sizes[lang] for lang in LANGUAGES},
                                exclusions=exclusions,audit_sha256=AUDIT_SHA256,reviewed_sha256=REVIEWED_SHA256,
                                prior_inventory_sha256=sorted({spec.rpartition('=')[2] for spec in prior_batches}),
                                selection='unreviewed and absent from accepted baseline; frequency-first; scoped TEI context; one sense per new spelling')
    write_json(destination / 'manifest.json', package_manifest)
    (destination / 'SHA256SUMS.txt').write_text(''.join(f'{digest(p.read_bytes())}  {p.name}\n'
        for p in sorted(destination.iterdir())), encoding='ascii', newline='\n')
    return sizes, pools


def language_archives(directory, *, instructions=None, schema=None):
    base = json.loads((directory/'manifest.json').read_bytes())
    base_pin = digest((directory/'manifest.json').read_bytes())
    contexts = defaultdict(list)
    inventory = []
    seen = set()
    for line in (directory/'source-context.jsonl').read_text(encoding='utf-8').splitlines(keepends=True):
        row = json.loads(line)
        sid = row['sense_id']
        require(sid not in seen,'Duplicate exact ID across language archives')
        seen.add(sid)
        contexts[row['language']].append(line)
        inventory.append({key:row[key] for key in ('language','spelling','entry_id','sense_id','original_sense')})
    write_json(directory/'inventory.json',dict(records=inventory))
    archive_inventory = {}
    for lang in LANGUAGES:
        if lang not in base['counts']:
            continue
        rows = contexts[lang]
        require(len(rows) == base['counts'][lang], 'Language archive count differs')
        payload = {
            f'{lang}-review.csv':(directory/f'{lang}-review.csv').read_bytes(),
            'source-context.jsonl':''.join(rows).encode('utf-8'),
            'COPYING.txt':(directory/f'{lang}-COPYING.txt').read_bytes(),
            'README_RU.md':(instructions or REVIEW_INSTRUCTIONS).encode('utf-8'),
        }
        lang_manifest = dict(status='editorial-review-only',apk_allowed=False,language=lang,
                             count=len(rows),baseline=base['baseline'],batch_manifest_sha256=base_pin,
                             sources={lang:base['sources'][lang]})
        if 'category' in base:
            lang_manifest['category'] = base['category']
        if schema:
            payload['decision-schema.json'] = (json.dumps(schema,ensure_ascii=False,indent=2)+'\n').encode()
        payload['manifest.json'] = (json.dumps(lang_manifest,ensure_ascii=False,indent=2)+'\n').encode('utf-8')
        payload['SHA256SUMS.txt'] = ''.join(f'{digest(blob)}  {name}\n' for name,blob in sorted(payload.items())).encode('ascii')
        path = directory/f'lexiflow-stage2-review-{lang}.zip'
        with ZipFile(path,'x') as archive:
            for name,blob in sorted(payload.items()):
                archive.writestr(ZipInfo(name),blob,compress_type=ZIP_DEFLATED,compresslevel=9)
        sha = digest(path.read_bytes())
        require(files(path,sha) == payload, 'Verification of language archive failed')
        archive_inventory[lang] = dict(file=path.name,bytes=path.stat().st_size,sha256=sha,records=len(rows))
    write_json(directory/'master-manifest.json',dict(**base,batch_manifest_sha256=base_pin,
               inventory_sha256=digest((directory/'inventory.json').read_bytes()),archives=archive_inventory))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--data', type=Path, default=Path('research/data'))
    parser.add_argument('--handoff', type=Path, default=Path('artifacts/LexiFlow_Stage2_Editorial_Handoff.zip'))
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--next-batch', action='store_true')
    parser.add_argument('--per-language',type=int)
    parser.add_argument('--exclude-batch',action='append',default=[],metavar='PATH=SHA256')
    parser.add_argument('--batch-baseline',type=Path)
    parser.add_argument('--batch-baseline-sha256')
    args = parser.parse_args()
    if (args.per_language is not None or args.exclude_batch) and not args.next_batch:
        parser.error('Batch selection requires --next-batch')
    if args.per_language is not None and args.per_language < 1:
        parser.error('--per-language must be positive')
    if bool(args.batch_baseline) != bool(args.batch_baseline_sha256) or (args.batch_baseline and not args.next_batch):
        parser.error('A batch-only export needs --next-batch and both baseline inputs')
    review = args.data / 'review'
    original = files(args.handoff, ORIGINAL)
    manifest = json.loads(original['review-manifest.json'])
    if args.batch_baseline:
        baseline,senses,spellings = baseline_inventory(args.batch_baseline,args.batch_baseline_sha256)
        next_batch(args.data,args.output,manifest,senses,spellings,args.per_language or 150,args.exclude_batch,baseline=baseline)
        language_archives(args.output)
        print((args.output/'master-manifest.json').resolve())
        return
    returned_folder = review / 'LexiFlow_Stage2_Editorial_Review_return'
    returned = files(returned_folder.with_suffix('.zip'), RETURNED)
    rows, evidence = verify(original, returned, returned_folder)
    pair = args.data / 'processed/stage2-enriched-final'
    for filename, pin in manifest['baseline'].items():
        with (pair / filename).open('rb') as stream:
            require(hashlib.file_digest(stream, 'sha256').hexdigest() == pin, f'Baseline differs: {filename}')
    with closing(sqlite3.connect((pair / 'dictionary.sqlite').resolve().as_uri()+'?mode=ro', uri=True)) as db:
        old_senses = {row[0] for row in db.execute('SELECT id FROM sense')}
        old_entries = {row[0] for row in db.execute('SELECT id FROM entry')}
        old_spellings = set(db.execute("SELECT language,spelling FROM entry WHERE language IN ('de','es','fr','it')"))
    proposal, exclusions = [], []
    for sid, (table, row) in sorted(rows.items()):
        record = evidence[sid]
        category, selected = disposition(table, row, record, sid in old_senses)
        decision = {**record, **{key: row[key] for key in EDITABLE}, 'return_table': table,
                    'category': category, 'already_in_v5': sid in old_senses}
        if selected:
            decision.update(proposed_translation=row['proposed_correction'] or row['original_russian_translation'],
                            expected_change='add-new-sense-preserve-source-literal-and-pos',
                            concern='Child context supports the proposal within the reviewed context only',
                            proposed_usage='internal-research-apk', approval='pending-owner')
            proposal.append(decision)
        else:
            exclusions.append(decision)
    counts = {}
    for lang in LANGUAGES:
        chosen = [r for r in proposal if r['language'] == lang]
        counts[lang] = dict(senses=len(chosen), new_entries=len({r['entry_id'] for r in chosen} - old_entries),
                            new_spellings=len({r['spelling'] for r in chosen if (lang,r['spelling']) not in old_spellings}),
                            proposed_translations=sum(len(r['proposed_translation'].split(' | ')) for r in chosen),
                            technical=sum(r['category'] == 'unambiguous-technical-correction' for r in chosen))
    result = dict(status='exact-id-proposal-pending-owner', apk_allowed=False, allowed_use='internal-research-apk',
                  baseline=manifest['baseline'], return_sha256=RETURNED, handoff_sha256=ORIGINAL,
                  sources=manifest['sources'], counts=counts, exclusions=dict(Counter(r['category'] for r in exclusions)),
                  return_decisions=dict(Counter(r['reviewer_decision'] for _, r in rows.values())),
                  known_overlap=len(rows.keys() & old_senses), proposed_senses=len(proposal))
    args.output.mkdir(parents=True, exist_ok=False)
    write_json(args.output / 'proposal.json', dict(result, records=proposal))
    write_json(args.output / 'excluded.json', exclusions)
    if args.next_batch:
        result['next_batch'], result['screened_candidate_spellings'] = next_batch(
            args.data, args.output / 'next-editorial-batch', manifest, old_senses, old_spellings,
            args.per_language or 150,args.exclude_batch)
    write_json(args.output / 'summary.json', result)
    print(json.dumps({key: value for key,value in result.items() if key != 'sources'}, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
