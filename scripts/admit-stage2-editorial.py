"""Materialize a v5 dictionary from explicitly approved editorial fields and the v4 baseline."""
import argparse
from contextlib import closing
from hashlib import sha256
import json
from pathlib import Path
import re
import runpy
import shutil
import sqlite3
from tempfile import TemporaryDirectory
import unicodedata

REVIEW = runpy.run_path(str(Path(__file__).with_name('review-stage2-editorial.py')))
digest = REVIEW['digest']
read = REVIEW['read']
write = REVIEW['write']
CATALOG = REVIEW['PREPARE']['CATALOG']
from research_german_package import MAX_DATABASE, MAX_MANIFEST, canonical_json  # noqa: E402
import editorial_metadata  # noqa: E402
BASE_PIN = CATALOG['PIN']
VERSION = REVIEW['VERSION']
EXTENSION_VERSION = 'stage2-collection-extension-v2'
EXTENSION_SCOPE = '28-added-collection-senses'
COMBINED_VERSION = 'stage2-combined-editorial-v1'
EXTENSION_PARENT = 'bf7911e4ffab559b283c3d0a34d50d70e2a14128263f21a4f7167948c4042302'
USAGE = 'internal-research-apk'
ORIGINAL_SOURCE = 'https://github.com/Lizalip/Lexiflow/blob/feature/stage2/docs/STAGE2_EDITORIAL_ADMISSION_REVIEW.md'
MODIFICATION = 'research-local-v1: exact-sense editorial addition'
CORE = ('entry','sense','translation','form')
ADDITIONS = ('lexical_metadata','example','example_translation')


def connect(path):
    return sqlite3.connect(path.resolve().as_uri()+'?mode=ro', uri=True)


def integrity(db):
    if db.execute('PRAGMA integrity_check').fetchall() != [('ok',)] or db.execute('PRAGMA foreign_key_check').fetchone():
        raise ValueError('SQLite integrity or foreign keys failed')


def verify_pin(path, expected):
    if path.is_symlink() or not re.fullmatch('[a-f0-9]{64}',expected) or digest(path) != expected:
        raise ValueError(f'Unexpected SHA-256: {path.name}')


def stable_input(base, review, approval_file, requested_pin, approval_pin, *, baseline_pin=BASE_PIN,
                 required_refs=None, required_count=61445):
    verify_pin(base/'manifest.json',baseline_pin)
    original = read(base/'manifest.json')
    verify_pin(base/'dictionary.sqlite',original['database_sha256'])
    verify_pin(review/'manifest.json',requested_pin)
    meta = read(review/'manifest.json')
    extension = meta['version'] == EXTENSION_VERSION
    if meta['version'] not in (VERSION,EXTENSION_VERSION) or (
            meta['usage'],meta['apk_allowed'],meta['baseline_sha256']) != ('review-only',False,baseline_pin):
        raise ValueError('Wrong editorial candidate or baseline')
    if extension and (meta.get('scope'),meta.get('previous_candidate_sha256'),
                      meta.get('original_inventory_sha256')) != (
            EXTENSION_SCOPE,EXTENSION_PARENT,CATALOG['EDITORIAL_PIN']):
        raise ValueError('Wrong extension scope or inventory binding')
    verify_pin(review/'review.json',meta['review_sha256'])
    verify_pin(review/'inventory.json',meta['inventory_sha256'])
    if required_refs is None:
        original_refs = CATALOG['verify'](base)
        if len(original_refs) != 96:
            raise ValueError('Expected all 96 approved editorial references')
        required_refs = original_refs
        if extension:
            required_refs = {sense: ref for sense,ref in CATALOG['verify_catalog'](base,verbose=False).items()
                             if sense not in original_refs}
            if len(required_refs) != 28:
                raise ValueError('Expected exactly 28 additional accepted senses')
    rows = read(review/'review.json')
    refs = {row['sense_id']:(row['language'],row['entry_id']) for row in rows}
    if refs != required_refs or len(rows) != len(refs):
        raise ValueError('Editorial references no longer match the approved collection scope')
    verify_pin(approval_file,approval_pin)
    approval = read(approval_file)
    if (approval.get('candidate_sha256'),approval.get('baseline_sha256'),approval.get('usage'),
            approval.get('decision')) != (requested_pin,baseline_pin,USAGE,'owner-approved'):
        raise ValueError('Owner approval must match this exact review, baseline and usage')
    if extension and approval.get('candidate_scope') != EXTENSION_SCOPE:
        raise ValueError('Extension approval must explicitly name its scope')
    if not isinstance(approval.get('owner'),str) or not approval['owner'].strip():
        raise ValueError('Owner attribution is required')
    licenses = meta['source_licenses']
    expected_licenses = set() if extension else set(original['multilingual_admission']['languages'])
    if set(licenses) != expected_licenses:
        raise ValueError('Source license inventory differs from baseline')
    for language, license_record in licenses.items():
        filename = f'{language}-COPYING.txt'
        if filename != license_record['file']:
            raise ValueError('Unexpected license filename')
        verify_pin(review/filename,license_record['sha256'])
        licensed = original['multilingual_admission']['languages'][language]['license_text'].encode('utf-8')
        if licensed != (review/filename).read_bytes():
            raise ValueError('License text does not match the admitted source')
    fields = {}
    with closing(connect(base/'dictionary.sqlite')) as db:
        integrity(db)
        if db.execute('PRAGMA user_version').fetchone()[0] != 4 or (
                db.execute('SELECT count(*) FROM sense').fetchone()[0] != required_count):
            raise ValueError('Unexpected input v4 or sense count')
        for row in rows:
            actual = db.execute(
                "SELECT e.language,e.id,e.spelling,coalesce(nullif(s.pos,''),e.pos),e.attribution_id,s.attribution_id "
                "FROM sense s JOIN entry e ON s.entry_id=e.id WHERE s.id=?",(row['sense_id'],)).fetchone()
            if actual != (row['language'],row['entry_id'],row['spelling'],row['pos'],*row['accepted_attribution']):
                raise ValueError('Wrong sense identity or source attribution')
            translations = [item[0] for item in db.execute(
                "SELECT wording FROM translation WHERE sense_id=? AND language='ru' ORDER BY id",(row['sense_id'],))]
            if translations != row['translations']:
                raise ValueError('Russian translations differ from the accepted package')
            for item in row['fields']:
                key = row['sense_id'],item['id']
                if key in fields:
                    raise ValueError('Duplicate editorial field')
                fields[key] = row,item
    requested = approval.get('fields')
    if not isinstance(requested,list) or not requested:
        raise ValueError('Approval needs a nonempty explicit field list')
    chosen = {}
    for selected in requested:
        if not isinstance(selected,dict) or set(selected) != {'sense_id','field_id'}:
            raise ValueError('Approval must identify a specific sense and field')
        key = selected['sense_id'],selected['field_id']
        if key in chosen or key not in fields:
            raise ValueError('Duplicate or foreign approved field')
        row,item = fields[key]
        if item['recommendation'] != REVIEW['RECOMMEND']:
            raise ValueError(f'Field pending or not recommended: {key}')
        field_id = item['id']
        if not re.fullmatch(r'definition|grammar|(?:example|ipa):[1-9][0-9]*',field_id):
            raise ValueError('Unsupported field ID')
        kind = field_id.split(':')[0]
        value = item['value']
        if kind in ('definition','grammar','example') and item['origin'] == 'lexiflow-original-ai-assisted':
            if approval.get('original_rights') != 'authorized-by-owner-for-internal-demo':
                raise ValueError('Explicit rights confirmation required for original material')
            if kind in ('definition','grammar'):
                text(value)
            elif not isinstance(value,dict) or set(value) != {'text','russian'}:
                raise ValueError('Example needs an exact source sentence and Russian translation')
            else:
                text(value['text'])
                text(value['russian'])
        elif not extension and kind == 'ipa' and item['origin'] == 'freedict-tei':
            text(value)
            evidence = item['evidence']
            if (evidence['source_credit'] != row['accepted_attribution'][0]
                    or row['spelling'] not in evidence['orth'] or row['language'] not in licenses):
                raise ValueError('Pronunciation provenance does not match the accepted entry')
            index,locator,_ = original['attributions'][evidence['source_credit']]
            if (original['policies'][index]['source_url'] != licenses[row['language']]['source']['release_url']
                    or not locator.startswith(evidence['source_entry'])
                    or not evidence['source_sense'].startswith(evidence['source_entry']+':')):
                raise ValueError('Invalid source locator for pronunciation')
        else:
            raise ValueError('Unsupported field or attribution')
        chosen[key] = row,item
    return original, (meta, approval, chosen, requested_pin, approval_pin, refs)


def text(value):
    if (not isinstance(value,str) or not value.strip() or value != value.strip()
            or len(value) > 1000 or any(ord(char) < 32 for char in value)):
        raise ValueError('Invalid editorial text')


def scope_manifest(scope):
    meta, approval, chosen, candidate_pin, approval_pin, _ = scope
    record = dict(version=meta['version'],candidate_sha256=candidate_pin,
                  approval_sha256=approval_pin,base_sha256=approval['baseline_sha256'],usage=USAGE,
                  apk_allowed=True,decision='owner-approved',fields=[list(key) for key in sorted(chosen)])
    if meta['version'] == EXTENSION_VERSION:
        record['candidate_scope'] = EXTENSION_SCOPE
    return record


def field_identity(row, item):
    kind = item['id'].split(':')[0]
    value = item['value']
    if kind == 'example':
        return (row['sense_id'], kind, *(unicodedata.normalize('NFC', value[key])
                                        for key in ('text', 'russian')))
    owner = row['entry_id'] if kind == 'ipa' else row['sense_id']
    return owner, kind, unicodedata.normalize('NFC', value)


def materialize(base, target, original, scopes):
    db_file = target/'dictionary.sqlite'
    shutil.copyfile(base/'dictionary.sqlite',db_file)
    fields = {}
    seen = set()
    for meta, _, chosen, candidate_pin, _, _ in scopes:
        policy = dict(source='LexiFlow editorial material',snapshot=candidate_pin,source_url=ORIGINAL_SOURCE,
                      license_id='LexiFlow internal research permission',terms_url=ORIGINAL_SOURCE,
                      attribution=meta['original_credit'])
        for key, (row, item) in chosen.items():
            identity = field_identity(row, item)
            if key in fields or (len(scopes) > 1 and identity in seen):
                raise ValueError(f'Duplicate editorial material: {key}')
            seen.add(identity)
            fields[key] = row, item, policy
    modifications = original['modifications']
    if MODIFICATION not in modifications:
        modifications.append(MODIFICATION)

    def credit(row,item,policy,suffix=''):
        if item['origin'] == 'freedict-tei':
            index,_,_ = original['attributions'][item['evidence']['source_credit']]
            locator = item['evidence']['source_entry']+'/'+item['id']+'/'+row['language']
            source_policy = original['policies'][index]
        else:
            if policy not in original['policies']:
                original['policies'].append(policy)
                original['sources'].append([policy[k] for k in ('source','snapshot','source_url')])
            index = original['policies'].index(policy)
            source_policy = policy
            locator = row['sense_id']+'/'+item['id']+suffix
        record = dict(source_policy,locator=locator,modification=MODIFICATION)
        key = sha256(json.dumps(record,sort_keys=True).encode()).hexdigest()
        original['attributions'][key] = [index,locator,modifications.index(MODIFICATION)]
        return key

    with closing(sqlite3.connect(db_file,uri=True)) as db, db:
        db.execute('PRAGMA foreign_keys=ON')
        editorial_metadata.upgrade(db)
        if len(scopes) > 1:
            baseline_values = set(
                (owner, 'grammar' if kind == 'usage' else kind, unicodedata.normalize('NFC', value))
                for owner, kind, value in db.execute(
                    "SELECT coalesce(sense_id,entry_id),kind,value FROM lexical_metadata "
                    "WHERE kind IN ('ipa','definition','usage')"))
            baseline_values.update(
                (owner,'example',unicodedata.normalize('NFC',body),unicodedata.normalize('NFC',translated))
                for owner,body,translated in db.execute(
                    'SELECT e.sense_id,e.body,t.body FROM example e JOIN example_translation t ON e.id=t.example_id'))
            if seen & baseline_values:
                raise ValueError('Duplicate editorial material already exists in the baseline')
        for row,item,policy in (fields[key] for key in sorted(fields)):
            value = item['value']
            if item['id'] in ('definition','grammar'):
                db.execute("INSERT INTO lexical_metadata(sense_id,kind,value,lang,attribution_id) "
                           "VALUES (?,?,?,?,?)",(row['sense_id'],
                           'definition' if item['id']=='definition' else 'usage',value,row['language'],credit(row,item,policy)))
            elif item['id'].startswith('example:'):
                identifier = db.execute('INSERT INTO example(sense_id,body,attribution_id) VALUES (?,?,?)',
                                        (row['sense_id'],value['text'],credit(row,item,policy,'/original'))).lastrowid
                db.execute('INSERT INTO example_translation(example_id,body,attribution_id) VALUES (?,?,?)',
                           (identifier,value['russian'],credit(row,item,policy,'/ru')))
            else:
                db.execute("INSERT INTO lexical_metadata(entry_id,kind,value,lang,attribution_id) "
                           "VALUES (?,'ipa',?,?,?)",(row['entry_id'],value,row['language'],credit(row,item,policy)))
        db.execute('ATTACH DATABASE ? AS baseline',((base/'dictionary.sqlite').resolve().as_uri()+'?mode=ro',))
        for table in CORE + ADDITIONS:
            if db.execute(f'SELECT * FROM baseline.{table} EXCEPT SELECT * FROM main.{table}').fetchone() or (
               table in CORE and db.execute(f'SELECT * FROM main.{table} EXCEPT SELECT * FROM baseline.{table}').fetchone()):
                raise ValueError(f'Existing dictionary rows changed: {table}')
        integrity(db)
        editorial_metadata.verify_languages(db)
        for table in ADDITIONS:
            original['counts'][table] = db.execute(f'SELECT count(*) FROM main.{table}').fetchone()[0]
    original['database_sha256'] = digest(db_file)
    original['schema_version'] = 5
    original['lexical_metadata_contract'] = editorial_metadata.CONTRACT
    original['sources'].sort()
    admission = scope_manifest(scopes[0])
    if len(scopes) > 1:
        admission.update(version=COMBINED_VERSION,fields=[list(key) for key in sorted(fields)],
                         scopes=[scope_manifest(scope) for scope in scopes])
    original['editorial_admission'] = admission
    manifest = target/'manifest.json'
    manifest.write_text(canonical_json(original)+'\n',encoding='utf-8',newline='\n')
    if db_file.stat().st_size > MAX_DATABASE or manifest.stat().st_size > MAX_MANIFEST:
        raise ValueError('Editorial dictionary exceeds the existing v4 package size limits')


def run(mode,base,review,approval_file,candidate_pin,approval_pin,output, *,
        extension=None, extension_fixture=None, **fixture):
    if extension is not None and (len(extension) != 4 or any(value is None for value in extension)):
        raise ValueError('Combined admission requires the second review, approval and both pins')
    destination = output.resolve()
    inputs = (base,review) if extension is None else (base,review,extension[0])
    if any(destination.is_relative_to(folder.resolve()) for folder in inputs):
        raise ValueError('Output must remain separate from the baseline and review inputs')
    original, core = stable_input(base,review,approval_file,candidate_pin,approval_pin,**fixture)
    scopes = [core]
    if extension is not None:
        _, additional = stable_input(base,*extension,**(extension_fixture or fixture))
        if (core[0]['version'], additional[0]['version']) != (VERSION,EXTENSION_VERSION):
            raise ValueError('Combined admission requires the core and extension candidate scopes')
        if core[5].keys() & additional[5].keys():
            raise ValueError('Editorial candidate sense scopes overlap')
        scopes.append(additional)
    if mode == 'build' and output.exists():
        raise FileExistsError(output)
    output.parent.mkdir(parents=True,exist_ok=True)
    with TemporaryDirectory(dir=output.parent) as temp:
        target = Path(temp)/'candidate'
        target.mkdir()
        materialize(base,target,original,scopes)
        if mode == 'build':
            target.rename(output)
        else:
            names = ('manifest.json','dictionary.sqlite')
            if output.is_symlink() or set(names) != {p.name for p in output.iterdir()}:
                raise ValueError('Unexpected materialized candidate files')
            for name in names:
                verify_pin(output/name,digest(target/name))
    print(digest(output/'manifest.json'))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode',choices=('build','validate'))
    for argument in ('base','review','approval_file','output'):
        parser.add_argument(argument,type=Path)
    parser.add_argument('--candidate-sha256',required=True)
    parser.add_argument('--approval-sha256',required=True)
    parser.add_argument('--manifest-sha256')
    parser.add_argument('--extension-review',type=Path)
    parser.add_argument('--extension-approval',type=Path)
    parser.add_argument('--extension-candidate-sha256')
    parser.add_argument('--extension-approval-sha256')
    args = parser.parse_args()
    extension = (args.extension_review,args.extension_approval,
                 args.extension_candidate_sha256,args.extension_approval_sha256)
    run(args.mode,args.base,args.review,args.approval_file,args.candidate_sha256,args.approval_sha256,
        args.output,extension=extension if any(value is not None for value in extension) else None)
    if args.manifest_sha256 is not None:
        verify_pin(args.output/'manifest.json',args.manifest_sha256)
