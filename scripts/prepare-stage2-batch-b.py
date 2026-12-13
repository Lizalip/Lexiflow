"""Reconcile the four sealed Batch B returns. Prepare pending proposals only."""
import argparse
from collections import Counter
from contextlib import closing
import json
from pathlib import Path
from zipfile import ZipFile

import stage2_coverage as c

B, AD, require = c.B, c.AD, c.require
RETURNS = c.ROOT/'stage2-editorial-returns-01'
SUMMARY = 'c3f7ce668eac9be9fc8288c417133edf2a5a2dfb896171c645d3cd0e01a5726b'
HOLD = '81f752b78a96c148be10726fe9d4a40ab5bc55ab27fdf09f18a8088140f7fefb'
STAGING = c.ROOT/'stage2-tei-staging-20261202-final'
ARCHIVES = c.DATA/'interim/stage2-r01-freedict'
# Reviewer-labelled orthographic edits in this pinned return. Never an admission whitelist.
ORTHOGRAPHY = {('de','schönen'),('de','anscheinend'),('de','Ost-Berlin'),
               ('fr','contre-amiral'),('it','medaglia')}


def reconcile(source, table, decisions):
    require(source.keys()==table.keys()==decisions.keys(), 'Return inventory differs')
    for sid,row in source.items():
        review = decisions[sid]
        require(set(review)==B['REVIEW_FIELDS']|{'sense_id'} and review['sense_id']==sid,
                'Unexpected decision fields')
        expected = {k:v for k,v in row.items() if k!='source_context'}
        require(table[sid]==dict(expected,**review), f'Changed source or conflicting decision: {sid}')


def load_return(lang, master, rows, summary):
    original = master['archives'][lang]
    files = c.V['files'](c.LARGE/original['file'],original['sha256'])
    spec = summary[lang]
    returned = c.V['files'](RETURNS/spec['file'],spec['sha256'])
    info = json.loads(returned['review-summary.json'])
    decisions = c.V['jsonl'](returned['review-decisions.jsonl'])
    _,table = c.V['csv_rows'](returned[lang+'-review.csv'])
    reconcile(rows,table,decisions)
    counts = Counter(d['reviewer_decision'] for d in decisions.values())
    require(info['source_archive']==original['file'] and info['source_archive_sha256']==original['sha256']
            and info['source_manifest_sha256']==c.digest(files['manifest.json'])
            and info['master_manifest_sha256']==c.BIG_PIN and info['language']==lang
            and info.get('baseline',master['baseline'])==master['baseline']
            and info['status']=='editorial-review-only' and info['apk_allowed'] is False
            and info['admitted_records']==info['remaining_unreviewed_records']==0
            and info['completion_status']=='complete'
            and len(rows)==len(info['completed_sense_ids'])==info['total_original_records']
            ==info['total_reviewed_records']==1000 and set(info['completed_sense_ids'])==set(rows)
            and counts==Counter(spec['counts'])==Counter(info.get('decision_counts',
                                                               info.get('counts_by_reviewer_decision'))),
            f'Invalid return summary: {lang}')
    evidence = dict(archive_sha256=original['sha256'],source_manifest_sha256=info['source_manifest_sha256'],
                    source_context_sha256=c.digest(files['source-context.jsonl']),return_sha256=spec['sha256'],
                    decisions_sha256=c.digest(returned['review-decisions.jsonl']))
    return decisions,evidence


def save(folder, name, data):
    path = folder/name
    path.write_text(AD['canonical_json'](data)+'\n',encoding='utf-8',newline='\n')
    return AD['checksum'](path)


def prepare(output):
    summary = json.loads(c.checked(RETURNS/'combined-review-summary.json',SUMMARY))
    require(summary['original_master_sha256']==c.BIG_PIN and summary['apk_allowed'] is False
            and not summary['admitted_records'],'Unexpected summary')
    with ZipFile(RETURNS/'LexiFlow_4000_Editorial_Returns.zip') as bundle:
        names = [summary[l]['file'] for l in c.LANG]+['combined-review-summary.json','README_RU.md']
        require(sorted(bundle.namelist())==sorted(names) and all(
            bundle.read(n)==(RETURNS/n).read_bytes() for n in names),'Outer ZIP differs')
    master,canonical = c.sealed(c.LARGE,c.BIG_PIN)
    held = json.loads(c.checked(c.STAT/'hold.json',HOLD))
    require(c.history()[4]==held and len(held.keys() & canonical.keys())==14,'Hold reconciliation failed')
    pins,existing,spellings = c.V['baseline_inventory'](c.BASE,B['FIRST'])
    require(pins==master['baseline'] and not c.words(canonical)&spellings,'Baseline overlap')
    current = AD['pinned'](c.BASE/'manifest.json',B['FIRST'])
    parts,inputs = {},{}
    for lang in c.LANG:
        rows = {s:r for s,r in canonical.items() if r['language']==lang}
        parts[lang],inputs[lang] = load_return(lang,master,rows,summary)
    decisions = B['merge_returns'](parts.values())
    require(Counter(d['reviewer_decision'] for d in decisions.values())==Counter(summary['total']),
            'Decision totals differ')
    B['verify_context'](canonical,master['sources'],STAGING,ARCHIVES,current)
    proposed,excluded = B['separate'](canonical,decisions,master['sources'],existing,held)
    for row in excluded:
        src = canonical[row['sense_id']]
        row.update({k:src[k] for k in ('language','spelling','entry_id','translations','original_sense')})
        if row['reason']=='semantic-revision' and c.key(src) in ORTHOGRAPHY:
            row['reason']='unsupported-orthographic-revision'
    require(all(r['category']=='source-attested-unchanged' for r in proposed)
            and len(proposed)+len(excluded)==4000,'Unexpected scope')
    proposals = {}
    with closing(AD['connect'](c.BASE/'dictionary.sqlite')) as db:
        for label in (*c.LANG,'combined'):
            languages = c.LANG if label=='combined' else (label,)
            records = [r for r in proposed if r['language'] in languages]
            omissions = [r for r in excluded if r['language'] in languages]
            counts = B['proposed_counts'](records,db)
            require(all(v['senses']==v['new_spellings']==v['new_entries']==v['proposed_translations']
                        for v in counts.values()),'Unexpected additions')
            proposal = dict(status='exact-id-proposal-pending-owner',apk_allowed=False,allowed_use=AD['USAGE'],
                baseline=pins,sources={l:master['sources'][l] for l in languages},counts=counts,
                proposed_senses=len(records),records=records,inputs=dict(master_sha256=c.BIG_PIN,
                summary_sha256=SUMMARY,hold_sha256=HOLD,returns={l:inputs[l] for l in languages}))
            proposals[label] = proposal,omissions
    AD['verify_sources'](proposals['combined'][0],STAGING,ARCHIVES,current)
    output.mkdir()
    index = {}
    for label,(proposal,omissions) in proposals.items():
        folder = output/label
        folder.mkdir()
        index[label] = dict(proposal=save(folder,'proposal.json',proposal),
                            excluded=save(folder,'excluded.json',omissions),
                            eligible=proposal['proposed_senses'],reasons=Counter(r['reason'] for r in omissions))
        print(label,index[label])
    print('index',save(output,'index.json',index))


if __name__=='__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    prepare(parser.parse_args().output)
