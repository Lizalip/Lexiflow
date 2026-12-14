"""Local wordfreq ranking of the frozen post-B reserve. No dictionary writes."""
import argparse
from collections import Counter
import csv
from importlib.metadata import version
import json
from pathlib import Path
import tarfile
from urllib.parse import quote
from xml.etree import ElementTree as ET

import stage2_coverage as c
import stage2_post_batch_b as post
from stage2_unranked_pool import T, nodes, normalize, candidates, STAGING, ARCHIVES

POOL = '87f5975a16fd495c870479fcf081143e04e90f22f86de2937884731842743d30'
LEDGER = 'ebd56d5d721bd41c1a6cb331055f82fa38898168ad47e5da5eca6457e20a61bd'
values = T['values']


def record(lang,src,ordinal,entry,word,candidate):
    number,sense,pos,translation = candidate
    base = f"{src['pair']}:{src['version']}:{ordinal}"
    key = base+'/headword/'+quote(word,safe='')
    ids = {s:f'{base}:{n}' for n,s in enumerate(entry.iter(T['TEI']+'sense'),1)}
    children = [ids[s]+' · '+' | '.join(defs) for s in nodes(sense,'sense')
                if (defs:=values(nodes(s,'def')))]
    locator = f'{base}:{number}'
    return dict(language=lang,spelling=word,pos=pos,translations=translation,
                entry_id=T['persistent_id']('entry',key,src['archive_sha256']),
                sense_id=T['persistent_id']('sense',key+'/sense/'+locator,src['archive_sha256']),
                original_sense=locator,original_parent='',source_url=src['release_url'],license='CC BY-SA 3.0',
                direct_definitions_unreviewed=' | '.join(values(nodes(sense,'def'))),
                child_definitions_unreviewed=' | '.join(children),
                reviewer_decision='',proposed_correction='',reviewer_notes='')


def collect(lang,src,blocked):
    T['source_evidence'](STAGING,ARCHIVES,src)
    pool,seen,rows = set(),Counter(),{}
    ordinal = 0
    with tarfile.open(ARCHIVES/src['archive'],'r:xz') as tar, tar.extractfile(src['tei_member']) as stream:
        for _,entry in ET.iterparse(stream):
            if entry.tag!=T['TEI']+'entry':
                continue
            ordinal += 1
            heads = values(o for f in nodes(entry,'form') if f.get('type') in (None,'lemma')
                           for o in nodes(f,'orth'))
            keys = {normalize(h) for h in heads if len(h)>1 and h.isalpha()}-blocked
            seen.update(keys)
            options = list(candidates(entry)) if keys else []
            if options:
                pool.update(keys)
                if (len(heads)==len(options)==1 and options[0][1] in nodes(entry,'sense')
                        and options[0][2] in ('n','adj','adv','v')):
                    rows[normalize(heads[0])] = record(lang,src,ordinal,entry,heads[0],options[0])
            entry.clear()
    return pool,{k:r for k,r in rows.items() if seen[k]==1}


def select(scores,rows,limit):
    keys = sorted((k for k in rows if scores[k]>0),key=lambda k:(-scores[k],k))
    c.require(len(keys)>=limit,'Insufficient ranked keys')
    return keys[:limit]


def run(output):
    from wordfreq import zipf_frequency
    c.require(version('wordfreq')=='3.1.1','Expected R01 wordfreq environment')
    stats = json.loads(c.checked(c.ROOT/'stage2-post-b-research-01/unranked.json',POOL))
    ledger = c.B['load_rows'](c.ROOT/'stage2-fr-es-verified-01/ledger.jsonl',LEDGER)
    pins,ids,accepted = c.V['baseline_inventory'](post.BASE,post.CURRENT)
    c.require(pins['dictionary.sqlite']==post.SQLITE,'Baseline changed')
    master = json.loads(c.checked(c.LARGE/'master-manifest.json',c.BIG_PIN))
    rows,ranking = {},[]
    for lang in sorted(c.LANG):
        src = master['sources'][lang]
        blocked = {normalize(r['spelling']) for r in ledger.values() if r['language']==lang}
        blocked.update(normalize(w) for l,w in accepted if l==lang)
        c.require(src['archive_sha256']==stats[lang]['archive_sha256']
                  and len(blocked)==stats[lang]['blocked_keys'],'Exclusion inventory drift')
        pool,eligible = collect(lang,src,blocked)
        c.require(len(pool)==stats[lang]['context_subset'] and not pool & blocked,'Reserve drift')
        scores = {k:zipf_frequency(k,lang) for k in pool}
        chosen = select(scores,eligible,250)
        batch = {eligible[k]['sense_id']:eligible[k] for k in chosen}
        post.disjoint(batch,ids|ledger.keys()|rows.keys(),accepted|c.words(ledger)|c.words(rows))
        c.require(len(batch)==250,'Duplicate frequency ID')
        for sid,ctx,_ in T['source_rows'](ARCHIVES/src['archive'],src,batch.values(),src['archive_sha256']):
            batch[sid]['source_context'] = ctx
        c.require(all('source_context' in r for r in batch.values()),'Missing source')
        rows.update(batch)
        ranking.extend((lang,k,scores[k],k in eligible,eligible[k]['sense_id'] if k in chosen else '')
                       for k in sorted(pool,key=lambda k:(-scores[k],k)))
        print(lang,len(pool),len(eligible),sum(scores[k]>0 for k in eligible),scores[chosen[-1]],flush=True)
    output.mkdir()
    with (output/'local-rank.csv').open('x',encoding='utf-8-sig',newline='') as stream:
        writer = csv.writer(stream,lineterminator='\n')
        writer.writerow(['language','key','zipf','screened','selected_sense_id'])
        writer.writerows(ranking)
    c.write(output/'selection.json',dict(ledger=LEDGER,pool=POOL,wordfreq='3.1.1',limit_per_language=250,
                                         local_rank_sha256=c.AD['checksum'](output/'local-rank.csv')))
    meta = dict(parent_sha256=c.AD['checksum'](output/'selection.json'),sources=master['sources'],baseline=pins)
    c.package(output/'queue',meta,rows,'frequency-research',c.V['REVIEW_INSTRUCTIONS']+
              '\nТолько исследовательская выборка. Частота формы не подтверждает значение. Импорт запрещён.\n')


if __name__=='__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    run(parser.parse_args().output)
