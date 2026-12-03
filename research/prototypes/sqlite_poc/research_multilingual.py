"""Prepare editorial queues and build a pinned multilingual research package."""
import argparse
import hashlib
import json
import sqlite3
import editorial_metadata
from contextlib import closing
from pathlib import Path
from tempfile import TemporaryDirectory

from release_package import checksum, read_manifest
from research_german_admission import SCHEMA, decisions, fixture_records, populate, select, validate
from research_german_package import (ARCHIVES, BASELINE, MODIFICATION, TABLE_NAMES, canonical_json,
                                     compile_language, csv_bytes, sample, source_inputs, staging_pins, verify_hashes)
from research_package import validate_research_pair

LANGUAGES = ('en','de','es','fr','it')
DDL = SCHEMA.replace("CHECK(language IN ('en','ru','de'))","CHECK(language IN ('en','ru','de','es','fr','it'))")
FIXTURE_VERSION = 'research-multilingual-fixture'
FIXTURE_MODIFICATION = 'research-local-v1: synthetic fixture'
USAGE = 'internal-research-apk'
FIXTURES = {
    'es': [('niño','ребёнок'),('edificio','здание'),('viaje','путешествие'),('café','кофе')],
    'fr': [('école','школа'),('bâtiment','здание'),('jardin','сад'),('livre','книга')],
    'it': [('città','город'),('edificio','здание'),('mare','море'),('libro','книга')],
}


def editorial(staging, archives, language):
    entries, ranks, source, reverse, license_text = source_inputs(staging,archives,language)
    compiled = compile_language(entries,ranks,source,language,ARCHIVES[source['pair']])
    rows = compiled[3]
    samples = csv_bytes(sample(rows,language))
    queue = csv_bytes([dict(row,stratum='complete_queue') for row in rows])
    evidence = dict(language=language,status='pending_linguistic_review',
                    staging=staging_pins(language),source=source,reverse_source_diagnostic_only=reverse,
                    archive_sha256=ARCHIVES[source['pair']], unique_spellings=len({row[1] for row in compiled[0]}),
                    entries=len(compiled[0]), senses=len(rows), translations=len(compiled[2]), rejected=compiled[6],
                    sample_sha256=hashlib.sha256(samples).hexdigest(),
                    queue_sha256=hashlib.sha256(queue).hexdigest(), sample_rows=len(sample(rows,language)))
    return compiled, samples, queue, evidence, license_text


def synthetic(language):
    if language == 'de':
        rows,ranks = fixture_records()
    else:
        rows = [dict(id=f'fixture/{language}/{i}', selected_spellings=[word],pos=['n'],
                     senses=[dict(id=f'fixture/{language}/{i}/sense',parent_id=None,translations=[text],pos=['n'])])
                for i,(word,text) in enumerate(FIXTURES[language],1)]
        ranks = {word:i for i,(word,_) in enumerate(FIXTURES[language],1)}
    url = f'https://example.invalid/lexiflow-fixture/{language}'
    snapshot = hashlib.sha256(url.encode()).hexdigest()
    policy = dict(source='LexiFlow synthetic fixture',snapshot=snapshot,source_url=url,
                  license_id='fixture',terms_url=url,attribution=f'Synthetic {language.upper()} test data')
    return compile_language(rows,ranks,{'release_url':url},language,snapshot,policy,FIXTURE_MODIFICATION)


def prepare(args):
    verify_hashes(args.baseline,BASELINE)
    baseline = validate_research_pair(args.baseline)
    if args.fixture:
        if any((args.staging,args.archives,args.plan)):
            raise ValueError('fixture cannot consume any real source or decisions')
        return baseline, (LANGUAGES,{lang:(synthetic(lang),{},b'') for lang in LANGUAGES[1:]})
    if not all((args.staging,args.archives,args.plan)):
        raise ValueError('real package requires staging, archives and an owner plan')
    plan = read_manifest(args.plan)
    if (set(plan) != {'owner','usage','include_en','languages'} or plan['usage'] != USAGE
            or type(plan['include_en']) is not bool or not isinstance(plan['owner'],str) or not plan['owner'].strip()
            or not isinstance(plan['languages'],dict) or not set(plan['languages']) <= set(LANGUAGES[1:])):
        raise ValueError('invalid owner plan or research usage')
    languages = tuple(lang for lang in LANGUAGES if (lang == 'en' and plan['include_en']) or lang in plan['languages'])
    if not languages:
        raise ValueError('package has no study languages')
    batches = {}
    for language in languages:
        if language == 'en':
            continue
        spec = plan['languages'][language]
        if set(spec) != {'review','authorization','scope'} or spec['scope'] not in ('sample','queue'):
            raise ValueError('expected reviewed scope and authorization per language')
        compiled,samples,queue,evidence,license_text = editorial(args.staging,args.archives,language)
        candidate = hashlib.sha256(canonical_json(evidence).encode()).hexdigest()
        review,authorization = (args.plan.parent/spec[key] for key in ('review','authorization'))
        scope, permission = decisions(review,samples if spec['scope']=='sample' else queue,authorization,candidate)
        proofs = dict(evidence,review_sha256=permission['review_sha256'], decision_sha256=checksum(authorization),
                      plan_sha256=checksum(args.plan), authorized_scope=spec['scope'], sense_ids=sorted(scope))
        batches[language] = select(compiled,scope),proofs,license_text
    return baseline, (languages,batches)


def write_rows(dest, base, assembly, metadata_fixture=False):
    languages,batches = assembly
    fields = tuple([row for compiled,_,_ in batches.values() for row in compiled[index]] for index in range(4))
    populate(dest,base,fields,schema=DDL,include_baseline='en' in languages)
    if metadata_fixture:
        editorial_metadata.upgrade(dest)
        with dest:
            dest.execute("""INSERT INTO lexical_metadata(sense_id,kind,value,lang,attribution_id)
                            SELECT s.id,'definition','Synthetic metadata for ' || e.spelling,e.language,s.attribution_id
                            FROM sense s JOIN entry e ON e.id=s.entry_id
                            WHERE e.language IN ('de','es','fr','it') ORDER BY s.id""")
            editorial_metadata.verify_languages(dest)


def manifest(db, data, fixture, metadata_fixture=False):
    baseline,(languages,batches) = data
    include_en = 'en' in languages
    result = dict(baseline) if include_en else {key: baseline[key] for key in ('normalization','unicode_version')}
    policies, links, modifications, sources = (
        list(baseline['policies']) if include_en else [],
        dict(baseline['attributions']) if include_en else {},
        list(baseline['modifications']) if include_en else [],
        list(baseline['sources']) if include_en else [],
    )
    counts = dict(baseline['counts']) if include_en else dict.fromkeys(TABLE_NAMES,0)
    mod = FIXTURE_MODIFICATION if fixture else MODIFICATION
    if batches and mod not in modifications:
        modifications.append(mod)
    for compiled,_,_ in batches.values():
        policy = compiled[4]
        index = len(policies)
        policies.append(policy)
        sources.append([policy[key] for key in ('source','snapshot','source_url')])
        links.update({ref:[index,loc,modifications.index(mod)] for ref,loc in compiled[5].items()})
        for table, rows in zip(('entry','sense','translation'),compiled[:3]):
            counts[table] += len(rows)
    result.update(package_format=3,schema_version=4,distribution_policy=baseline['distribution_policy'],
                  corpus_version=FIXTURE_VERSION if fixture else 'research-multilingual-approved',
                  language_pairs=[pair for lang in languages for pair in (f'{lang}-ru',f'ru-{lang}')],
                  database_sha256=checksum(db), counts=counts, policies=policies, attributions=links,
                  modifications=modifications, sources=sorted(sources),
                  multilingual_admission=dict(status='synthetic_fixture' if fixture else 'owner_approved',
                      usage='isolated-tests' if fixture else USAGE, apk_allowed=not fixture,
                      languages={lang:{**proof,'license_text':license_text.decode('utf-8')}
                                 for lang,(_,proof,license_text) in batches.items()}))
    if metadata_fixture:
        result['schema_version'] = 5
        result['lexical_metadata_contract'] = editorial_metadata.CONTRACT
        with closing(sqlite3.connect(db)) as parsed:
            counts['lexical_metadata'] = parsed.execute('SELECT count(*) FROM lexical_metadata').fetchone()[0]
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=('editorial','build','validate'))
    parser.add_argument('--language',choices=LANGUAGES[1:])
    parser.add_argument('--fixture',action='store_true')
    parser.add_argument('--metadata-fixture',action='store_true')
    for name in ('baseline','staging','archives','plan','output'):
        parser.add_argument('--'+name,type=Path,required=name=='output')
    parser.add_argument('--digest')
    args = parser.parse_args()
    if args.metadata_fixture and (not args.fixture or args.mode == 'editorial'):
        parser.error('metadata fixture requires a synthetic build or validation')
    from functools import partial
    load_database = partial(write_rows,metadata_fixture=args.metadata_fixture)
    make_manifest = partial(manifest,metadata_fixture=args.metadata_fixture)
    if args.mode == 'editorial':
        if not all((args.language,args.staging,args.archives)) or args.fixture:
            parser.error('editorial requires source paths and one language')
        _,samples,queue,evidence,license_text = editorial(args.staging,args.archives,args.language)
        args.output.mkdir(parents=True,exist_ok=False)
        (args.output/'sample.csv').write_bytes(samples)
        (args.output/'queue.csv').write_bytes(queue)
        (args.output/'COPYING.txt').write_bytes(license_text)
        (args.output/'candidate.json').write_bytes(canonical_json(evidence).encode())
        print(canonical_json(evidence))
        return
    if not args.baseline:
        parser.error('build and validate require the pinned baseline')
    data = prepare(args)
    if args.mode == 'build':
        if args.output.exists():
            raise FileExistsError(args.output)
        args.output.parent.mkdir(parents=True,exist_ok=True)
        with TemporaryDirectory(dir=args.output.parent) as tmp:
            target = Path(tmp)/'dictionary'
            target.mkdir()
            with closing(sqlite3.connect(target/'dictionary.sqlite',uri=True)) as dest:
                load_database(dest,args.baseline,data[1])
            (target/'manifest.json').write_bytes((canonical_json(make_manifest(target/'dictionary.sqlite',data,args.fixture))+'\n').encode())
            validate(target,args.baseline,data,args.fixture,args.digest,make_manifest=make_manifest,load_database=load_database)
            target.rename(args.output)
    else:
        validate(args.output,args.baseline,data,args.fixture,args.digest,make_manifest=make_manifest,load_database=load_database)
    print(checksum(args.output/'manifest.json'))


if __name__ == '__main__':
    main()
