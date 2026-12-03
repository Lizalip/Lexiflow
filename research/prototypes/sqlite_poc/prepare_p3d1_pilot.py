"""Reproduce the owner's P3D1 admission from the four pinned editorial files."""
import argparse
import csv
import io
from collections import Counter
from pathlib import Path
from tempfile import TemporaryDirectory

from release_package import checksum, read_manifest
from research_german_admission import decisions
from research_multilingual import USAGE, canonical_json, editorial

OWNER = 'LexiFlow owner, explicit P3D1 decision in the task dated 2026-12-02'
REVIEW = {
    'de': ('stage2-p3c3-de', 'fe6c0659daf5d99ba52c4c2b003088b3db96e58403fcdda6fe3c59afec869ed2', (75, 25, 1, 7)),
    'es': ('stage2-p3c2-es', 'b737f9e0d33761990b902e97931ed5774299de657eef2670ce64db65df67b736', (74, 21, 8, 3)),
    'fr': ('stage2-p3c2-fr-v2', '97bcaeadda930edd840fc2397ddeb8a7c037542a7878d4b2e52eba9f1be70c8f', (41, 49, 3, 11)),
    'it': ('stage2-p3c2-it', 'f9171bee125353fcc15dc8733e019a50b62251b11c27435bed94eb67bd0a918b', (52, 30, 18, 11)),
}


def csv_rows(data):
    return list(csv.DictReader(io.StringIO(data.decode('utf-8-sig'), newline='')))


def verify_review(language, review, candidate, samples, summary):
    _, review_pin, counts = REVIEW[language]
    csv_name = f'{language}_review.csv'
    expected = dict(zip(('accept', 'revise', 'reject', 'uncertain'), counts))
    if checksum(review) != review_pin:
        raise ValueError(f'{language}: reviewed CSV SHA-256 mismatch')
    if (summary['review_file'], summary['review_sha256'], summary['source_sha256'],
            summary['rows'], summary['decisions']) != (
            csv_name, review_pin, read_manifest(candidate)['sample_sha256'], sum(counts), expected):
        raise ValueError(f'{language}: review summary does not match the pinned inputs')
    rows = csv_rows(review.read_bytes())
    ids = {row['sense_id'] for row in rows}
    if (ids != {row['sense_id'] for row in csv_rows(samples)}
            or len(ids) != len(rows) or Counter(row['decision'] for row in rows) != expected):
        raise ValueError(f'{language}: decision counts or target sense IDs do not match')
    return dict(owner=OWNER, candidate_manifest_sha256=checksum(candidate), review_sha256=review_pin,
                sense_ids=sorted(row['sense_id'] for row in rows if row['decision'] == 'accept'))


def prepare(review_dir, candidates, staging, archives, output):
    if output.exists():
        raise FileExistsError(output)
    if not all((review_dir / name).is_file() for name in ('README.md', 'issues.csv', 'review_summary.json')):
        raise ValueError('incomplete editorial archive')
    summary = read_manifest(review_dir / 'review_summary.json')
    if summary['status'] != 'preliminary_ai_review_only' or set(summary['languages']) != set(REVIEW):
        raise ValueError('unexpected review summary')
    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output.parent) as temp:
        target = Path(temp) / 'admission'
        target.mkdir()
        specs = {}
        for language, (folder, _, _) in REVIEW.items():
            directory = candidates / folder
            _, samples, queue, evidence, copying = editorial(staging, archives, language)
            for name, regenerated in (('sample.csv', samples), ('queue.csv', queue), ('COPYING.txt', copying),
                                      ('candidate.json', canonical_json(evidence).encode())):
                if (directory / name).read_bytes() != regenerated:
                    raise ValueError(f'{language}: canonical {name} differs from regenerated input')
            review = review_dir / f'{language}_review.csv'
            candidate = directory / 'candidate.json'
            permission = verify_review(language, review, candidate, samples, summary['languages'][language])
            review_copy = target / review.name
            review_copy.write_bytes(review.read_bytes())
            auth = target / f'{language}-authorization.json'
            auth.write_bytes(canonical_json(permission).encode())
            try:
                decisions(review_copy, samples, auth, checksum(candidate))
            except ValueError as error:
                raise ValueError(f'{language}: {error}') from error
            specs[language] = dict(scope='sample', review=review.name, authorization=auth.name)
            print(f"{language}: {len(permission['sense_ids'])} permitted senses")
        (target / 'plan.json').write_bytes(canonical_json(
            dict(owner=OWNER, usage=USAGE, include_en=True, languages=specs)).encode())
        target.rename(output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('review-dir', 'candidates', 'staging', 'archives', 'output'):
        parser.add_argument(f'--{name}', type=Path, required=True)
    args = parser.parse_args()
    prepare(args.review_dir, args.candidates, args.staging, args.archives, args.output)


if __name__ == '__main__':
    main()
