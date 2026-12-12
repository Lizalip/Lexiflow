"""Verify the Stage 2 review inputs and write a non-importable exact-ID shortlist."""
import argparse
import csv
import hashlib
import json
import re
import sqlite3
import sys
from collections import Counter
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'research/prototypes/sqlite_poc'))
from research_multilingual import editorial  # noqa: E402

LANGUAGES = {'de': 'stage2-p3c3-de', 'es': 'stage2-p3c2-es',
             'fr': 'stage2-p3c2-fr-v2', 'it': 'stage2-p3c2-it'}
FIELDS = ('entry_id', 'sense_id', 'spelling', 'pos', 'translations', 'original_sense',
          'original_parent', 'direct_definitions_unreviewed', 'child_definitions_unreviewed',
          'rank', 'source_url', 'license')
BASE = {
    'manifest.json': 'b9f873a60f102de2c852b80ba5c1689fe888862a7c49ee9ff6780a07a53ca11a',
    'dictionary.sqlite': '2c475354166dd852ffba6b6219aca8e143204e2e63a0cab46e7195ff006f231b',
}


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def check(condition, message):
    if not condition:
        raise ValueError(message)


def read(path, separator=','):
    with path.open(encoding='utf-8-sig', newline='') as stream:
        return list(csv.DictReader(stream, delimiter=separator))


def load_json(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def package(review, suffix):
    outer = review / f'LexiFlow_Stage2_Dictionary_{suffix}'
    files = [path for path in outer.rglob('README_RU.md') if path.is_file()]
    check(len(files) == 1, f'Missing or ambiguous package: {suffix}')
    return files[0].parent


def index(rows, name):
    result = {row['sense_id']: row for row in rows}
    check(len(result) == len(rows) and '' not in result, f'Duplicate or missing sense: {name}')
    return result


def compare(rows, canonical, name):
    for row in rows:
        original = canonical.get(row['sense_id'])
        check(original is not None and row['language'] == original['language']
              and all(original[field] == row[field] for field in FIELDS),
              f'Source identity or literal differs: {name}, {row["sense_id"]}')


def seals(folder):
    sums = folder / 'SHA256SUMS.txt'
    if not sums.is_file():
        return 0
    expected = {}
    for line in sums.read_text(encoding='utf-8-sig').splitlines():
        sha, name = line.split(maxsplit=1)
        check(Path(name).name == name and name not in expected, f'Invalid checksum path: {name}')
        expected[name] = sha
    check(set(expected) == {p.name for p in folder.iterdir() if p.is_file()} - {sums.name},
          f'Checksum inventory differs: {folder.name}')
    for name, sha in expected.items():
        check(digest(folder / name) == sha, f'Review checksum differs: {folder.name}/{name}')
    return len(expected)


def run(data, output):
    review = data / 'review'
    base = data / 'processed/stage2-enriched-final'
    for name, sha in BASE.items():
        check(digest(base / name) == sha, f'Accepted baseline differs: {name}')
    canonical = {}
    evidence = {}
    random_rows = {}
    random_audit = load_json(review / 'stage2-p3c3-qa/audit.json')['languages']
    for lang, name in LANGUAGES.items():
        folder = review / name
        _, samples, queue, info, license_text = editorial(
            review / 'stage2-tei-staging-20261202-final', data / 'interim/stage2-r01-freedict', lang)
        check(info == load_json(folder / 'candidate.json'), f'Candidate manifest differs: {lang}')
        for file, payload in [('sample.csv', samples), ('queue.csv', queue), ('COPYING.txt', license_text)]:
            check((folder / file).read_bytes() == payload, f'Pinned source replay differs: {lang}/{file}')
        rows = [dict(row, language=lang) for row in read(folder / 'queue.csv')]
        identities = index(rows, lang)
        check(not canonical.keys() & identities.keys(), f'Cross-language duplicate: {lang}')
        canonical.update(identities)
        ballot = review / f'stage2-p3c3-qa/{lang}-random.csv'
        check(digest(ballot) == random_audit[lang]['random_sample_sha256'], f'Random source differs: {lang}')
        sampled = sorted(rows, key=lambda row: hashlib.sha256(
            f'20261202/{lang}/{row["sense_id"]}'.encode()).digest())[:200]
        check([row['sense_id'] for row in sampled] == [row['sense_id'] for row in read(ballot)],
              f'Random seed replay differs: {lang}')
        random_rows[lang] = [row['sense_id'] for row in sampled]
        evidence[lang] = info

    folders = {name: package(review, name) for name in
               [*(f'QA_batch{i:02}' for i in range(1, 5)), 'QA_final', 'Full_Audit',
                'Expansion_batch01', 'Expansion_final']}
    verified = {name: seals(folder) for name, folder in folders.items()}
    qa = folders['QA_final']
    random_path = qa / 'all-ai-review-800.csv'
    random_review = index(read(random_path), 'random review')
    compare(random_review.values(), canonical, 'random review')
    for lang, selection in random_rows.items():
        check(set(selection) == {sid for sid, row in random_review.items() if row['language'] == lang},
              f'Random review membership differs: {lang}')
    batches = {}
    for i in range(1, 5):
        folder = folders[f'QA_batch{i:02}']
        batch = index(read(folder / 'all-ai-review-200.csv'), f'batch {i}')
        check(len(batch) == 200 and not batches.keys() & batch.keys(), f'Invalid QA batch {i}')
        for lang in LANGUAGES:
            parts = list(folder.glob(f'{lang}-ai-review-*.csv'))
            check(len(parts) == 1 and index(read(parts[0]), lang) ==
                  {sid: row for sid, row in batch.items() if row['language'] == lang},
                  f'Per-language decisions differ in QA batch {i}: {lang}')
        batches.update(batch)
    check(batches == random_review, 'Consolidated random decisions differ from batch decisions')
    for lang in LANGUAGES:
        check(index(read(qa / f'{lang}-ai-review-001-200.csv'), lang) ==
              {sid: row for sid, row in random_review.items() if row['language'] == lang},
              f'Consolidated language view differs: {lang}')

    audit_folder = folders['Full_Audit']
    audit = index(read(audit_folder / 'all-queue-index.csv'), 'full audit')
    compare(audit.values(), canonical, 'full audit')
    check(audit.keys() == canonical.keys(), 'Full audit coverage differs')
    expansion = folders['Expansion_final']
    priority = index(read(expansion / 'all-expansion-1770-reviewed.csv'), 'priority review')
    combined = index(read(expansion / 'combined-2523-unique-review-register.csv'), 'combined register')
    compare(priority.values(), canonical, 'priority review')
    compare(combined.values(), canonical, 'combined register')
    check(combined.keys() == priority.keys() | random_review.keys(), 'Combined membership differs')
    for sid, row in combined.items():
        expansion_row, random_row = priority.get(sid, {}), random_review.get(sid, {})
        check((row['expansion_status'], row['expansion_proposal'], row['random_status'], row['random_proposal']) ==
              (expansion_row.get('new_review_status', ''), expansion_row.get('suggested_translation_not_applied', ''),
               random_row.get('ai_proposal', ''), random_row.get('suggested_translation_not_applied', '')),
              f'Combined register changed an editorial observation: {sid}')
    for lang in LANGUAGES:
        initial = read(audit_folder / f'{lang}-first-300-headwords-review.csv')
        compare(initial, canonical, f'{lang} priority audit')
        check({row['sense_id'] for row in initial} ==
              {sid for sid, row in priority.items() if row['language'] == lang}, f'{lang} priority scope differs')
    first = folders['Expansion_batch01']
    summary = load_json(expansion / 'review-summary.json')
    check(digest(random_path) == summary['random_review_sha256'], 'Random review pin differs')
    for name, sha in summary['inputs'].items():
        check(digest(first / name) == sha, f'Expansion parent input differs: {name}')
    for lang, folder in LANGUAGES.items():
        check(summary['source_queue_hashes'][f'{folder}/queue.csv'] == evidence[lang]['queue_sha256'],
              f'Expansion queue pin differs: {lang}')
    differences = index(read(expansion / 'review-differences.csv'), 'review differences')
    corrections = index(read(expansion / 'correction-proposals.csv'), 'correction proposals')
    unresolved = index(read(expansion / 'uncertain-and-no-context.csv'), 'uncertain or missing context')
    check(differences.keys() == {sid for sid, row in priority.items()
                                if row['review_difference_requires_reconciliation'] == 'true'},
          'Conflicting decision inventory differs')
    check(corrections.keys() == {sid for sid, row in priority.items() if row['suggested_translation_not_applied']},
          'Correction inventory differs')
    check(all(row['admission'] == 'not_authorized_by_this_review' for row in combined.values()),
          'Unexpected authorization in the screening register')

    uri = (base / 'dictionary.sqlite').resolve().as_uri() + '?mode=ro'
    with sqlite3.connect(uri, uri=True) as db:
        present = {row[0] for row in db.execute('SELECT id FROM sense')}
        entries = {row[0] for row in db.execute('SELECT id FROM entry')}
        spellings = set(db.execute("SELECT language,spelling FROM entry WHERE language IN ('de','es','fr','it')"))
    proposal = []
    child_review = []
    exclusions = Counter()
    dispositions = []
    for sid, row in sorted(priority.items()):
        record = {field: row[field] for field in ('language', *FIELDS)}
        if sid in present:
            reason = 'already-admitted'
        elif sid in differences or sid in corrections or sid in unresolved:
            reason = 'reconciliation-or-editorial-review'
        elif audit[sid]['priority'] != 'P2_metadata_context':
            reason = 'technical-or-editorial-risk'
        elif row['new_review_status'] != 'recommend_keep' or not row['pos']:
            reason = 'needs-direct-source-context'
        elif not row['direct_definitions_unreviewed']:
            locators = re.findall(r'\b[a-z]{3}-rus:2025\.11\.23:\d+(?::\d+)+ · ',
                                  row['child_definitions_unreviewed'])
            if len(locators) == 1 and ' | ' not in row['translations']:
                reason = 'single-child-context-for-human-review'
                child_review.append(record)
            else:
                reason = 'needs-direct-source-context'
        else:
            reason = 'proposed-for-human-review'
            proposal.append(record)
        dispositions.append(dict(record, disposition=reason))
        exclusions[reason] += 1
    counts = {}
    for lang in LANGUAGES:
        selected = [row for row in proposal if row['language'] == lang]
        counts[lang] = dict(senses=len(selected),
                            new_spellings=len({row['spelling'] for row in selected
                                               if (lang, row['spelling']) not in spellings}),
                            new_entries=len({row['entry_id'] for row in selected if row['entry_id'] not in entries}),
                            translations=sum(len(row['translations'].split(' | ')) for row in selected))
    child_counts = {lang: sum(row['language'] == lang for row in child_review) for lang in LANGUAGES}
    payload = dict(status='research-shortlist-not-authorized', app_package=False, baseline=BASE,
                   handoff_source_zip_sha256=summary['source_archive_sha256'], source=evidence,
                   sealed_files=verified, random_reviews=len(random_review), total_queue=len(canonical),
                   priorities=dict(Counter(row['priority'] for row in audit.values())),
                   priority_spellings=len({(row['language'], row['spelling']) for row in priority.values()}),
                   combined_reviews=len(combined), reviewed_overlap=len(priority.keys() & random_review.keys()),
                   combined_already_admitted=len(combined.keys() & present),
                   review_differences=len(differences), correction_proposals=len(corrections),
                   unresolved=len(unresolved), dispositions=dict(exclusions), proposed_counts=counts,
                   single_child_review=child_counts,
                   required=['Exact source sense and Russian translation review', 'Reconcile exclusions separately',
                             'Explicit owner decision with allowed use and verified attribution',
                             'Verify additive v5 package and unchanged baseline references'])
    output.mkdir(parents=True, exist_ok=False)
    p0 = [row for row in audit.values() if row['priority'] == 'P0_source_check']
    for file, value in [('audit.json', payload), ('priority-dispositions.json', dispositions),
                        ('single-child-review.json', child_review), ('p0-source-check.json', p0)]:
        (output / file).write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n',
                                   encoding='utf-8', newline='\n')
    print(json.dumps({key: value for key, value in payload.items() if key != 'source'}, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--data', type=Path, default=Path('research/data'))
    parser.add_argument('--output', type=Path, required=True)
    options = parser.parse_args()
    run(options.data, options.output)
