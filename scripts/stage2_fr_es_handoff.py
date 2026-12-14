"""Verify the frozen return ledger and prepare a local, byte-preserving next handoff."""
import argparse
from collections import Counter
import json
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

import stage2_fr_es_returns as fr
from stage2_frequency_sample import LEDGER
from stage2_fr_es_returns import c, post, require

VERIFIED = c.ROOT/'stage2-fr-es-verified-01'


def prepare(output):
    ledger = c.B['load_rows'](VERIFIED/'ledger.jsonl',LEDGER)
    index = json.loads(c.checked(VERIFIED/'index.json','35f7cd308ab1614f91d696354f876e421af9745696d00dfce455729dbeb19d05'))
    _,ids,words = c.V['baseline_inventory'](post.BASE,post.CURRENT)
    groups = {}
    for lang,pins in index.items():
        proposal = json.loads(c.checked(VERIFIED/lang/'proposal.json',pins['proposal']))
        excluded = json.loads(c.checked(VERIFIED/lang/'excluded.json',pins['excluded']))
        rows = {r['sense_id']:r for r in proposal['records']}
        post.disjoint(rows,ids,words)
        require(len(rows)==proposal['proposed_senses'] and not rows.keys() & {r['sense_id'] for r in excluded}
                and all(r['approval']=='pending-owner' and r['translations']==r['proposed_translation']
                        and ledger[s]['review']=='C-returned' for s,r in rows.items()),'Invalid pending scope')
        groups[lang] = rows
    require(groups['combined']=={**groups['fr'],**groups['es']},'Union mismatch')
    archive = json.loads(c.checked(VERIFIED/'pilots.json','1c8a3f39531a5bb3f9135aecdd9c338e5769344507369b837faf61cdb2d30d91'))
    evidence = fr.e.evidence()
    for batch in archive['records'].values():
        for sid,r in batch.items():
            require(evidence[sid]['reverse']==r['reverse_dependent'] and not r['sufficient_for_admission']
                    and ledger[sid]['review']=='pilot-returned','Pilot evidence differs')
    master,canonical = c.sealed(*post.PINS['C'])
    held = json.loads(c.checked(c.STAT/'hold.json',fr.previous['HOLD']))
    a = c.B['load_rows'](c.A/'source-context.jsonl',c.B['LEGACY_CONTEXT'])
    skipped = sorted(a.keys() & held.keys())
    next_c = {s:r for s,r in canonical.items() if r['language'] in ('it','de')}
    require(len(skipped)==20 and len(a)==600 and len(next_c)==2510
            and not next_c.keys() & held.keys() and not a.keys() & next_c.keys(),'Wrong next scope')
    post.disjoint({**a,**next_c},ids|groups['combined'].keys(),words|c.words(groups['combined']))
    require(all(ledger[s]['review']=='pending' for s in (a.keys()|next_c.keys())-set(skipped)),
            'Already reviewed')
    coverage = {}
    for lang in sorted(c.LANG):
        base = sum(l==lang for l,w in words)
        pending = Counter(r['batches'][0] for r in ledger.values() if r['language']==lang and r['review']=='pending')
        coverage[lang] = dict(accepted=base,proposed=len(groups.get(lang,{})),pending=pending)
    sums = c.checked(c.A/'SHA256SUMS.txt','37e45f8cead009b43476d742e3cbcbea9dacb1951deea4eb1597c35093c2dd78')
    payload = {'SHA256SUMS.txt':sums}
    for line in sums.decode().splitlines():
        pin,name = line.split()
        payload[name] = c.checked(c.A/name,pin)
    output.mkdir()
    for lang in ('it','de'):
        spec = master['archives'][lang]
        (output/spec['file']).write_bytes(c.checked(c.FINAL/spec['file'],spec['sha256']))
        c.V['files'](output/spec['file'],spec['sha256'])
    path = output/'batch-A-original.zip'
    with ZipFile(path,'x') as out:
        for name,data in sorted(payload.items()):
            out.writestr(ZipInfo(name),data,compress_type=ZIP_DEFLATED,compresslevel=9)
    with ZipFile(path) as check:
        require({n:check.read(n) for n in check.namelist()}==payload,'Legacy transport changed')
    c.write(output/'A-skip.json',dict(excluded_sense_ids=skipped,manifest=c.B['LEGACY'],context=c.B['LEGACY_CONTEXT']))
    c.write(output/'coverage.json',dict(ledger=LEDGER,coverage=coverage,proposal=index['combined']['proposal']))
    print(coverage)
    for file in sorted(output.iterdir()):
        print(file.name,c.AD['checksum'](file))


if __name__=='__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    prepare(parser.parse_args().output)
