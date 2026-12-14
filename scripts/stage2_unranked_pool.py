"""Estimate the unranked tail of existing FreeDict snapshots. Aggregate only."""
import argparse
import json
from pathlib import Path
import re
import tarfile
from xml.etree import ElementTree as ET

import stage2_coverage as c
from stage2_evidence import ARCHIVES, STAGING

T = c.T
nodes = T['nodes']
normalize = c.AD['normalize']


def screen(entry, blocked):
    heads = T['values'](orth for form in nodes(entry,'form') if form.get('type') in (None,'lemma')
                        for orth in nodes(form,'orth'))
    heads = {normalize(h) for h in heads if len(h)>1 and h.isalpha()}-blocked
    if not heads:
        return set(),set()
    return heads,heads if next(candidates(entry),None) else set()


def candidates(entry):
    for number,sense in enumerate(entry.iter(T['TEI']+'sense'),1):
        pos = T['values'](nodes(sense,'gramGrp/pos')) or T['values'](nodes(entry,'gramGrp/pos'))
        quotes = [T['raw'](q) for cit in nodes(sense,'cit') if cit.get('type')=='trans'
                  and cit.get(T['XML_LANG'])=='ru' for q in nodes(cit,'quote')]
        if len(pos)!=1 or len(quotes)!=1 or not re.fullmatch('[А-Яа-яЁё\u0301 -]+',quotes[0]):
            continue
        if not T['usable'](quotes[0]) or not re.search('[а-яёА-ЯЁ]',quotes[0]):
            continue
        children = [child for child in nodes(sense,'sense') if T['values'](nodes(child,'def'))]
        if T['values'](nodes(sense,'def')) or len(children)==1:
            yield number,sense,pos[0],quotes[0]


def census():
    master = json.loads(c.checked(c.LARGE/'master-manifest.json',c.BIG_PIN))
    path, = (c.ROOT/'LexiFlow_Stage2_Dictionary_Full_Audit').rglob('all-queue-index.csv')
    rows = c.V['csv_rows'](c.checked(path,c.V['AUDIT_SHA256']))[1]
    result = {}
    for lang in c.LANG:
        src = master['sources'][lang]
        T['source_evidence'](STAGING,ARCHIVES,src)
        blocked = {normalize(r['spelling']) for r in rows.values() if r['language']==lang}
        tail,subset = set(),set()
        with tarfile.open(ARCHIVES/src['archive'],'r:xz') as tar, tar.extractfile(src['tei_member']) as stream:
            for _,entry in ET.iterparse(stream):
                if entry.tag==T['TEI']+'entry':
                    heads,scoped = screen(entry,blocked)
                    tail.update(heads)
                    subset.update(scoped)
                    entry.clear()
        result[lang] = dict(archive_sha256=src['archive_sha256'],blocked_keys=len(blocked),
                            alphabetic_tail=len(tail),context_subset=len(subset))
    return result


if __name__=='__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,required=True)
    args = parser.parse_args()
    stats = census()
    with args.output.open('x',encoding='utf-8',newline='\n') as out:
        json.dump(stats,out,indent=2)
    print(stats)
