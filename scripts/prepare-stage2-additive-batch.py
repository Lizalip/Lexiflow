"""Convert a separately pinned editorial return into an exact, still pending proposal."""
import argparse
from collections import defaultdict
from contextlib import closing
import hashlib
from pathlib import Path
import runpy

ADMISSION = runpy.run_path(str(Path(__file__).with_name('admit-stage2-expansion.py')))
USAGE = ADMISSION['USAGE']
REVIEW_FIELDS = {'reviewer_decision', 'proposed_correction', 'reviewer_notes'}


def load_rows(path, pin):
    source = path.read_bytes()
    if hashlib.sha256(source).hexdigest() != pin:
        raise ValueError(f'Fingerprint differs: {path.name}')
    return ADMISSION['REVIEW']['jsonl'](source)


def separate(canonical, decisions, sources, existing):
    if canonical.keys() != decisions.keys():
        raise ValueError('Editorial return has missing or additional IDs')
    candidates, excluded = [], []
    for sid, source in sorted(canonical.items()):
        record = decisions[sid]
        if not REVIEW_FIELDS <= record.keys() or any(
                source.get(key) != value for key,value in record.items()
                if key not in REVIEW_FIELDS | {'sense_id'}):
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
    for name in ('baseline','source-manifest','source-context','decisions','staging','archives','output'):
        parser.add_argument('--'+name, type=Path, required=True)
    for name in ('baseline','source-manifest','source-context','decisions'):
        parser.add_argument('--'+name+'-sha256', required=True)
    args = parser.parse_args()
    manifest = ADMISSION['pinned'](args.baseline/'manifest.json',args.baseline_sha256)
    metadata = ADMISSION['pinned'](args.source_manifest,args.source_manifest_sha256)
    if metadata['apk_allowed'] is not False or metadata['status'] != 'editorial-review-only':
        raise ValueError('Input must be an editorial handoff')
    canonical = load_rows(args.source_context,args.source_context_sha256)
    decisions = load_rows(args.decisions,args.decisions_sha256)
    db_file = args.baseline/'dictionary.sqlite'
    if ADMISSION['checksum'](db_file) != manifest['database_sha256']:
        raise ValueError('Baseline SQLite differs from manifest')
    if any(any(row.get(key) for key in REVIEW_FIELDS) for row in canonical.values()):
        raise ValueError('Canonical source context must not contain review decisions')
    with closing(ADMISSION['connect'](db_file)) as db:
        existing = {row[0] for row in db.execute('SELECT id FROM sense')}
        proposed,excluded = separate(canonical,decisions,metadata['sources'],existing)
        counts = proposed_counts(proposed,db)
    proposal = dict(status='exact-id-proposal-pending-owner',apk_allowed=False,allowed_use=USAGE,
                    baseline={'manifest.json':args.baseline_sha256,'dictionary.sqlite':manifest['database_sha256']},
                    sources=metadata['sources'], counts=counts, proposed_senses=len(proposed), records=proposed,
                    inputs=dict(source_manifest_sha256=args.source_manifest_sha256,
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
