"""Build an explicitly approved subset or a separate languagecheck fixture."""
import argparse
import csv
import hashlib
import io
import json
import sqlite3
from contextlib import closing
from pathlib import Path
from tempfile import TemporaryDirectory

from prototype import integrity
from release_package import MAX_DATABASE, MAX_MANIFEST, checksum, connect, read_manifest, schema_objects
from research_german_package import (BASELINE, DDL, TABLE_NAMES, canonical_json, compile_german,
                                     csv_bytes, load_inputs, render_manifest, sample, validate_candidate)
from research_package import validate_research_pair

SCHEMA = DDL + """
ALTER TABLE sense ADD COLUMN pos TEXT;
ALTER TABLE sense ADD COLUMN parent_sense_id TEXT REFERENCES sense(id);
"""
FIXTURE_VERSION = 'research-language-fixture'
REVIEW_FIELDS = {'reviewer', 'decision', 'notes'}
DECISIONS = {'accept', 'reject', 'revise', 'uncertain'}


def decisions(review, canonical, authorization, candidate_digest):
    """Validate the immutable columns and an owner-authored explicit scope."""
    permission = read_manifest(authorization)
    if (set(permission) != {'owner', 'candidate_manifest_sha256', 'review_sha256', 'sense_ids'}
            or not isinstance(permission['owner'], str) or not permission['owner'].strip()
            or permission['candidate_manifest_sha256'] != candidate_digest
            or permission['review_sha256'] != checksum(review)):
        raise ValueError('authorization does not match the candidate and reviewed CSV')
    expected = {row['sense_id']: row for row in csv.DictReader(io.StringIO(canonical.decode('utf-8-sig')))}
    accepted, seen = set(), set()
    with review.open(encoding='utf-8-sig', newline='') as stream:
        reader = csv.DictReader(stream)
        if reader.fieldnames != list(next(iter(expected.values()))):
            raise ValueError('unexpected review columns')
        for row in reader:
            sid = row['sense_id']
            if sid in seen or sid not in expected or set(row) != set(reader.fieldnames) or None in row.values():
                raise ValueError('unknown, repeated or malformed reviewed sense')
            seen.add(sid)
            if any(row[key] != expected[sid][key] for key in row.keys() - REVIEW_FIELDS):
                raise ValueError('review changed immutable source data')
            decision = row['decision'].strip()
            if not decision:
                continue
            if decision not in DECISIONS or not row['reviewer'].strip() or (
                    decision in {'reject','revise'} and not row['notes'].strip()):
                raise ValueError('incomplete editorial decision')
            if decision == 'accept':
                accepted.add(sid)
    scope = permission['sense_ids']
    if (not isinstance(scope, list) or not scope or not all(isinstance(sid, str) for sid in scope)
            or len(scope) != len(set(scope)) or not set(scope) <= accepted):
        raise ValueError('each authorized sense must have an explicit acceptance')
    return set(scope), permission


def fixture_records():
    rows = [('Straße', 'n', 'улица', 'n'), ('Gebäude', 'n', 'зда́ние', 'n'),
            ('Schal', 'n', 'шарф', 'n'), ('schal', 'adj', 'пресный', 'adj'),
            ('über', 'prep', 'над', 'prep')]
    result = []
    for i, (word, pos, translation, sense_pos) in enumerate(rows,1):
        locator = f'deu-rus:2025.11.23:{i}'
        senses = [dict(id=locator+':1', parent_id=None, translations=[translation], pos=[sense_pos])]
        if i == 1:
            senses.append(dict(id=locator+':2', parent_id=locator+':1', translations=['дорога'], pos=['phrase']))
        result.append(dict(id=locator, selected_spellings=[word], pos=[pos], senses=senses))
    return result, {word: i for i,(word,*_) in enumerate(rows,1)}


def select(compiled, scope):
    entries, senses, translations, editorial, policy, links, rejects = compiled
    senses = [row for row in senses if row[0] in scope]
    wanted_entries = {row[1] for row in senses}
    entries = [row for row in entries if row[0] in wanted_entries]
    translations = [row for row in translations if row[0] in scope]
    editorial = [row for row in editorial if row['sense_id'] in scope]
    refs = {row[4] for row in entries} | {row[3] for row in senses} | {row[3] for row in translations}
    links = {ref: locator for ref, locator in links.items() if ref in refs}
    return entries, senses, translations, editorial, policy, links, rejects


def prepare(args):
    if args.fixture:
        if any((args.staging, args.archives, args.candidate, args.review, args.authorization)):
            raise ValueError('languagecheck fixture cannot consume editorial or staged material')
        if any(checksum(args.baseline/name) != sha for name, sha in BASELINE.items()):
            raise ValueError('unexpected EN/RU fixture baseline')
        baseline = validate_research_pair(args.baseline)
        records, ranks = fixture_records()
        # Explicit fixture attribution with a synthetic source and namespace.
        source = {'release_url': 'https://example.invalid/lexiflow-fixture'}
        compiled = list(compile_german(records, ranks, source, 'f'*64))
        policy = dict(compiled[4], source='LexiFlow synthetic fixture', license_id='fixture',
                      terms_url='https://example.invalid/lexiflow-fixture', attribution='Synthetic DE test data')
        refs = {ref: hashlib.sha256(json.dumps(dict(policy, locator=loc,
                    modification='research-local-v1: synthetic fixture'), sort_keys=True).encode()).hexdigest()
                for ref, loc in compiled[5].items()}
        compiled[0] = [(*row[:4],refs[row[4]],row[5]) for row in compiled[0]]
        compiled[1] = [(*row[:3],refs[row[3]]) for row in compiled[1]]
        compiled[2] = [(*row[:3],refs[row[3]],refs[row[4]],row[5]) for row in compiled[2]]
        compiled[4] = policy
        compiled[5] = {refs[ref]: loc for ref,loc in compiled[5].items()}
        return baseline, compiled, source, {}, b'', None
    if not all((args.staging, args.archives, args.candidate, args.review, args.authorization)):
        raise ValueError('real DE requires the candidate, review, authorization, staging and archives')
    inputs = load_inputs(args.baseline,args.staging,args.archives)
    baseline, records, ranks, source, reverse, license_text = inputs
    compiled = compile_german(records,ranks,source)
    validate_candidate(args.candidate,args.baseline,inputs,compiled)
    scope, permission = decisions(args.review,csv_bytes(sample(compiled[3])),args.authorization,
                                  checksum(args.candidate/'manifest.json'))
    evidence = {key: permission[key] for key in ('candidate_manifest_sha256','review_sha256','sense_ids')}
    evidence['decision_sha256'] = checksum(args.authorization)
    return baseline, select(compiled,scope), source, reverse, license_text, evidence


def populate(dest, base, compiled, schema=SCHEMA, include_baseline=True):
    dest.executescript(schema)
    dest.execute('PRAGMA foreign_keys=ON')
    dest.execute('ATTACH DATABASE ? AS baseline', ((base/'dictionary.sqlite').resolve().as_uri()+'?mode=ro',))
    entries, senses, translations, editorial = compiled[:4]
    origins = {(row['entry_id'],row['original_sense']): row['sense_id'] for row in editorial}
    details = {row['sense_id']: (row['pos'] or None, origins.get((row['entry_id'],row['original_parent'])))
               for row in editorial}
    with dest:
        for table in TABLE_NAMES if include_baseline else ():
            if table == 'sense':
                dest.execute('INSERT INTO sense(id,entry_id,position,attribution_id) SELECT * FROM baseline.sense ORDER BY id')
            else:
                dest.execute(f'INSERT INTO {table} SELECT * FROM baseline.{table} ORDER BY id')
        dest.executemany('INSERT INTO entry VALUES (?,?,?,?,?,?)',entries)
        # Source traversal is parent-first. Only a retained parent in the very same article is linked.
        dest.executemany('INSERT INTO sense VALUES (?,?,?,?,?,?)', [(*row,*details[row[0]]) for row in senses])
        dest.executemany('INSERT INTO translation(sense_id,wording,search_key,attribution_id,origin_attribution_id,language) '
                         'VALUES (?,?,?,?,?,?)',translations)


def manifest_for(db, data, fixture):
    baseline, compiled, source, reverse, licensing, permission = data
    result = render_manifest(baseline, compiled, source, reverse, db, csv_bytes(sample(compiled[3])))
    if fixture:
        result['corpus_version'] = FIXTURE_VERSION
        result['modifications'][-1] = 'research-local-v1: synthetic fixture'
        result['german_admission'] = {'status':'synthetic_fixture','apk_allowed':False}
    else:
        result['german_admission'].update(status='owner_approved', apk_allowed=True, authorization=permission,
                                          license_text=licensing.decode('utf-8'))
        result['corpus_version'] += '-approved'
    return result


def validate(output, base, data, fixture, digest=None, *, make_manifest=manifest_for, load_database=populate):
    if (output.is_symlink() or {p.name for p in output.iterdir()} != {'dictionary.sqlite','manifest.json'}
            or any(p.is_symlink() or not p.is_file() for p in output.iterdir())):
        raise ValueError('expected a local v4 dictionary pair')
    db, meta = output/'dictionary.sqlite', output/'manifest.json'
    if db.stat().st_size > MAX_DATABASE or meta.stat().st_size > MAX_MANIFEST:
        raise ValueError('v4 package exceeds size limit')
    if digest is not None and checksum(meta) != digest:
        raise ValueError('v4 package does not match the pinned build digest')
    if canonical_json(read_manifest(meta)) != canonical_json(make_manifest(db,data,fixture)):
        raise ValueError('v4 manifest or provenance mismatch')
    with connect(db,'ro') as actual, closing(sqlite3.connect(':memory:',uri=True)) as expected:
        load_database(expected,base,data[1])
        integrity(actual)
        if (actual.execute('PRAGMA user_version').fetchone() != expected.execute('PRAGMA user_version').fetchone()
                or schema_objects(actual) != schema_objects(expected)):
            raise ValueError('SQLite schema mismatch')
        if actual.execute('SELECT id FROM entry INTERSECT SELECT id FROM sense').fetchone():
            raise ValueError('duplicate persistent ID')
        expected.execute('ATTACH DATABASE ? AS candidate',(db.resolve().as_uri()+'?mode=ro',))
        for table in TABLE_NAMES:
            if any(expected.execute(f'SELECT * FROM {a}.{table} EXCEPT SELECT * FROM {b}.{table}').fetchone()
                   for a,b in (('main','candidate'),('candidate','main'))):
                raise ValueError(f'v4 package row mismatch in {table}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=('build','validate'))
    parser.add_argument('--fixture', action='store_true')
    for name in ('baseline','staging','archives','candidate','review','authorization','output'):
        parser.add_argument('--'+name, type=Path, required=name in ('baseline','output'))
    parser.add_argument('--digest')
    args = parser.parse_args()
    data = prepare(args)
    if args.mode == 'validate':
        validate(args.output,args.baseline,data,args.fixture,args.digest)
    else:
        if args.output.exists():
            raise FileExistsError(args.output)
        args.output.parent.mkdir(parents=True,exist_ok=True)
        with TemporaryDirectory(dir=args.output.parent) as tmp:
            output = Path(tmp)/'dictionary'
            output.mkdir()
            db = output/'dictionary.sqlite'
            with closing(sqlite3.connect(db,uri=True)) as dest:
                populate(dest,args.baseline,data[1])
            (output/'manifest.json').write_text(canonical_json(manifest_for(db,data,args.fixture))+'\n',
                                                encoding='utf-8',newline='\n')
            validate(output,args.baseline,data,args.fixture,args.digest)
            output.rename(args.output)
    print(checksum(args.output/'manifest.json'))


if __name__ == '__main__':
    main()
