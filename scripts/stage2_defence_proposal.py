"""Verify the frozen DE/IT/A returns and write one pending proposal. No admission."""
import argparse
from collections import Counter
from contextlib import closing
import json
from pathlib import Path

from stage2_fr_es_returns import AD, B, c, e, post, previous, require

BASE = c.DATA/'processed/stage2-fr-es-additive'
MANIFEST = '93b2b0202f1f799ec40ad6b844ae97623c667c8b1004909d0236e9a3309f265b'
SQLITE = 'ee5a571a43a4bf58a8c00537dec9b0afc5a0c5cc624e890e0e428ee81274e9cc'
SEND = c.ROOT/'stage2-next-editorial-send-01'
OUTER = c.ROOT/'stage2-de-it-a-returns-01/LexiFlow_DE_IT_A_3090_Editorial_Returns.zip'
OUTER_PIN = 'b6863ee62a343efda403d9516e56d3c0b8e1be1c7490a1601e7583ac4fb383b6'
SKIP = 'd54f35dbbcda3f9ea0ef99dd3ad3640a23d54c63c260174dd0e58884197b0eb8'
LEDGER = '5ab473b37e716e6d09542b40518d02a205f8dde11605bba716420e2562961b78'
PINS = {
    'DE':'fbf6d3d4007d65b35dab24cd8931927d256f272e71b3e6b8cf166b994dc90983',
    'IT':'6bc048c2ccc352af9920e1ce6c9ee71e27995ba4a2e9058b0573ebbb5a4fc160',
    'A':'4365b49116e911c3abee5b3919a582861d0305298980245ad1723bd2b92493c1',
}


def tally(decisions,summary):
    require(len(decisions)==summary['reviewed_records'] and
            Counter(d['reviewer_decision'] for d in decisions.values())==Counter(summary['decision_counts']),
            'Decision count mismatch')


def batch(label,spec,master,skip):
    lang = label.lower()
    src = ('batch-A-original.zip' if label=='A' else master['archives'][lang]['file'])
    pin = ('f4701e38e2857f8b054f80785890be072a7a3946f5e2a64a2fa69d9d2318e04a'
           if label=='A' else master['archives'][lang]['sha256'])
    original = c.V['files'](SEND/src,pin)
    meta = json.loads(original['manifest.json'])
    files = c.V['files'](OUTER.with_suffix('')/spec['archive'],PINS[label])
    summary = json.loads(files['review-summary.json'])
    decisions = c.V['jsonl'](files['review-decisions.jsonl'])
    require(spec['sha256']==PINS[label] and summary['source_archive']==src and
            spec['source_archive_sha256']==summary['source_archive_sha256']==pin and
            files['manifest.json']==original['manifest.json'] and
            spec['source_manifest_sha256']==summary['source_manifest_sha256']==c.digest(files['manifest.json'])
            and summary['sources']==meta['sources'] and summary['status']=='complete'
            and summary['admitted_records']==summary['remaining_records']==0 and not summary['remaining_sense_ids']
            and summary['apk_allowed'] is False and meta['apk_allowed'] is False,'Wrong return or source')
    if label=='A':
        require(spec['source_manifest_sha256']==B['LEGACY'] and summary['skip_sha256']==summary['a_skip_sha256']==SKIP
                and c.digest(original['source-context.jsonl'])==summary['source_context_sha256']==B['LEGACY_CONTEXT']
                and meta['sources']==master['sources'],'Wrong batch A')
        rows = c.V['jsonl'](original['source-context.jsonl'])
        require(Counter(r['language'] for r in rows.values())==Counter(meta['counts']),'Batch A inventory')
    else:
        _,rows,_ = B['archive_input'](SEND/src,pin,spec['source_manifest_sha256'])
        require(meta['category']=='conservative' and meta['baseline']==master['baseline']
                and summary['language']==meta['language']==lang,'Wrong export')
    require(len(rows)==summary['total_records'] and len(skip)==summary['blocked_records']==summary['skipped_records']
            ==spec['skipped_records'] and sorted(skip)==sorted(summary['skipped_sense_ids'])
            and sorted(decisions)==sorted(summary['reviewed_sense_ids']) and rows.keys()-decisions.keys()==skip,
            'Incomplete or blocked scope')
    selected = B['select_return'](rows,decisions,bool(skip))
    for name,value in original.items():
        if name.endswith('COPYING.txt'):
            require(files[name]==value,'Changed license')
    def tables(payload):
        return B['merge_returns'](c.V['csv_rows'](data)[1] for n,data in payload.items() if n.endswith('-review.csv'))
    source,returned = tables(original),tables(files)
    require(source.keys()==returned.keys()==rows.keys() and
            all(source[s]=={k:v for k,v in r.items() if k!='source_context'} for s,r in rows.items())
            and all(returned[s]==source[s] for s in skip),'CSV inventory or skipped record changed')
    previous['reconcile'](selected,{s:returned[s] for s in selected},decisions)
    tally(decisions,summary)
    tally(decisions,spec)
    return rows,decisions


def unsafe(row):
    ctx = row['source_context']
    if list(e.elements(ctx['target']).values())!=[row['translations']]:
        return 'extra-source-quote'
    if row['category']!='source-attested-unchanged' or row['proposed_translation']!=row['translations']:
        return 'deferred-correction'
    children = [x for x in ctx['children'] if x['definitions']]
    if (row['original_sense'] not in row['reviewer_notes'] or
            not ctx['target']['definitions'] and (len(children)!=1 or children[0]['locator'] not in row['reviewer_notes'])):
        return 'insufficient-context'


def prepare(output):
    files = c.V['files'](OUTER,OUTER_PIN)
    require(all((OUTER.with_suffix('')/n).read_bytes()==v for n,v in files.items()),'Extraction differs')
    summary = json.loads(files['combined-review-summary.json'])
    skip = set(json.loads(c.checked(SEND/'A-skip.json',SKIP))['excluded_sense_ids'])
    held = json.loads(c.checked(c.STAT/'hold.json',previous['HOLD']))
    master,_ = c.sealed(*post.PINS['C'])
    rows,decisions = {},{}
    for label in PINS:
        group,review = batch(label,summary['by_batch'][label],master,skip if label=='A' else set())
        post.disjoint(group,set(rows),c.words(rows))
        rows.update(group)
        decisions.update(review)
    require(len(rows)==summary['total_original_records']==3110 and len(decisions)==summary['unique_reviewed_sense_ids']==3090
            and summary['remaining_records']==summary['admitted_records']==0 and summary['apk_allowed'] is False
            and skip==held.keys() & rows.keys()==rows.keys()-decisions.keys() and len(skip)==20
            and sorted(skip)==sorted(summary['skipped_sense_ids']) and summary['a_skip_sha256']==SKIP
            and summary['a_source_context_sha256']==B['LEGACY_CONTEXT'],'Unexpected scope')
    tally(decisions,summary)
    for lang in c.LANG:
        tally({s:d for s,d in decisions.items() if rows[s]['language']==lang},summary['by_language'][lang])
    ledger = B['load_rows'](c.ROOT/'stage2-fr-es-admitted-inventory-01/ledger.jsonl',LEDGER)
    require(all(ledger[s]['review']=='pending' and not ledger[s]['admitted'] and
                all(ledger[s][k]==rows[s][k] for k in ('language','spelling','original_sense','entry_id'))
                for s in decisions),'Historical conflict')
    pins,ids,words = c.V['baseline_inventory'](BASE,MANIFEST)
    require(pins['dictionary.sqlite']==SQLITE,'Baseline changed')
    post.disjoint(rows,ids,words)
    current = AD['pinned'](BASE/'manifest.json',MANIFEST)
    sources = master['sources']
    B['verify_context'](rows,sources,e.STAGING,e.ARCHIVES,current)
    proposed,excluded = B['separate']({s:rows[s] for s in decisions},decisions,sources,ids,held)
    keep = []
    for r in proposed:
        reason = unsafe(r)
        if reason:
            excluded.append(dict(decisions[r['sense_id']],reason=reason))
        else:
            keep.append(r)
    for r in excluded:
        src = rows[r['sense_id']]
        r.update(language=src['language'],spelling=src['spelling'],locator=src['original_sense'],
                 quotes=e.elements(src['source_context']['target']))
    require(len(keep)+len(excluded)==3090 and all(r['reviewer_decision']=='recommend_keep_contextual'
            for r in keep),'Unaccounted decisions')
    with closing(AD['connect'](BASE/'dictionary.sqlite')) as db:
        origin = B['verify_baseline'](argparse.Namespace(export_baseline=c.BASE,baseline_sha256=MANIFEST),
                                      master,current,db)
        counts = B['proposed_counts'](keep,db)
        require(all(v['senses']==v['new_entries']==v['new_spellings']==v['proposed_translations']
                    for v in counts.values()),'Existing entry or spelling')
    proposal = dict(status='exact-id-proposal-pending-owner',apk_allowed=False,allowed_use=AD['USAGE'],
                    baseline=pins,sources=sources,counts=counts,proposed_senses=len(keep),records=keep,
                    inputs=dict(export_baseline=origin,returns=summary['by_batch'],outer=OUTER_PIN,
                                hold=previous['HOLD'],skip=SKIP,ledger=LEDGER))
    AD['verify_sources'](proposal,e.STAGING,e.ARCHIVES,current)
    output.mkdir()
    for name,value in [('proposal.json',proposal),('excluded.json',excluded),('skipped.json',sorted(skip))]:
        print(name,previous['save'](output,name,value))
    print(counts,Counter(r['reason'] for r in excluded))


if __name__=='__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    prepare(parser.parse_args().output)
