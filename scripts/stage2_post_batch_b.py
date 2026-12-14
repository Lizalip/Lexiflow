"""Read-only post-B checks and research outputs. No dictionary build or approvals."""
import argparse
from contextlib import closing
import json
from pathlib import Path

import stage2_coverage as c
import stage2_evidence as e
import stage2_pilots as pilots

BASE = c.DATA/'processed/stage2-batch-b-additive'
CURRENT = '6ae107ab99af514c7df8d79b3c2d84e6cc6b5233aa78e574b0598539fac8fb15'
SQLITE = 'c9cc0997fd58f819653bfb37c0bcea3947a663eaa36a4d571e395c741141d905'
PINS = {
    'C': (c.FINAL,'a3af126b154db7255edbe24ae6fd15d30fcfbdad44dde23fe287024146faad78'),
    'multi': (pilots.DEST['multi'],'59828158d923cf46f8c66785c96471bafba6d88d6d6fb88978753de6b2e57fd5'),
    'attested': (pilots.DEST['attested'],'5352cda0216035c4d988f81a4a541999457a747db0f4d52759b185301278d9ab'),
}
EXCLUDED = '46297d3c1694d1c4ba538741ca58116b33fe4f8de572acc50048f8ab841f9bc8'
# These exact pairs are research hypotheses, never rules applied to other words.
EDITS = {
    '090d6c1d-f63b-556a-a6b2-d40f61019e6d': ('schönen','v','осветлят','осветлять','infinitive-check'),
    '09b4bfc4-f367-59eb-87f6-014cbc4e8437': ('contre-amiral','n','контор-адмирал','контр-адмирал','typo'),
    '592dd6c8-bf55-5eac-829b-d09de8e05db9': ('anscheinend','adv','повидимому','по-видимому','hyphen'),
    'e0eeea3d-c74e-5ac0-9eda-49cdc940189a': ('Ost-Berlin','n','восточный Берлин','Восточный Берлин','toponym-check'),
    'eb612355-be9c-5178-a51f-31a0c5d8eebb': ('medaglia','n','Медаль','медаль','common-noun-case'),
}


def correction(row, edit):
    sid = row['sense_id']
    c.require(sid in EDITS and edit['reviewer_decision']=='recommend_revise'
              and edit['reason']=='unsupported-orthographic-revision'
              and all(row[k]==edit[k] for k in ('sense_id','entry_id','language','spelling','original_sense','translations'))
              and (row['spelling'],row['pos'],row['translations'],edit['proposed_correction'])==EDITS[sid][:4],
              'Unpinned editorial change')
    target = row['source_context']['target']
    c.require(target['locator']==row['original_sense'] and list(e.elements(target).values())==[row['translations']],
              'Translation boundary mismatch')
    kind = EDITS[sid][-1]
    return dict(source=row,review=edit,kind=kind,requires_context_check=kind.endswith('-check'))


def disjoint(rows, ids, words):
    c.require(len(c.words(rows))==len(rows) and not ids.intersection(rows)
              and not words.intersection(c.words(rows)), 'Duplicate ID or coverage spelling')


def forecast(accepted, pending, reserve):
    def projected(ordinary, conditional):
        return accepted + (ordinary*(pending['A']+pending['C']) +
                           conditional*(pending['multi']+pending['attested']+reserve)+50)//100
    return dict(accepted=accepted,pending=pending,reserve=reserve,
                ordinary_max=projected(100,0),all_pending_max=accepted+sum(pending.values()),
                cautious=projected(60,25),planning=projected(75,50),optimistic=projected(90,75),
                ceiling=projected(100,100))


def verify(output):
    pins,ids,accepted = c.V['baseline_inventory'](BASE,CURRENT)
    c.require(pins['dictionary.sqlite']==SQLITE,'Current SQLite mismatch')
    current = c.AD['pinned'](BASE/'manifest.json',CURRENT)
    _,old,selected,(audit,groups,_,origin) = e.analyze()
    with closing(c.AD['connect'](BASE/'dictionary.sqlite')) as db:
        export = c.B['verify_baseline'](argparse.Namespace(baseline_sha256=CURRENT,export_baseline=c.BASE),
                                        origin,current,db)
    held = json.loads(c.checked(c.STAT/'hold.json','81f752b78a96c148be10726fe9d4a40ab5bc55ab27fdf09f18a8088140f7fefb'))
    c.require(set(held)==groups['hold'],'Changed historical exclusions')
    sums = c.checked(c.A/'SHA256SUMS.txt','37e45f8cead009b43476d742e3cbcbea9dacb1951deea4eb1597c35093c2dd78')
    for line in sums.decode().splitlines():
        pin,name = line.split()
        c.checked(c.A/name,pin)
    legacy = c.AD['pinned'](c.A/'manifest.json',c.B['LEGACY'])
    a = c.B['load_rows'](c.A/'source-context.jsonl',c.B['LEGACY_CONTEXT'])
    c.require(legacy['sources']==origin['sources'] and len(a)==600, 'Wrong legacy metadata')
    batches = {'A':a}
    for name,(folder,pin) in PINS.items():
        meta,rows = c.sealed(folder,pin)
        c.require(meta['baseline']==export and meta['sources']==origin['sources']
                  and set(rows)==groups[name], 'Queue scope drift')
        if name in selected:
            c.require(rows==selected[name],'Pilot selection differs')
            for lang,spec in meta['archives'].items():
                schema = c.V['files'](folder/spec['file'],spec['sha256'])['decision-schema.json']
                c.require(json.loads(schema)==json.loads(json.dumps(pilots.SCHEMA)), 'Wrong pilot schema')
        batches[name]=rows
    combined = {}
    for batch in batches.values():
        disjoint(batch,ids|combined.keys(),accepted|c.words(combined))
        combined.update(batch)
    c.require(not combined.keys() & groups['B'] and len(combined.keys() & held.keys())==20,'Pending scope differs')
    _,b = c.sealed(c.LARGE,c.BIG_PIN)
    excluded = json.loads(c.checked(c.ROOT/'stage2-batch-b-proposals-01/combined/excluded.json',EXCLUDED))
    changes = {r['sense_id']:correction(b[r['sense_id']],r) for r in excluded
               if r['reason']=='unsupported-orthographic-revision'}
    c.require(changes.keys()==EDITS.keys() and set(b)-ids=={r['sense_id'] for r in excluded},'Exclusion drift')
    extra = {sid:b[sid] for sid in changes}
    disjoint(extra,ids|combined.keys(),accepted|c.words(combined))
    c.B['verify_context']({**combined,**extra},origin['sources'],e.STAGING,e.ARCHIVES,current)
    stats = {}
    for lang in c.LANG:
        local = {s:r for s,r in audit.items() if r['language']==lang}
        n = sum(l==lang for l,_ in accepted)
        pending = {label:len((rows.keys() & local.keys())-held.keys()) for label,rows in batches.items()}
        prior = old[lang]
        c.require(n==prior['accepted']+len(groups['B'] & ids & local.keys())
                  and all(count==prior[k] for k,count in pending.items()),'Forecast inventory mismatch')
        # Historical reserves exclude the entire original B, including all 640 withheld IDs.
        stats[lang] = forecast(n,pending,prior['multi_extra']+prior['attested_extra'])
        stats[lang].update(raw=len(local),spellings=len(c.words(local)),admitted_senses=len(ids & local.keys()),
                           reviewed_B=len(groups['B'] & local.keys()),held_A=len(groups['A'] & local.keys() & held.keys()),
                           reserve_M=prior['multi_extra'],reserve_S=prior['attested_extra'])
    output.mkdir()
    proposal = dict(status='research-only',apk_allowed=False,owner_approval=None,baseline=pins,
                    source_master=c.BIG_PIN,excluded_sha256=EXCLUDED,sources=origin['sources'],hypotheses=changes)
    for name,doc in [('five-edits.json',proposal),('coverage.json',dict(baseline=pins,export=export,languages=stats))]:
        c.write(output/name,doc)
        print(name,c.AD['checksum'](output/name))


if __name__=='__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    verify(parser.parse_args().output)
