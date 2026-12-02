"""Audit pinned editorial queues and draw independent, repeatable review samples."""
import argparse
import csv
import hashlib
import io
import re
import unicodedata
from collections import Counter, defaultdict
from pathlib import Path
from tempfile import TemporaryDirectory

from prototype import normalize
from release_package import connect
from research_german_package import canonical_json, csv_bytes, verify_hashes
from research_multilingual import LANGUAGES, editorial

REVIEW_LANGUAGES = LANGUAGES[1:]
SEED = 20261202
SAMPLE_SIZE = 200
LONG_TRANSLATION = 120
P3B1 = {
    'dictionary.sqlite': 'f7c894bb23738eb4f4979a18ef8f8638113b4819d78cfb78d37e8d27ea438bcf',
    'editorial-de.csv': '0f18c96de60b244a0f9b8451819f8ae891d628c1c54faec3a8ef8ecf14db42f4',
}
TECHNICAL = re.compile(r'\[\[|\]\]|\{\{|\}\}|<\/?[a-z][^>]*>|&(?:[a-z]+|#\d+|#x[0-9a-f]+);',
                       re.IGNORECASE)
REFERENCE = re.compile(r'^(?:см\.|см\s|ср\.|смотри\s|перенаправление\b|форма слова\b|'
                       r'см\.\s*также\b|see\b|see also\b|form of\b|(?:https?://|www\.)\S+|[→⇒])',
                       re.IGNORECASE)
MOJIBAKE = re.compile(r'\ufffd|\?(?:\?){2,}|(?:Ã[\u0080-\u00bf]|Ð[\u0080-\u00bf]|Ñ[\u0080-\u00bf]){2,}')
ISSUES = ('missing_translation', 'empty_translation', 'damaged_translation', 'technical_marker',
          'reference_like', 'long_translation', 'duplicate_exact', 'duplicate_normalized',
          'repeated_translation_set_across_senses', 'pos_missing', 'pos_multiple', 'pos_differs_from_entry',
          'headword_not_nfc')


def decode_csv(content):
    with io.StringIO(content.decode('utf-8-sig'),newline='') as stream:
        return list(csv.DictReader(stream))


def identity_map(rows):
    result = {}
    for row in rows:
        key = row['sense_id']
        if key in result:
            raise ValueError(f'duplicate sense ID: {key}')
        result[key] = row['entry_id'],row['spelling']
    return result


def german_crosswalk(p3b1, queue, sample):
    verify_hashes(p3b1,P3B1)
    old_sample = identity_map(decode_csv((p3b1/'editorial-de.csv').read_bytes()))
    new_sample = identity_map(decode_csv(sample))
    with connect(p3b1/'dictionary.sqlite','ro') as db:
        old_queue = {sense:(entry,spelling) for sense,entry,spelling in db.execute(
            "SELECT s.id,e.id,e.spelling FROM sense s JOIN entry e ON e.id=s.entry_id WHERE e.language='de'")}
    new_queue = identity_map(queue)
    if old_sample != new_sample or old_queue != new_queue:
        raise ValueError('German identity or ownership differs from P3B1')
    return dict(sample_sense_ids=len(new_sample),sample_entry_ids=len({v[0] for v in new_sample.values()}),
                queue_sense_ids=len(new_queue),queue_entry_ids=len({v[0] for v in new_queue.values()}),
                same_sample_bytes=(p3b1/'editorial-de.csv').read_bytes()==sample)


def orthography(word):
    if word.isupper():
        return 'uppercase'
    if word.islower():
        return 'lowercase'
    if word.istitle():
        return 'titlecase'
    if any(char.islower() or char.isupper() for char in word):
        return 'mixed'
    return 'caseless'


def without_marks(word):
    return ''.join(char for char in unicodedata.normalize('NFD',word)
                   if not unicodedata.category(char).startswith('M'))


def audit(compiled, language):
    entries,senses,translations,rows = compiled[:4]
    entry_pos = {row[0]:row[2] for row in entries}
    translations_by_sense = defaultdict(list)
    for sense,text,*_ in translations:
        translations_by_sense[sense].append(text)
    issues = []
    counts = dict.fromkeys(ISSUES,0)
    positions = Counter()
    signatures = {}
    maximum = 0

    def flag(kind,row,wording=''):
        counts[kind] += 1
        issues.append(dict(language=language,issue=kind,entry_id=row['entry_id'],sense_id=row['sense_id'],
                           spelling=row['spelling'],wording=wording))

    for row in rows:
        word = row['spelling']
        if word != unicodedata.normalize('NFC',word):
            flag('headword_not_nfc',row)
        tags = [tag.strip() for tag in row['pos'].split(',') if tag.strip()]
        positions.update(tags)
        if not tags:
            flag('pos_missing',row)
        if len(tags)>1:
            flag('pos_multiple',row,row['pos'])
        article_pos = entry_pos[row['entry_id']]
        if article_pos and tags and set(tags)!=set(article_pos.split(', ')):
            flag('pos_differs_from_entry',row,article_pos+' → '+row['pos'])
        words = translations_by_sense[row['sense_id']]
        if not words:
            flag('missing_translation',row)
        seen_exact,seen_normalized = set(),set()
        for text in words:
            maximum = max(maximum,len(text))
            if not text.strip():
                flag('empty_translation',row,text)
            damaged = MOJIBAKE.search(text) or any(unicodedata.category(char) in {'Cc','Cf','Cs','Co','Cn'} for char in text)
            if damaged:
                flag('damaged_translation',row,text)
            if TECHNICAL.search(text):
                flag('technical_marker',row,text)
            if REFERENCE.match(text.strip()):
                flag('reference_like',row,text)
            if len(text)>LONG_TRANSLATION:
                flag('long_translation',row,text)
            key = normalize(text) if '\x00' not in text and not any(
                unicodedata.category(char)=='Cs' for char in text) else None
            if text in seen_exact:
                flag('duplicate_exact',row,text)
            elif key and key in seen_normalized:
                flag('duplicate_normalized',row,text)
            seen_exact.add(text)
            if key:
                seen_normalized.add(key)
        if seen_normalized:
            signature = word, frozenset(seen_normalized)
            first = signatures.setdefault(signature,row['sense_id'])
            if first != row['sense_id']:
                flag('repeated_translation_set_across_senses',row,first)

    spellings = defaultdict(set)
    folded = defaultdict(set)
    unmarked = defaultdict(set)
    for identifier,word,*_ in entries:
        spellings[word].add(identifier)
        folded[normalize(word)].add(word)
        unmarked[without_marks(normalize(word))].add(normalize(word))
    per_entry = Counter(sense[1] for sense in senses)
    return dict(entries=len(entries),unique_spellings=len(spellings),senses=len(rows),translations=len(translations),
                issues=counts,case_by_spelling=dict(Counter(map(orthography,spellings))),
                pos_by_sense=dict(positions),max_translation_length=maximum,
                spellings_with_diacritics=sum(without_marks(word)!=word for word in spellings),
                spelling_groups_after_casefold=sum(len(group)>1 for group in folded.values()),
                spelling_groups_after_accent_fold=sum(len(group)>1 for group in unmarked.values()),
                homograph_spellings=sum(len(ids)>1 for ids in spellings.values()),
                articles_with_multiple_senses=sum(count>1 for count in per_entry.values())), issues


def draw(rows, language, seed, size):
    def rank(row):
        identifier = row['sense_id']
        return hashlib.sha256(f'{seed}/{language}/{identifier}'.encode()).digest(),identifier
    return [dict(row,stratum='random_qa',reviewer='',decision='',notes='')
            for row in sorted(rows,key=rank)[:size]]


def run(staging, archives, queues, p3b1, output, seed, size):
    if output.exists():
        raise FileExistsError(output)
    if size<1:
        raise ValueError('sample size must be positive')
    output.parent.mkdir(parents=True,exist_ok=True)
    report = dict(status='research_only',seed=seed,requested_per_language=size,
                  sampling_unit='sense_id',sampling_algorithm='SHA-256(seed/language/sense_id), ascending, without replacement',
                  long_translation_code_points=LONG_TRANSLATION,languages={})
    all_issues = []
    with TemporaryDirectory(dir=output.parent) as tmp:
        destination = Path(tmp)/'qa'
        destination.mkdir()
        for language in REVIEW_LANGUAGES:
            compiled,sample,queue,evidence,license_text = editorial(staging,archives,language)
            candidate = canonical_json(evidence).encode()
            expected = {'sample.csv':sample,'queue.csv':queue,'candidate.json':candidate,'COPYING.txt':license_text}
            pins = {name:hashlib.sha256(data).hexdigest() for name,data in expected.items()}
            verify_hashes(queues[language],pins)
            if language=='de':
                report['p3b1_german_crosswalk'] = german_crosswalk(p3b1,compiled[3],sample)
            metrics,issues = audit(compiled,language)
            all_issues.extend(issues)
            drawn = draw(compiled[3],language,seed,size)
            random_csv = csv_bytes(drawn)
            (destination/f'{language}-random.csv').write_bytes(random_csv)
            target_ids = {row['sense_id'] for row in decode_csv(sample)}
            report['languages'][language] = dict(metrics,input_sha256=pins,
                staging_exclusions=evidence['rejected'],random_sample_rows=len(drawn),
                random_sample_sha256=hashlib.sha256(random_csv).hexdigest(),
                overlap_with_targeted_sample=sum(row['sense_id'] in target_ids for row in drawn))
        if all_issues:
            (destination/'issues.csv').write_bytes(csv_bytes(all_issues))
        else:
            (destination/'issues.csv').write_bytes(
                'language,issue,entry_id,sense_id,spelling,wording\r\n'.encode('utf-8-sig'))
        (destination/'audit.json').write_bytes((canonical_json(report)+'\n').encode())
        destination.rename(output)
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('staging','archives','p3b1','output',*REVIEW_LANGUAGES):
        parser.add_argument('--'+name,type=Path,required=True)
    parser.add_argument('--seed',type=int,default=SEED)
    parser.add_argument('--size',type=int,default=SAMPLE_SIZE)
    args = parser.parse_args()
    report = run(args.staging,args.archives,{code:getattr(args,code) for code in REVIEW_LANGUAGES},
                 args.p3b1,args.output,args.seed,args.size)
    print(canonical_json({'p3b1_german_crosswalk':report['p3b1_german_crosswalk'],
                          'samples':{code:data['random_sample_rows'] for code,data in report['languages'].items()}}))


if __name__ == '__main__':
    main()
