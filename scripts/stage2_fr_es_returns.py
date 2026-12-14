"""Verify the frozen 966-return handoff. Write only research and pending proposal files."""
import argparse
from collections import Counter
from contextlib import closing
import json
from pathlib import Path
import runpy

import stage2_coverage as c
import stage2_evidence as e
import stage2_pilots as pilots
import stage2_post_batch_b as post

B, AD, require = c.B, c.AD, c.require
previous = runpy.run_path(str(c.SCRIPTS/'prepare-stage2-batch-b.py'))
OUTER = '235b05ffe6857f5d2e946b118a346e426641fc3b69b3f17cc57144224835223c'
SUMMARY = '75dac8544283b23265f56d7f97044b63ed69ce8d2854ffe3898ca754b0617499'
LEDGER = '93a2ff819abe3a7bcdfa2d690b861f823358ef257b5d0cd5a46222cbbef50838'
OCA = '6442493d-25bc-5e18-8933-0502a28d4fe4'
SEQUENCE = ('01-M-fr','02-S-es','03-M-es','04-S-fr','05-C-fr','06-C-es')


def outer():
    path = c.ROOT/'stage2-fr-es-returns-01/LexiFlow_FR_ES_966_Editorial_Returns.zip'
    files = c.V['files'](path,OUTER)
    for name,data in files.items():
        require((path.with_suffix('')/name).read_bytes()==data,'Unpacked file differs')
    require(c.digest(files['combined-review-summary.json'])==SUMMARY,'Wrong combined summary')
    summary = json.loads(files['combined-review-summary.json'])
    require(summary['reviewed_count']==966 and summary['remaining_count']==summary['admitted_records']==0
            and summary['apk_allowed'] is False and summary['status']=='editorial-review-only'
            and [spec['archive'] for spec in summary['archives']]==[n+'-return.zip' for n in SEQUENCE],
            'Incomplete or invalid handoff')
    return path.with_suffix(''),summary['archives']


def pilot_evidence(row, decision):
    result = pilots.validate(row,decision)
    ctx = row['source_context']
    refs = e.elements(ctx['target'])
    require(row['original_sense'] in decision['notes'] and not ctx['target']['definitions']
            and not ctx['target']['examples'], 'Unexpected locator or target evidence')
    child = [v['locator'] for v in ctx['children'] if v['definitions']]
    require(len(child)==(1 if row['tier']=='B' else 0)
            and all(k in decision['notes'] for k in child)
            and all(not q['evidence'] for q in decision['quotes'].values() if q['action']=='keep'),
            'Unexpected child evidence or quote annotation')
    reverse = json.loads(row['reverse_refs_json'])
    require(set(reverse)<=refs.keys(),'Invalid reverse pointer')
    reason = {'retain_all':'verify-child-link' if child else 'independent-sense-evidence-needed',
              'subset':'explicit-subset-review','context':'missing-context','separate':'sense-boundary-review'}
    return dict(sense_id=row['sense_id'],entry_id=row['entry_id'],spelling=row['spelling'],language=row['language'],
                pos=row['pos'],locator=ctx['target']['locator'],children=child,source_quotes=refs,
                reverse_dependent=reverse,decision=decision,reason=reason[result],sufficient_for_admission=False)


def verify_return(folder,spec,label,master):
    category = {'M':'multi','S':'attested','C':'conservative'}[label[3]]
    lang = label[-2:]
    original = c.ROOT/'stage2-fr-es-send-01'/(label+'.zip')
    require(spec['source_archive']==original.name and spec['source_sha256']==master['archives'][lang]['sha256'],
            'Wrong original')
    meta,rows,ctx_pin = B['archive_input'](original,spec['source_sha256'],spec['source_manifest_sha256'])
    require(meta['category']==category and meta['language']==lang and meta['baseline']==master['baseline']
            and meta['batch_manifest_sha256']==master['batch_manifest_sha256'],'Wrong source manifest')
    files = c.V['files'](folder/spec['archive'],spec['sha256'])
    summary = json.loads(files['review-summary.json'])
    decisions = c.V['jsonl'](files['review-decisions.jsonl'])
    B['select_return'](rows,decisions,False)
    require(summary['input_archive']==original.name and summary['input_archive_sha256']==spec['source_sha256']
            and summary['source_manifest_sha256']==spec['source_manifest_sha256']
            and summary.get('input_manifest_sha256',spec['source_manifest_sha256'])==spec['source_manifest_sha256']
            and summary['language']==spec['language']==lang and summary['category']==spec['category']==category
            and summary['sources']==meta['sources'] and summary['apk_allowed'] is False
            and summary['remaining_count']==summary['admitted_records']==0 and not summary['remaining_sense_ids']
            and len(rows)==len(summary['reviewed_sense_ids'])==summary['source_count']==summary['reviewed_count']==spec['count']
            and set(summary['reviewed_sense_ids'])==rows.keys(), 'Return metadata differs')
    if 'COPYING.txt' in files:
        require(c.digest(files['COPYING.txt'])==meta['sources'][lang]['license_sha256'],'Wrong license')
    if category=='conservative':
        require(summary['license']=='CC BY-SA 3.0' and summary['complete'] is True,'Incomplete C')
        previous['reconcile'](rows,c.V['csv_rows'](files[lang+'-review.csv'])[1],decisions)
    else:
        original_files = c.V['files'](original,spec['source_sha256'])
        require(json.loads(original_files['decision-schema.json'])==json.loads(json.dumps(pilots.SCHEMA)),
                'Changed pilot schema')
    key = 'reviewer_decision' if category=='conservative' else 'decision'
    totals = Counter(v[key] for v in decisions.values())
    require(totals==Counter(summary['decision_counts'])==Counter(spec['decision_counts']),'Decision totals differ')
    return rows,decisions,dict(**spec,context_sha256=ctx_pin,decisions_sha256=c.digest(files['review-decisions.jsonl']))


def quote_guard(rows, decisions):
    anomalies = {}
    for sid,row in rows.items():
        refs = e.elements(row['source_context']['target'])
        if list(refs.values())!=row['translations'].split(' | '):
            require(decisions[sid]['reviewer_decision']=='needs_review','Unresolved quote cannot be retained')
            anomalies[sid] = dict(source=row,quotes=refs,decision=decisions[sid])
    return anomalies


def prepare(output):
    folder,specs = outer()
    masters = {name:c.sealed(*args)[0] for name,args in post.PINS.items()}
    linked,ballots,inputs,triage = {},{},{},{}
    for label,spec in zip(SEQUENCE,specs):
        key = {'M':'multi','S':'attested','C':'C'}[label[3]]
        rows,decisions,inputs[label] = verify_return(folder,spec,label,masters[key])
        post.disjoint(rows,set(linked),c.words(linked))
        linked.update(rows)
        if key=='C':
            ballots.update(decisions)
        else:
            triage[label] = {sid:pilot_evidence(row,decisions[sid]) for sid,row in rows.items()}
    require(len(linked)==966 and len(ballots)==566,'Unexpected scope')
    crows = {s:linked[s] for s in ballots}
    anomalies = quote_guard(crows,ballots)
    require(set(anomalies)=={OCA} and list(anomalies[OCA]['quotes'].values())==['гусь','ru'],'Unexpected TEI quotes')
    pins,ids,words = c.V['baseline_inventory'](post.BASE,post.CURRENT)
    post.disjoint(linked,ids,words)
    held = json.loads(c.checked(c.STAT/'hold.json',previous['HOLD']))
    require(not held.keys() & linked.keys() and pins['dictionary.sqlite']==post.SQLITE,'Hold or baseline mismatch')
    ledger = B['load_rows'](c.ROOT/'stage2-batch-b-admitted-inventory-01/ledger/inventory.jsonl',LEDGER)
    require(all(ledger[s]['review']=='pending' and not ledger[s]['admitted']
                and ledger[s]['entry_id']==r['entry_id'] and ledger[s]['original_sense']==r['original_sense']
                and c.key(ledger[s])==c.key(r) for s,r in linked.items()),'Prior review or source conflict')
    current = AD['pinned'](post.BASE/'manifest.json',post.CURRENT)
    sources = {l:masters['C']['sources'][l] for l in ('es','fr')}
    require(all(m['baseline']==masters['C']['baseline'] and all(m['sources'][l]==v for l,v in sources.items())
                for m in masters.values()),'Mixed source origins')
    B['verify_context'](linked,sources,e.STAGING,e.ARCHIVES,current)
    proposed,excluded = B['separate'](crows,ballots,sources,ids,held)
    for row in excluded:
        src = linked[row['sense_id']]
        row.update({k:src[k] for k in ('entry_id','language','spelling','original_sense','translations')})
        row['original_quotes'] = e.elements(src['source_context']['target'])
    require(len(proposed)==460 and len(excluded)==106 and all(
        r['category']=='source-attested-unchanged' and r['original_sense'] in r['reviewer_notes']
        and len(r['source_context']['children'])==1
        and r['source_context']['children'][0]['locator'] in r['reviewer_notes']
        for r in proposed),'Unexpected eligibility')
    result = {}
    with closing(AD['connect'](post.BASE/'dictionary.sqlite')) as db:
        origin = B['verify_baseline'](argparse.Namespace(export_baseline=c.BASE,baseline_sha256=post.CURRENT),
                                      masters['C'],current,db)
        for label in ('fr','es','combined'):
            langs = ('fr','es') if label=='combined' else (label,)
            records = [r for r in proposed if r['language'] in langs]
            counts = B['proposed_counts'](records,db)
            require(all(x['senses']==x['new_entries']==x['new_spellings']==x['proposed_translations']
                        for x in counts.values()),'Unexpected additions')
            proposal = dict(status='exact-id-proposal-pending-owner',apk_allowed=False,allowed_use=AD['USAGE'],
                baseline=pins,sources={l:sources[l] for l in langs},counts=counts,proposed_senses=len(records),
                records=records,inputs=dict(export_baseline=origin,outer=OUTER,summary=SUMMARY,hold=previous['HOLD'],
                returns={k:v for k,v in inputs.items() if k[3]=='C' and k[-2:] in langs}))
            result[label] = proposal,[r for r in excluded if r['language'] in langs]
    AD['verify_sources'](result['combined'][0],e.STAGING,e.ARCHIVES,current)
    output.mkdir()
    index = {}
    for label,(proposal,omissions) in result.items():
        dest = output/label
        dest.mkdir()
        index[label] = dict(proposal=previous['save'](dest,'proposal.json',proposal),
                            excluded=previous['save'](dest,'excluded.json',omissions))
    c.write(output/'index.json',index)
    c.write(output/'oca.json',anomalies)
    c.write(output/'pilots.json',dict(status='research-only',apk_allowed=False,archives=inputs,records=triage))
    for label,group in triage.items():
        print(label,Counter(x['reason'] for x in group.values()),Counter(
            v['action'] for x in group.values() for v in x['decision']['quotes'].values()))
        for sid,item in group.items():
            ledger[sid].update(review='pilot-returned',action=item['decision']['decision'],reason=item['reason'])
    for item in proposed+excluded:
        ledger[item['sense_id']].update(review='C-returned',action=item['reviewer_decision'],
                                        reason=item.get('reason','pending-owner'))
    with (output/'ledger.jsonl').open('x',encoding='utf-8',newline='\n') as stream:
        for sid,row in sorted(ledger.items()):
            stream.write(AD['canonical_json'](row)+'\n')
    print(index,Counter(r['review'] for r in ledger.values()))


if __name__=='__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    prepare(parser.parse_args().output)
