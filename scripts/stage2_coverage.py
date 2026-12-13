"""Reconcile local, pinned Stage 2 coverage queues. Does not write dictionary data."""
import argparse
from contextlib import closing
from collections import Counter, defaultdict
import csv
import json
from pathlib import Path
import runpy

SCRIPTS = Path(__file__).resolve().parent
B = runpy.run_path(str(SCRIPTS/'prepare-stage2-additive-batch.py'))
AD = B['ADMISSION']
V = B['REVIEW']
T = AD['TEI']
require, digest, write = AD['require'], V['digest'], V['write_json']
LANG = V['LANGUAGES']
DATA = Path('research/data')
ROOT = DATA/'review'
BASE = DATA/'processed/stage2-first-additive-expansion'
A = ROOT/'stage2-reviewed-expansion-proposal-verified/next-editorial-batch'
LARGE = ROOT/'stage2-large-editorial-batch-01'
RAW = ROOT/'stage2-conservative-remainder'
FINAL = ROOT/'stage2-conservative-remainder-01'
STAT = ROOT/'stage2-coverage-inventory-01'
SAMPLES = {
    'stage2-p3c3-de':'0f18c96de60b244a0f9b8451819f8ae891d628c1c54faec3a8ef8ecf14db42f4',
    'stage2-p3c2-es':'0dd51bc861f4e74677e8ccd730a2e27b4b9cbf1114fcea923560565e15a2937d',
    'stage2-p3c2-fr-v2':'a9c0fab4717abb204c10e498213f475d48431b0891f455d4598471b167df830e',
    'stage2-p3c2-fr':'e90b8ca8e8e6353c0da9c55b846923f3c1e5ea0985184c6a60a829e8424081f9',
    'stage2-p3c2-it':'50167581c3470948dd0f15f92044bebf2cc8ab969c4000e8f851461e8bc6b694',
}
BIG_PIN = 'b114bf765385b8977986a7da269c4a7d343281441fd2048dd1de564dcff64909'
RAW_PIN = '39b2271abc0fc5fa729a76a62cc29a468344710f791bcdd0cb3149bb57b6dfda'


def checked(path, pin):
    raw = path.read_bytes()
    require(digest(raw) == pin, f'Fingerprint differs: {path.name}')
    return raw


def key(row):
    return row['language'], row['spelling']


def words(rows):
    return {key(row) for row in rows.values()}


def sealed(folder, pin):
    master = json.loads(checked(folder/'master-manifest.json',pin))
    records = json.loads(checked(folder/'inventory.json',master['inventory_sha256']))['records']
    require(json.loads(checked(folder/'manifest.json',master['batch_manifest_sha256']))['counts']
            == master['counts'], 'Different batch counts')
    rows = {}
    for lang, spec in master['archives'].items():
        path = folder/spec['file']
        payload = V['files'](path,spec['sha256'])
        meta, batch, _ = B['archive_input'](path,spec['sha256'],digest(payload['manifest.json']))
        require(meta['batch_manifest_sha256'] == master['batch_manifest_sha256']
                and meta['language'] == lang and meta['sources'][lang] == master['sources'][lang]
                and meta['baseline'] == master['baseline'] and len(batch) == spec['records']
                and not rows.keys() & batch.keys(), 'Cross-archive conflict')
        rows.update(batch)
    require(len(records) == len(rows) == len(words(rows))
            and len({r['sense_id'] for r in records}) == len(rows)
            and all(all(rows[r['sense_id']][k] == v for k,v in r.items()) for r in records),
            'Global inventory conflict')
    return master, rows


def history():
    def table(folder,name,pin):
        file, = (ROOT/folder).rglob(name)
        return V['csv_rows'](checked(file,pin))[1]
    audit = table('LexiFlow_Stage2_Dictionary_Full_Audit','all-queue-index.csv',V['AUDIT_SHA256'])
    register = table('LexiFlow_Stage2_Dictionary_Expansion_final',
                     'combined-2523-unique-review-register.csv',V['REVIEWED_SHA256'])
    groups = {'register':set(register)}
    for name,pin in SAMPLES.items():
        rows = V['csv_rows'](checked(ROOT/name/'sample.csv',pin))[1]
        groups[name] = set(rows)
    groups['handoff'] = set(B['load_rows'](ROOT/'stage2-expansion-editorial-handoff/source-context.jsonl',
        '0a4dad4ab4519362bbd7e01c57b61950716fa782d2cec432bc115b7d0bfecc46'))
    groups['deferred'] = {r['sense_id'] for r in json.loads(checked(A.parent/'excluded.json',
        'b9a4520ffbb5f5ca7f8c6e67704919b7f3093fd2fbe1d0b4eb0b04775e9b4614'))}
    groups['smoke'] = set(B['load_rows'](ROOT/'stage2-expansion-selection-smoke-20261213/next-editorial-batch/source-context.jsonl',
        '4a691d120cfcfdf8a765414f868788d17c957a921a125575b3ab7b3731f76d9f'))
    pins, ids, accepted = V['baseline_inventory'](BASE,B['FIRST'])
    admitted = AD['pinned'](BASE/'manifest.json',B['FIRST'])['additive_admissions']
    for item in admitted:
        groups[item['proposal_sha256']] = set(item['sense_ids'])
    groups['original'] = (ids & audit.keys()) - set.union(*(groups[i['proposal_sha256']] for i in admitted))
    prior = set.union(*groups.values())
    require(prior <= audit.keys(), 'Unknown historical identity')
    blocked = accepted | {key(audit[sid]) for sid in prior}
    a = B['load_rows'](A/'source-context.jsonl',B['LEGACY_CONTEXT'])
    meta,b = sealed(LARGE,BIG_PIN)
    raw,c = sealed(RAW,RAW_PIN)
    require(pins == meta['baseline'] == raw['baseline'] and not (words(a)&words(b) or words(c)&(words(a)|words(b))),
            'Unexpected pending overlap')
    hold = {}
    for label, rows in (('A',a),('B',b),('C',c)):
        for sid,row in rows.items():
            require(all(row[k] == audit[sid][k] for k in ('entry_id','language','spelling','original_sense',
                    'translations','pos','license','source_url')), 'Canonical fields differ')
            if sid in prior or key(row) in blocked:
                hold[sid] = dict(batch=label,exact=sid in prior,language=row['language'])
        groups[label] = set(rows)
    selected = {sid:row for sid,row in c.items() if sid not in hold}
    eligible,_ = V['selection_pool'](audit.values(),ids,accepted,(prior,blocked),
                                     (a.keys()|b.keys(),words(a)|words(b)))
    require({row['sense_id'] for row in eligible} == set(selected), 'Pool does not reconcile')
    groups['C'] = set(selected)
    groups['hold'] = set(hold)
    return audit,groups,accepted,ids,hold,raw,selected


def inventory(path, audit, groups, ids, sources):
    path.mkdir()
    with (path/'inventory.jsonl').open('x',encoding='utf-8',newline='\n') as stream:
        for sid,r in sorted(audit.items()):
            memberships = [name for name,group in groups.items() if sid in group]
            state = ('hold' if 'hold' in memberships else 'returned' if any(x.startswith('return:') for x in memberships)
                     else 'pending' if set(memberships)&{'A','B','C','multi','attested'}
                     or any(x.startswith('batch:') for x in memberships)
                     else 'deferred' if 'deferred' in memberships else 'reviewed' if memberships else 'unselected')
            record = {k:r[k] for k in ('language','spelling','entry_id','sense_id','original_sense')}
            record.update(normalized=AD['normalize'](r['spelling']), archive=sources[r['language']]['archive'],
                          batches=memberships,review=state,admitted=sid in ids)
            stream.write(json.dumps(record,ensure_ascii=False,sort_keys=True)+'\n')
    write(path/'summary.json',{name:{l:[len(rows),len(words(rows))] for l in LANG
        if (rows:={sid:audit[sid] for sid in group if audit[sid]['language']==l})} for name,group in groups.items()})


def update_inventory(inputs, output, audit, groups, ids, master):
    """Reconcile validated proposal directories, new sealed queues and a trusted later package."""
    spec = json.loads(inputs.read_bytes())
    require(set(spec) == {'batches','returns','baseline','baseline_sha256'},'Incomplete inventory inputs')
    directory = Path(spec['baseline'])
    current = AD['pinned'](directory/'manifest.json',spec['baseline_sha256'])
    require(AD['checksum'](directory/'dictionary.sqlite')==current['database_sha256'],'Database mismatch')
    with closing(AD['connect'](directory/'dictionary.sqlite')) as db:
        B['verify_baseline'](argparse.Namespace(export_baseline=BASE,baseline_sha256=spec['baseline_sha256']),
                             master,current,db)
        ids = {x[0] for x in db.execute('SELECT id FROM sense')}
    # An archived queue may already have contributed some of its exact IDs.
    # Compare queue vs queue first, then attach admission events separately.
    blocked = {key(audit[s]) for s in set.union(*groups.values())}
    for folder,pin in spec['batches'].items():
        _,batch = sealed(Path(folder),pin)
        require(not words(batch)&blocked and batch.keys() <= audit.keys()
                and all(key(row)==key(audit[s]) and row['original_sense']==audit[s]['original_sense']
                        and row['entry_id']==audit[s]['entry_id'] for s,row in batch.items()),'Cross-batch conflict')
        groups['batch:'+pin] = set(batch)
        blocked.update(words(batch))
    for item in current['additive_admissions']:
        groups[item['proposal_sha256']] = set(item['sense_ids'])
    returned = []
    for path,pins in spec['returns'].items():
        folder = Path(path)
        proposal = AD['pinned'](folder/'proposal.json',pins['proposal'])
        excluded = json.loads(checked(folder/'excluded.json',pins['excluded']))
        rows = proposal['records']+excluded
        by_id = {r['sense_id']:r for r in rows}
        require(len(by_id)==len(rows) and by_id.keys() <= set.union(*groups.values())
                and proposal['status']=='exact-id-proposal-pending-owner','Invalid return inventory')
        returned.append(by_id)
        groups['return:'+pins['proposal']] = set(by_id)
    B['merge_returns'](returned)
    inventory(output,audit,groups,ids,master['sources'])


def package(folder, meta, rows, category, instructions=None, schema=None):
    folder.mkdir()
    counts = Counter(row['language'] for row in rows.values())
    with (folder/'source-context.jsonl').open('x',encoding='utf-8',newline='\n') as out:
        for row in rows.values():
            out.write(json.dumps(row,ensure_ascii=False,sort_keys=True)+'\n')
    for lang in counts:
        data = [row for row in rows.values() if row['language']==lang]
        columns = sorted(set(data[0])-{'source_context'})
        with (folder/f'{lang}-review.csv').open('x',encoding='utf-8-sig',newline='') as out:
            writer = csv.DictWriter(out,columns,extrasaction='ignore',lineterminator='\n')
            writer.writeheader()
            writer.writerows(data)
        src = meta['sources'][lang]
        license_data = checked(ROOT/'stage2-tei-staging-20261202-final'/src['license_text'],src['license_sha256'])
        (folder/f'{lang}-COPYING.txt').write_bytes(license_data)
    write(folder/'manifest.json',dict(status='editorial-review-only',apk_allowed=False,category=category,
          sources={l:meta['sources'][l] for l in counts},baseline=meta['baseline'],counts=counts,
          audit_sha256=V['AUDIT_SHA256'],parent_sha256=meta['parent_sha256']))
    V['language_archives'](folder,instructions=instructions,schema=schema)
    pin = AD['checksum'](folder/'master-manifest.json')
    master, recovered = sealed(folder,pin)
    require(recovered == rows,'Changed evidence during packaging')
    print(folder,pin,dict(counts))
    return master


def split(folder, pin, language, size, output):
    master, rows = sealed(folder,pin)
    require(master.get('category','conservative') == 'conservative', 'Pilot already limited to 100')
    chosen = [sid for sid,row in rows.items() if row['language'] == language]
    require(chosen and size in (250,500), 'Expected a language and 250 or 500')
    output.mkdir()
    chunks = {}
    for offset in range(0,len(chosen),size):
        ids = chosen[offset:offset+size]
        part = output/f'{language}-{1+offset//size:03}'
        package(part,dict(master,parent_sha256=pin),{sid:rows[sid] for sid in ids},'conservative')
        chunks[part.name] = dict(ids=ids,master_sha256=AD['checksum'](part/'master-manifest.json'))
    require([sid for chunk in chunks.values() for sid in chunk['ids']] == chosen,'Chunk inventory differs')
    write(output/'chunks.json',dict(parent=pin,chunks=chunks))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--split',type=Path)
    parser.add_argument('--sha256')
    parser.add_argument('--language',choices=LANG)
    parser.add_argument('--size',type=int,choices=(250,500),default=500)
    parser.add_argument('--output',type=Path)
    args = parser.parse_args()
    if args.split:
        require(args.output and args.sha256 and args.language,'Missing split parameters')
        return split(args.split,args.sha256,args.language,args.size,args.output)
    audit,groups,accepted,ids,hold,raw,selected = history()
    print('hold',Counter((h['batch'],h['exact'],h['language']) for h in hold.values()))
    inventory(STAT,audit,groups,ids,raw['sources'])
    write(STAT/'hold.json',hold)
    package(FINAL,dict(raw,parent_sha256=RAW_PIN),selected,'conservative')


if __name__ == '__main__':
    main()
