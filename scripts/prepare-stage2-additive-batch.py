"""Convert a separately pinned editorial return into an exact, still pending proposal."""
import argparse
from collections import Counter, defaultdict
from contextlib import closing
import hashlib
import json
from pathlib import Path
import runpy

ADMISSION = runpy.run_path(str(Path(__file__).with_name('admit-stage2-expansion.py')))
USAGE = ADMISSION['USAGE']
REVIEW_FIELDS = {'reviewer_decision', 'proposed_correction', 'reviewer_notes'}
REVIEW = ADMISSION['REVIEW']
require = ADMISSION['require']
FIRST = 'a461bdc70f9cc3e106e631a3ceb561827cae5ca5621b41f3db487c201186021a'
LEGACY = 'f5e128c400733e003267f330525e54b0e06acc7deb2be6ecbd038d74d1f5db78'
LEGACY_CONTEXT = '2565d22c76f50cfff2f8e25105aa6adafdc505ce1bd1ec0b11742ff87506139f'


def archive_input(path, pin, manifest_pin):
    files = REVIEW['files'](path, pin)
    require(REVIEW['digest'](files['manifest.json']) == manifest_pin, 'Wrong language manifest')
    meta = json.loads(files['manifest.json'])
    require(set(meta.get('baseline',{})) == {'manifest.json','dictionary.sqlite'}
            and all(isinstance(value,str) and len(value)==64 for value in meta['baseline'].values()),
            'Missing or incomplete source baseline')
    lang = meta['language']
    raw = files['source-context.jsonl']
    rows = REVIEW['jsonl'](raw)
    _, table = REVIEW['csv_rows'](files[f'{lang}-review.csv'])
    require(lang in REVIEW['LANGUAGES'] and set(meta['sources']) == {lang}
            and len(rows) == meta['count'] > 0 and table.keys() == rows.keys()
            and REVIEW['digest'](files['COPYING.txt']) == meta['sources'][lang]['license_sha256']
            and meta['status'] == 'editorial-review-only' and meta['apk_allowed'] is False
            and len(meta['batch_manifest_sha256']) == 64, 'Invalid archive inventory or license')
    for sid, row in rows.items():
        require(row['language'] == lang and table[sid] == {k:v for k,v in row.items() if k != 'source_context'},
                'Archive CSV differs from immutable evidence')
    return meta, rows, REVIEW['digest'](raw)


def verify_lineage(origin, current, pins):
    history = origin['additive_admissions']
    now = current['additive_admissions']
    require(now[:len(history)] == history and len(now) > len(history)
            and now[len(history)]['rollback'] == pins
            and all(item['decision'] == 'owner-approved' and item['usage'] == USAGE for item in now)
            and all(current['attributions'].get(k) == v for k,v in origin['attributions'].items())
            and all(current[k][:len(origin[k])] == origin[k] for k in ('policies','modifications')),
            'Unrelated baseline or changed admission history')
    ids = [sid for item in now for sid in item['sense_ids']]
    require(len(ids) == len(set(ids)), 'Duplicate admission history')


def verify_baseline(args, meta, current, db):
    pins = meta.get('baseline') or {'manifest.json':FIRST,'dictionary.sqlite':
        'c3ac4c625f78415bdc07d91e438046947cbffb9cd84f8f8e6a8cdf61a2a74c65'}
    require(current['schema_version'] == 5 and current['editorial_admission']['decision'] == 'owner-approved'
            and current['additive_admissions'], 'Expected approved additive baseline')
    if pins['manifest.json'] == args.baseline_sha256:
        require(pins['dictionary.sqlite'] == current['database_sha256'], 'Wrong source database')
    else:
        require(args.export_baseline, 'Rebase needs the immutable export baseline')
        origin = ADMISSION['pinned'](args.export_baseline/'manifest.json',pins['manifest.json'])
        require(ADMISSION['checksum'](args.export_baseline/'dictionary.sqlite') ==
                origin['database_sha256'] == pins['dictionary.sqlite'], 'Export database differs')
        verify_lineage(origin,current,pins)
        ADMISSION['verify_preservation'](db,args.export_baseline)
        expected = {sid for item in current['additive_admissions'][len(origin['additive_admissions']):]
                    for sid in item['sense_ids']}
        actual = {r[0] for r in db.execute('SELECT id FROM main.sense EXCEPT SELECT id FROM baseline.sense')}
        require(expected == actual, 'Admission history differs from new senses')
        require(not db.execute('SELECT * FROM main.translation WHERE sense_id IN (SELECT id FROM baseline.sense) '
                               'EXCEPT SELECT * FROM baseline.translation').fetchone(),
                'Existing translation set changed')
    return pins


def verify_context(rows, sources, staging, archives, current):
    # Check every row, including withheld and rejected rows, without assigning decisions.
    for lang, src in sources.items():
        group = {sid:r for sid,r in rows.items() if r['language'] == lang}
        require(group and src['archive_sha256'] == ADMISSION['ARCHIVES'][src['pair']], 'Wrong source')
        tei = ADMISSION['TEI']
        license_bytes = tei['source_evidence'](staging,archives,src)
        require(license_bytes.decode() == current['multilingual_admission']['languages'][lang]['license_text']
                and any(p['source'] == f'FreeDict+WikDict ({lang.upper()}–RU)' and p['attribution']
                        and p['snapshot'] == src['archive_sha256'] and p['source_url'] == src['release_url']
                        and p['license_id'] == 'CC BY-SA 3.0' and p['terms_url'] == src['license_url']
                        for p in current['policies']), 'Missing license or policy')
        for sid, context, _ in tei['source_rows'](archives/src['archive'],src,list(group.values()),src['archive_sha256']):
            row = group.pop(sid)
            require(row['source_context'] == context and row['license'] == 'CC BY-SA 3.0'
                    and row['source_url'] == src['release_url'] and all(row[k] == '' for k in REVIEW_FIELDS),
                    'Changed TEI evidence or attribution')
        require(not group, 'Missing TEI evidence')
    require(set(sources) == {row['language'] for row in rows.values()}, 'Unexpected language')


def select_return(canonical, decisions, partial):
    require(decisions and decisions.keys() <= canonical.keys(), 'Empty or unknown return')
    if not partial:
        require(canonical.keys() == decisions.keys(), 'Missing decisions without --partial')
    return {sid:canonical[sid] for sid in decisions}


def merge_returns(batches):
    combined = {}
    for batch in batches:
        require(batch and not combined.keys() & batch.keys(), 'Empty or conflicting editorial batches')
        combined.update(batch)
    return combined


def load_rows(path, pin):
    source = path.read_bytes()
    if hashlib.sha256(source).hexdigest() != pin:
        raise ValueError(f'Fingerprint differs: {path.name}')
    return ADMISSION['REVIEW']['jsonl'](source)


def separate(canonical, decisions, sources, existing, held=()):
    if canonical.keys() != decisions.keys():
        raise ValueError('Editorial return has missing or additional IDs')
    candidates, excluded = [], []
    for sid, source in sorted(canonical.items()):
        record = decisions[sid]
        if not REVIEW_FIELDS <= record.keys() or any(
                key not in source or source[key] != value for key,value in record.items()
                if key not in REVIEW_FIELDS):
            raise ValueError(f'Immutable editorial evidence changed: {sid}')
        allowed = {key:record[key] for key in REVIEW_FIELDS}
        decision, correction, notes = (allowed[key] for key in ('reviewer_decision','proposed_correction','reviewer_notes'))
        if (not all(isinstance(value,str) for value in allowed.values()) or not notes.strip()
                or decision not in ('recommend_keep_contextual','recommend_revise','needs_review','reject')
                or (decision == 'recommend_revise') != bool(correction.strip())):
            raise ValueError(f'Invalid separate editorial decision: {sid}')
        expected = source['translations']
        category = None
        if sid in existing:
            reason = 'existing-admission'
        elif sid in held:
            reason = 'historical-review-overlap'
        elif ' | ' in expected:
            reason = 'requires-translation-level-review'
        elif decision == 'recommend_keep_contextual':
            category = 'source-attested-unchanged'
        elif decision == 'recommend_revise' and ADMISSION['REVIEW']['technical'](expected,correction,source['original_sense']):
            category = 'unambiguous-technical-correction'
        else:
            reason = 'semantic-revision' if decision == 'recommend_revise' else decision
        if category is None:
            excluded.append(dict(sense_id=sid,reason=reason,**allowed))
            continue
        metadata = sources[source['language']]
        row = dict(source,**allowed,category=category,source_locator=source['original_sense'],
                   parent_locator=source['original_parent'],original_russian_translation=expected,
                   attribution=metadata['title']+metadata['credits']+metadata['source_description'],
                   proposed_translation=correction or expected,proposed_usage=USAGE,
                   approval='pending-owner',already_in_v5=False)
        ADMISSION['verify_decision'](row)
        candidates.append(row)
    return candidates,excluded


def proposed_counts(rows, db):
    batches = defaultdict(list)
    for row in rows:
        batches[row['language']].append(row)
    existing = set(db.execute('SELECT language,spelling FROM entry'))
    entries = {item[0] for item in db.execute('SELECT id FROM entry')}
    return {lang:dict(senses=len(batch),
                      new_entries=len({r['entry_id'] for r in batch}-entries),
                      new_spellings=len({r['spelling'] for r in batch if (lang,r['spelling']) not in existing}),
                      proposed_translations=sum(len(r['proposed_translation'].split(' | ')) for r in batch),
                      technical=sum(r['category'] == 'unambiguous-technical-correction' for r in batch))
            for lang,batch in sorted(batches.items())}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('baseline','decisions','staging','archives','output'):
        parser.add_argument('--'+name, type=Path, required=True)
    for name in ('source-manifest','source-context','archive','export-baseline'):
        parser.add_argument('--'+name,type=Path)
    parser.add_argument('--partial',action='store_true')
    parser.add_argument('--additional-return',action='append',default=[],metavar='JSONL=SHA256')
    parser.add_argument('--archive-sha256')
    parser.add_argument('--source-context-sha256')
    for name in ('baseline','source-manifest','decisions'):
        parser.add_argument('--'+name+'-sha256', required=True)
    args = parser.parse_args()
    manifest = ADMISSION['pinned'](args.baseline/'manifest.json',args.baseline_sha256)
    if args.archive:
        require(not args.source_context and not args.source_manifest and args.archive_sha256,
                'Supply only the sealed original language archive')
        metadata,canonical,args.source_context_sha256 = archive_input(
            args.archive,args.archive_sha256,args.source_manifest_sha256)
    else:
        require(args.source_manifest_sha256 == LEGACY and args.source_context_sha256 == LEGACY_CONTEXT,
                'Loose evidence is allowed only for pinned batch A')
        metadata = ADMISSION['pinned'](args.source_manifest,args.source_manifest_sha256)
        canonical = load_rows(args.source_context,args.source_context_sha256)
        require(dict(Counter(r['language'] for r in canonical.values()))
                == metadata['counts'], 'Legacy inventory mismatch')
    if metadata['apk_allowed'] is not False or metadata['status'] != 'editorial-review-only':
        raise ValueError('Input must be an editorial handoff')
    returns = [(args.decisions,args.decisions_sha256)]
    for spec in args.additional_return:
        name,_,pin = spec.rpartition('=')
        require(name and len(pin)==64,'Expected JSONL=SHA256')
        returns.append((Path(name),pin))
    decisions = merge_returns(load_rows(path,pin) for path,pin in returns)
    selected = select_return(canonical,decisions,args.partial)
    db_file = args.baseline/'dictionary.sqlite'
    if ADMISSION['checksum'](db_file) != manifest['database_sha256']:
        raise ValueError('Baseline SQLite differs from manifest')
    if any(any(row.get(key) for key in REVIEW_FIELDS) for row in canonical.values()):
        raise ValueError('Canonical source context must not contain review decisions')
    with closing(ADMISSION['connect'](db_file)) as db:
        origin = verify_baseline(args,metadata,manifest,db)
        verify_context(canonical,metadata['sources'],args.staging,args.archives,manifest)
        existing = {row[0] for row in db.execute('SELECT id FROM sense')}
        held = ADMISSION['pinned'](Path('research/data/review/stage2-coverage-inventory-01/hold.json'),
            '81f752b78a96c148be10726fe9d4a40ab5bc55ab27fdf09f18a8088140f7fefb')
        require(metadata.get('category','conservative') == 'conservative', 'Research pilot cannot be proposed')
        proposed,excluded = separate(selected,decisions,metadata['sources'],existing,held)
        require(len({(r['language'],r['spelling']) for r in proposed})==len(proposed),
                'Coverage proposal repeats a spelling')
        for row in proposed:
            require(not db.execute('SELECT 1 FROM entry WHERE language=? AND spelling=?',
                                   (row['language'],row['spelling'])).fetchone(),
                    'Existing spelling needs separate enrichment review')
        counts = proposed_counts(proposed,db)
    proposal = dict(status='exact-id-proposal-pending-owner',apk_allowed=False,allowed_use=USAGE,
                    baseline={'manifest.json':args.baseline_sha256,'dictionary.sqlite':manifest['database_sha256']},
                    sources=metadata['sources'], counts=counts, proposed_senses=len(proposed), records=proposed,
                    inputs=dict(export_baseline=origin,archive_sha256=args.archive_sha256,
                                additional_returns=sorted(pin for _,pin in returns[1:]),
                                pending_ids=sorted(canonical.keys()-selected.keys()),
                                source_manifest_sha256=args.source_manifest_sha256,
                                source_context_sha256=args.source_context_sha256, decisions_sha256=args.decisions_sha256))
    if proposed:
        ADMISSION['verify_sources'](proposal,args.staging,args.archives,manifest)
    args.output.mkdir(parents=True,exist_ok=False)
    for name,value in (('proposal.json',proposal),('excluded.json',excluded)):
        file = args.output/name
        file.write_text(ADMISSION['canonical_json'](value)+'\n',encoding='utf-8',newline='\n')
        print(f'{name} {ADMISSION["checksum"](file)}')


if __name__ == '__main__':
    main()
