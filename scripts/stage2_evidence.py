"""Inspect only the two deferred technical queues. Cache original evidence locally."""
from collections import Counter
import json
import re
import tarfile
from xml.etree import ElementTree as ET

import stage2_coverage as c

STAGING = c.ROOT/'stage2-tei-staging-20261202-final'
ARCHIVES = c.DATA/'interim/stage2-r01-freedict'
CACHE = c.ROOT/'stage2-source-evidence-01'
PINS = '74da8f2fd04ceca1cd01a18728bd55868061904a6afba3876071845145e4e6fc'
T = c.T


def historical_queues(audit, groups, accepted):
    excluded = accepted | {c.key(audit[sid]) for name in ('register','smoke','A') for sid in groups[name]}
    for sid,row in audit.items():
        if (c.key(row) in excluded or row['priority']=='P0_source_check' or not row['translations']
                or not row['pos'] or ', ' in row['pos']):
            continue
        if ' | ' in row['translations']:
            yield sid,'multi'
        elif (row['priority']=='P2_metadata_context' and not row['direct_definitions_unreviewed']
              and len(c.V['ONE_CHILD'].findall(row['child_definitions_unreviewed'])) != 1):
            yield sid,'attested'


def reverse(source, lang):
    T['source_evidence'](STAGING,ARCHIVES,source)
    pairs = set()
    with tarfile.open(ARCHIVES/source['archive'],'r:xz') as tar, tar.extractfile(source['tei_member']) as stream:
        for _, entry in ET.iterparse(stream):
            if entry.tag != T['TEI']+'entry':
                continue
            heads = T['values'](orth for form in T['nodes'](entry,'form') if form.get('type') in (None,'lemma')
                                for orth in T['nodes'](form,'orth'))
            for sense in entry.iter(T['TEI']+'sense'):
                for cit in T['nodes'](sense,'cit'):
                    if cit.get('type')=='trans' and cit.get(T['XML_LANG'])==lang:
                        pairs.update((word,ru) for word in T['values'](T['nodes'](cit,'quote')) for ru in heads)
            entry.clear()
    c.require(pairs,'Unexpected empty reverse evidence')
    return pairs


def elements(target):
    return {f"{target['locator']}/trans/{i}/quote/{j}":quote
            for i,cit in enumerate(target['translations'],1) if cit['language']=='ru'
            for j,quote in enumerate(cit['quotes'],1)}


def extract():
    audit,groups,accepted,_,_,master,_ = c.history()
    queues = dict(historical_queues(audit,groups,accepted))
    c.require(Counter(queues.values()) == {'multi':5608,'attested':6001}, 'Historical queue discrepancy')
    metadata = json.loads(c.checked(STAGING/'manifest.json',PINS))
    CACHE.mkdir()
    pins = {}
    for lang in c.LANG:
        src = master['sources'][lang]
        T['source_evidence'](STAGING,ARCHIVES,src)
        rev, = [s for s in metadata['languages'][lang]['sources'] if s['pair'].startswith('rus-')]
        pairs = reverse(rev,lang)
        requested = [audit[sid] for sid in queues if audit[sid]['language']==lang]
        path = CACHE/f'{lang}.jsonl'
        with path.open('x',encoding='utf-8',newline='\n') as out:
            for sid,ctx,_ in T['source_rows'](ARCHIVES/src['archive'],src,requested,src['archive_sha256']):
                matched = [ref for ref,q in elements(ctx['target']).items() if (audit[sid]['spelling'],q) in pairs]
                out.write(json.dumps(dict(sense_id=sid,source_context=ctx,reverse=matched,queue=queues[sid]),
                                     sort_keys=True,ensure_ascii=False)+'\n')
        pins[lang] = c.AD['checksum'](path)
        print(lang,len(requested),len(pairs),flush=True)
    c.write(CACHE/'fingerprints.json',pins)
    print(c.AD['checksum'](CACHE/'fingerprints.json'))





def inspect(row, evidence):
    ctx = evidence['source_context']
    t = ctx['target']
    refs = elements(t)
    citations = [x for x in t['translations'] if x['language']=='ru']
    child_count = sum(bool(x['definitions']) for x in ctx['children'])
    parent = bool(ctx['parent'] and ctx['parent']['definitions'])
    example = bool(t['examples'])
    labels = any(re.search(r'<(?:\w+:)?usg\b',x) for x in t['own_tei_fragments'])
    pos = bool(row['pos'] and ', ' not in row['pos'])
    boundary = list(refs.values()) != row['translations'].split(' | ')
    malformed = any(re.search(r'[a-zA-Z|;/]|(?:^[-–]|[-–]$)',q) for q in refs.values())
    risk = (not pos or boundary or malformed or row['priority']!='P2_metadata_context'
            or child_count>1 or not refs or len(citations)!=1)
    tier = ('D' if risk else 'A' if t['definitions'] else 'B' if example or labels or child_count==1 else 'C')
    return dict(tier=tier,quotes=len(refs),citations=len(citations),pos=pos,direct=bool(t['definitions']),
                child=child_count>0,single_child=child_count==1,ambiguous_child=child_count>1,
                parent=parent,example=example,labels=labels,reverse=bool(evidence['reverse']),
                boundary=boundary,markers=malformed,stress='stress_case_duplicate' in row['flags'],
                shared='same_translations_other_sense' in row['flags'],pos_issue='possible_pos_mismatch' in row['flags'],
                verb_pair=row['pos']=='v' and len(refs)==2)


def evidence():
    pins = json.loads(c.checked(CACHE/'fingerprints.json','bfb977c1080adf5420db496973ed079634f4d792ffb119ffc82aedaa2df3bc86'))
    result = {}
    for lang,pin in pins.items():
        rows = c.B['load_rows'](CACHE/f'{lang}.jsonl',pin)
        c.require(not result.keys() & rows.keys(),'Duplicate source ID')
        result.update(rows)
    return result


def summarize(rows, flags, accepted, prior, pending):
    spellings = c.words(rows)
    return dict(senses=len(rows),spellings=len(spellings),
                quote_counts=dict(Counter(flags[s]['quotes'] for s in rows)),
                citation_counts=dict(Counter(flags[s]['citations'] for s in rows)),
                accepted=len(spellings & accepted),reviewed=len(spellings & prior),pending=len(spellings & pending),
                **{k:sum(flags[s][k] for s in rows) for k in next(iter(flags.values())) if k not in ('tier','quotes','citations')})


def analyze():
    audit,groups,accepted,ids,hold,master,_ = c.history()
    source = evidence()
    c.require(dict(historical_queues(audit,groups,accepted)) == {s:r['queue'] for s,r in source.items()},
              'Changed source queue')
    flags = {s:inspect(audit[s],r) for s,r in source.items()}
    keys = lambda name: {c.key(audit[s]) for s in groups[name]}
    prior = set.union(*(keys(n) for n in groups if n not in ('A','B','C','hold','original','smoke') and len(n)!=64))
    pending = keys('A')|keys('B')|keys('C')
    reserved = accepted|prior|pending|keys('smoke')|keys('hold')
    summaries, coverage, pilots = {}, {}, {'multi':{},'attested':{}}
    def order(s):
        return (flags[s]['tier'],not flags[s]['reverse'],int(audit[s]['rank']),s)
    for lang in c.LANG:
        stats = summaries[lang] = {}
        local = {s:audit[s] for s in source if audit[s]['language']==lang}
        for name in ('multi','attested','A','B','C','D'):
            rows = {s:r for s,r in local.items() if name in (source[s]['queue'],flags[s]['tier'])}
            stats[name] = summarize(rows,flags,accepted,prior,pending)
        safe = {s for s in local if c.key(local[s]) not in reserved and flags[s]['tier']!='D'}
        totals = coverage[lang] = {}
        used = {k for k in accepted if k[0]==lang}
        totals['accepted'] = len(used)
        for label in ('A','B','C'):
            additions = {c.key(audit[s]) for s in groups[label] if s not in hold and audit[s]['language']==lang} - used
            totals[label] = len(additions)
            used.update(additions)
        totals['conservative'] = len(used)
        for category in pilots:
            candidates = sorted((s for s in safe if source[s]['queue']==category),key=order)
            selected = []
            for sid in candidates:
                word = c.key(local[sid])
                if word in used or (category=='multi' and flags[sid]['tier'] not in ('A','B')):
                    continue
                selected.append(sid)
                used.add(word)
                if len(selected)==100:
                    break
            totals[category] = len(selected)
            for sid in selected:
                row = {k:local[sid][k] for k in ('language','entry_id','spelling','sense_id','original_sense',
                       'original_parent','direct_definitions_unreviewed','child_definitions_unreviewed','translations',
                       'source_url','license','pos','rank')}
                context = source[sid]['source_context']
                pilots[category][sid] = dict(row,source_context=context,tier=flags[sid]['tier'],
                    elements_json=json.dumps(elements(context['target']),ensure_ascii=False),
                    reverse_refs_json=json.dumps(source[sid]['reverse']),reviewer_decision='',reviewer_notes='',
                    proposed_correction='')
        for category in pilots:
            extra = {c.key(local[s]) for s in safe if source[s]['queue']==category} - used
            totals[category+'_extra'] = len(extra)
            used.update(extra)
        totals['extended'] = len(used)
        totals['gap'] = max(0,5000-len(used))
        totals['risky_only'] = len(c.words(local)-reserved-used)
        totals['other_only'] = len({c.key(x) for x in audit.values() if x['language']==lang}-reserved-used-c.words(local))
        totals['theoretical_gap'] = max(0,5000-len(used)-totals['risky_only']-totals['other_only'])
        for rate in (60,75,90):
            totals[str(rate)] = totals['accepted']+round((len(used)-totals['accepted'])*rate/100)
    for category, rows in pilots.items():
        c.require(not c.words(rows)&reserved and len(c.words(rows))==len(rows),'Pilot overlap')
        reserved.update(c.words(rows))
        groups[category] = set(rows)
    return summaries,coverage,pilots,(audit,groups,ids,master)


if __name__ == '__main__':
    extract()
