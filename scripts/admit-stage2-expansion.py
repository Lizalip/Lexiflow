"""Verify exact reviewed FreeDict senses and add them to a pinned Stage 2 package."""
import argparse
from collections import Counter, defaultdict
from contextlib import closing
import hashlib
import json
from pathlib import Path
import runpy
import shutil
import sqlite3
from tempfile import TemporaryDirectory
import unicodedata
from urllib.parse import quote

SCRIPTS = Path(__file__).resolve().parent
REVIEW = runpy.run_path(str(SCRIPTS / 'prepare-stage2-reviewed-expansion.py'))
TEI = runpy.run_path(str(SCRIPTS / 'export-stage2-editorial-handoff.py'))
from release_package import MAX_DATABASE, MAX_MANIFEST, checksum, read_manifest  # noqa: E402
from research_german_package import ARCHIVES, canonical_json, normalize  # noqa: E402

USAGE = 'internal-research-apk'
CORE = ('entry', 'sense', 'translation')
PRESERVED = ('form', 'example', 'example_translation', 'lexical_metadata')
SENSE_MOD = 'research-local-v1: owner-approved exact FreeDict sense; source POS retained'
TECHNICAL_MOD = 'research-local-v1: confined mixed-script or separator correction; original literal and locator retained in admission evidence'


def require(condition, detail):
    if not condition:
        raise ValueError(detail)


def pinned(path, expected):
    require(len(expected) == 64 and checksum(path) == expected, f'Fingerprint differs: {path.name}')
    return read_manifest(path)


def connect(path):
    return sqlite3.connect(path.resolve().as_uri() + '?mode=ro', uri=True)


def verify_decision(row):
    original, proposed = row['original_russian_translation'], row['proposed_translation']
    if row['category'] == 'source-attested-unchanged':
        valid = row['reviewer_decision'] == 'recommend_keep_contextual' and not row['proposed_correction'] and proposed == original
    elif row['category'] == 'unambiguous-technical-correction':
        valid = (row['reviewer_decision'] == 'recommend_revise' and row['proposed_correction'] == proposed
                 and REVIEW['technical'](original, proposed, row['source_locator']))
    else:
        valid = False
    translations = proposed.split(' | ')
    require(valid and row['proposed_usage'] == USAGE and row['approval'] == 'pending-owner'
            and row['already_in_v5'] is False
            and len(translations) == len(set(translations))
            and all(TEI['usable'](value) and value == clean(value) for value in translations),
            f'Unsupported editorial change: {row["sense_id"]}')


def clean(value):
    return unicodedata.normalize('NFC', ' '.join(value.split()))


def request(row):
    context = row['source_context']
    target = context['target']
    children = context['children']
    require(row['source_locator'] == target['locator']
            and row['parent_locator'] == (context['parent']['locator'] if context['parent'] else ''),
            f'Inconsistent source coordinates: {row["sense_id"]}')
    return dict(row, original_sense=row['source_locator'], original_parent=row['parent_locator'],
                translations=row['original_russian_translation'],
                direct_definitions_unreviewed=' | '.join(filter(None, map(clean, target['definitions']))),
                child_definitions_unreviewed=' | '.join(
                    child['locator'] + ' · ' + ' | '.join(definitions)
                    for child in children if (definitions := list(filter(None, map(clean, child['definitions']))))))


def verify_sources(proposal, staging, archives, manifest):
    batches = defaultdict(list)
    identities = set()
    for row in proposal['records']:
        sid = row['sense_id']
        require(sid not in identities and row['language'] in REVIEW['LANGUAGES'],
                f'Duplicate sense ID or unsupported language: {sid}')
        identities.add(sid)
        verify_decision(row)
        batches[row['language']].append(request(row))
    require(batches, 'Empty proposal')
    proof = {}
    for language, rows in sorted(batches.items()):
        src = proposal['sources'][language]
        license_bytes = TEI['source_evidence'](staging, archives, src)
        snapshot = ARCHIVES[src['pair']]
        require(src['archive_sha256'] == snapshot, 'Unexpected source snapshot')
        prior = manifest['multilingual_admission']['languages'][language]
        require(prior['license_text'].encode('utf-8') == license_bytes, 'Existing license differs')
        policies = [p for p in manifest['policies'] if p['snapshot'] == snapshot and p['source_url'] == src['release_url']]
        require(len(policies) == 1, 'Expected exactly one existing source policy')
        policy = policies[0]
        require(policy['source'] == f'FreeDict+WikDict ({language.upper()}–RU)'
                and policy['license_id'] == 'CC BY-SA 3.0' and policy['terms_url'] == src['license_url']
                and policy['attribution'], 'Source is not owned by the declared language or credit is missing')
        by_sense = {r['sense_id']:r for r in rows}
        for sid, context, entry in TEI['source_rows'](archives / src['archive'], src, rows, snapshot):
            row = by_sense.pop(sid)
            if 'p0_source_entry_tei' in row['source_context']:
                context['p0_source_entry_tei'] = TEI['xml'](entry)
            require(row['source_context'] == context and row['license'] == policy['license_id']
                    and row['attribution'] == src['title'] + src['credits'] + src['source_description']
                    and row['source_url'] == policy['source_url'], f'Pinned source or license differs: {sid}')
            entry_pos = ', '.join(TEI['values'](TEI['nodes'](entry, 'gramGrp/pos'))) or None
            proof[sid] = row, policy, entry_pos
        require(not by_sense, 'Incomplete source verification')
    return proof


def credit(manifest, policy, locator, modification):
    link = hashlib.sha256(json.dumps(dict(policy, locator=locator, modification=modification),
                                     sort_keys=True).encode()).hexdigest()
    if modification not in manifest['modifications']:
        manifest['modifications'].append(modification)
    value = [manifest['policies'].index(policy), locator, manifest['modifications'].index(modification)]
    require(manifest['attributions'].setdefault(link, value) == value, 'Conflicting attribution')
    return link


def source_order(proof):
    row = proof[0]
    return row['language'], row['entry_id'], int(row['source_locator'].rsplit(':', 1)[1]), row['sense_id']


def insert_rows(db, manifest, proof):
    ids = set(proof)
    seen = {(r['entry_id'], r['source_locator']):r['sense_id'] for r, _, _ in proof.values()}
    require(len(seen) == len(ids), 'Duplicate source coordinate within an article')
    counts = defaultdict(Counter)
    for row, policy, entry_pos in sorted(proof.values(), key=source_order):
        language, entry, sense = (row[key] for key in ('language', 'entry_id', 'sense_id'))
        locator = row['source_locator']
        head = locator.rsplit(':', 1)[0] + '/headword/' + quote(row['spelling'], safe='')
        scope = head + '/sense/' + locator
        require(db.execute('SELECT 1 FROM sense WHERE id=?', (sense,)).fetchone() is None,
                f'Sense already admitted: {sense}')
        existing = db.execute('SELECT spelling,pos,language FROM entry WHERE id=?', (entry,)).fetchone()
        if existing is None:
            if not db.execute('SELECT 1 FROM entry WHERE language=? AND spelling=?', (language,row['spelling'])).fetchone():
                counts[language]['new_spellings'] += 1
            db.execute('INSERT INTO entry VALUES (?,?,?,?,?,?)',
                       (entry, row['spelling'], entry_pos, normalize(row['spelling']),
                        credit(manifest, policy, head, SENSE_MOD), language))
            counts[language]['new_entries'] += 1
        else:
            require(existing == (row['spelling'], entry_pos, language), f'Conflicting article identity: {entry}')
        position = db.execute('SELECT coalesce(max(position),0)+1 FROM sense WHERE entry_id=?',(entry,)).fetchone()[0]
        parent = None
        if row['parent_locator']:
            candidate = seen.get((entry, row['parent_locator'])) or TEI['persistent_id'](
                'sense', head + '/sense/' + row['parent_locator'], policy['snapshot'])
            if db.execute('SELECT 1 FROM sense WHERE id=? AND entry_id=?', (candidate,entry)).fetchone():
                parent = candidate
        db.execute('INSERT INTO sense VALUES (?,?,?,?,?,?)',
                   (sense, entry, position, credit(manifest, policy, scope, SENSE_MOD), row['pos'] or None,parent))
        counts[language]['senses'] += 1
        technical = row['category'] == 'unambiguous-technical-correction'
        if technical:
            counts[language]['technical'] += 1
        for index, value in enumerate(row['proposed_translation'].split(' | '), 1):
            ref = credit(manifest, policy, f'{scope}/display/{index}', TECHNICAL_MOD if technical else SENSE_MOD)
            origin = credit(manifest, policy, f'{scope}/quote/{index}' if not technical else f'{scope}/original-direct-ru',
                            SENSE_MOD)
            db.execute('INSERT INTO translation(sense_id,wording,search_key,attribution_id,origin_attribution_id,language) '
                       'VALUES (?,?,?,?,?,?)', (sense,value,normalize(value),ref,origin,'ru'))
            counts[language]['proposed_translations'] += 1
    return {language:{name: values[name] for name in ('senses','new_entries','new_spellings','proposed_translations','technical')}
            for language,values in sorted(counts.items())}


def verify_preservation(db, base):
    db.execute('ATTACH DATABASE ? AS baseline', ((base/'dictionary.sqlite').resolve().as_uri()+'?mode=ro',))
    for table in CORE + PRESERVED:
        require(not db.execute(f'SELECT * FROM baseline.{table} EXCEPT SELECT * FROM main.{table}').fetchone(),
                f'Existing rows changed: {table}')
        if table in PRESERVED:
            require(not db.execute(f'SELECT * FROM main.{table} EXCEPT SELECT * FROM baseline.{table}').fetchone(),
                    f'Unexpected additions: {table}')
    require(db.execute('PRAGMA main.integrity_check').fetchall() == [('ok',)]
            and not db.execute('PRAGMA main.foreign_key_check').fetchone(), 'SQLite integrity failed')


def approval_scope(approval, proposal_pin, base_pin):
    require(set(approval) == {'owner','decision','date','response','usage','scope',
                             'proposal_sha256','baseline_manifest_sha256'}
            and all(isinstance(approval[key],str) and approval[key].strip() for key in ('owner','date','response'))
            and (approval['decision'], approval['usage'], approval['scope']) ==
            ('owner-approved', USAGE, 'all-proposed-senses')
            and approval['proposal_sha256'] == proposal_pin and approval['baseline_manifest_sha256'] == base_pin,
            'Owner approval does not bind this exact proposal, baseline and usage')


def build(args, target):
    proposal = pinned(args.proposal,args.proposal_sha256)
    permission = pinned(args.approval,args.approval_sha256)
    base_pins = proposal['baseline']
    approval_scope(permission,args.proposal_sha256,base_pins['manifest.json'])
    manifest = pinned(args.baseline/'manifest.json',base_pins['manifest.json'])
    db_file = args.baseline/'dictionary.sqlite'
    require(proposal['status'] == 'exact-id-proposal-pending-owner' and proposal['apk_allowed'] is False
            and proposal['allowed_use'] == USAGE and manifest['schema_version'] == 5
            and manifest['editorial_admission']['decision'] == 'owner-approved'
            and manifest['database_sha256'] == base_pins['dictionary.sqlite']
            and checksum(db_file) == base_pins['dictionary.sqlite'], 'Baseline or proposal contract differs')
    proof = verify_sources(proposal,args.staging,args.archives,manifest)
    dest = target/'dictionary.sqlite'
    shutil.copyfile(db_file,dest)
    with closing(sqlite3.connect(dest,uri=True)) as db:
        db.execute('PRAGMA foreign_keys=ON')
        with db:
            counts = insert_rows(db,manifest,proof)
            require(counts == proposal['counts'] and len(proof) == proposal['proposed_senses'],
                    f'Actual language inventory differs: {counts}')
            verify_preservation(db,args.baseline)
            manifest['counts'].update({table:db.execute(f'SELECT count(*) FROM main.{table}').fetchone()[0] for table in CORE})
    manifest['database_sha256'] = checksum(dest)
    history = manifest.setdefault('additive_admissions',[])
    require(not any(item['proposal_sha256'] == args.proposal_sha256 for item in history), 'Proposal already admitted')
    history.append(dict(proposal_sha256=args.proposal_sha256, approval_sha256=args.approval_sha256,
                        rollback=base_pins, decision='owner-approved', usage=USAGE, languages=counts,
                        sense_ids=sorted(proof)))
    output = target/'manifest.json'
    output.write_text(canonical_json(manifest)+'\n',encoding='utf-8',newline='\n')
    require(output.stat().st_size <= MAX_MANIFEST and dest.stat().st_size <= MAX_DATABASE,
            'Candidate exceeds existing package size limits')
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=('build','validate'))
    for name in ('baseline','proposal','approval','staging','archives','output'):
        parser.add_argument('--'+name, type=Path, required=True)
    for name in ('proposal-sha256','approval-sha256'):
        parser.add_argument('--'+name, required=True)
    parser.add_argument('--manifest-sha256')
    args = parser.parse_args()
    if args.mode == 'validate':
        require(args.manifest_sha256 is not None, 'Validation needs an independently supplied manifest fingerprint')
        pinned(args.output/'manifest.json',args.manifest_sha256)
    else:
        require(not args.output.exists(), 'Choose a new candidate directory')
        args.output.parent.mkdir(exist_ok=True,parents=True)
    if args.mode == 'build':
        with TemporaryDirectory(dir=args.output.parent) as temp:
            target = Path(temp)/'pair'
            target.mkdir()
            doc = build(args,target)
            target.rename(args.output)
    else:
        with TemporaryDirectory() as temp:
            target = Path(temp)
            doc = build(args,target)
            for name in ('manifest.json','dictionary.sqlite'):
                require(checksum(target/name) == checksum(args.output/name), f'Package differs: {name}')
    print(json.dumps(dict(counts=doc['counts'], batch=doc['additive_admissions'][-1]['languages'],
                          manifest_sha256=checksum(args.output/'manifest.json'),
                          database_sha256=doc['database_sha256']),ensure_ascii=False,indent=2))


if __name__ == '__main__':
    main()
