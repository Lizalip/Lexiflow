"""Export the pinned review queues with scoped original TEI evidence, without admission."""
import argparse
import csv
import hashlib
import json
import re
import shutil
import sys
import tarfile
from collections import Counter, defaultdict
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import quote
from xml.etree import ElementTree as ET
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'research/prototypes/sqlite_poc'))
from research_german_package import persistent_id, source_evidence, usable  # noqa: E402
from stage2_tei_staging import TEI, XML_LANG, nodes, values  # noqa: E402

PINS = {
    'audit.json': '5bd52205cd124a74536fa2dc76e7b06c03caa88a3b0b95892d74fc1cc02cc386',
    'p0-source-check.json': '3814edbc9f135b44283051442831922fd9d3db415e748c3874f79ac27e7c095f',
    'priority-dispositions.json': 'fc8dfcf51499dfb56d7ccdbb410c2af9a06b01812bf0b8368d9b5513b88ef7ed',
    'single-child-review.json': '3d0f6a262d4808c062e068dfed78095687bb8cfc85baff3cf49e5594075d5465',
    'high-risk-events.csv': '9e4eaf0e3ff8d509278bc5936121d4ce17f26ca1956b1520f05bd8a0e1e1bf20',
    'review-differences.csv': '88a80f6401c32ecd8a305b40bc25f4b82480f910372e4f942f34e01f83ded97a',
    'combined-2523-unique-review-register.csv': 'cdf5b6009e2f7a48766910c4ec22db16497cd4e3918e7fef97c18bd060efd73e',
}
COUNTS = {'de': 131, 'es': 89, 'fr': 75, 'it': 99}
REVIEW_FIELDS = ('reviewer_decision', 'proposed_correction', 'reviewer_notes')
CSV_FIELDS = ('language', 'spelling', 'entry_id', 'sense_id', 'pos', 'original_russian_translation',
              'source_locator', 'parent_locator', 'parent_sense_context', 'direct_definitions',
              'child_sense_definitions', 'source_examples', 'source_url', 'license', 'attribution',
              'previous_editorial_observations', 'technical_anomalies', 'inclusion_reason', *REVIEW_FIELDS)
README = """# LexiFlow Stage 2 · пакет для редакторской проверки

Задача редактора — определить, соответствует ли русский перевод точному значению
источника, и зафиксировать сомнения или предложение. Пакет подготовлен для
редакторской проверки. Он не даёт разрешения на импорт или распространение.

- Четыре таблицы по языкам содержат 394 значения. У каждой строки один дочерний
  locator с определением и один русский перевод из исходной очереди.
- В `p0-review.csv` отдельно вынесены 30 значений с техническими аномалиями.
  Полный фрагмент исходной TEI-статьи для этих строк включён в JSONL.
- В `editorial-conflicts.csv` отдельно вынесены 20 расхождений. Обе позиции
  и предложения сохранены для сопоставления.
- `source-context.jsonl` содержит точные связи и исходные XML-фрагменты.
  Для связи с CSV используйте `sense_id`. Одна запись может относиться к двум таблицам.

Сначала проверьте `source_locator` и собственный перевод выбранного значения.
Контекст родителя и дочерние определения относятся к своим locator. Само
наличие определения у дочернего значения не подтверждает перевод родителя.
Пустые поля источника означают отсутствие соответствующих данных в выгрузке.
Заполните только `reviewer_decision`, `proposed_correction` и `reviewer_notes`.
Укажите, какие координаты подтверждают вывод. Сохраните исходные ID и строки.
Для CSV выберите UTF-8 и импортируйте все колонки как текст, сохраняя диакритику.

Источник — FreeDict+WikDict, снимок 2025.11.23. Для каждого языка манифест
содержит исходный URL, авторство, происхождение и отпечатки архива. Тексты
CC BY-SA 3.0 приложены по каждому источнику. В пакете отобраны строки очередей,
выписаны исходные XML-фрагменты и добавлены комментарии предварительного
анализа. Исходные переводы и контекст в XML сохранены без редакторской правки.
Предыдущие рекомендации подготовлены с помощью ИИ и требуют редакторского
решения. После него владелец подтверждает точный набор и допустимый способ использования.

Команда из корня проекта

`python scripts/export-stage2-editorial-handoff.py --output research/data/review/stage2-expansion-editorial-handoff --zip artifacts/LexiFlow_Stage2_Editorial_Handoff.zip`

Для контрольного повтора укажите новые пути. Скрипт проверяет закреплённые
источники и входит только в новые каталоги и архивы.
"""


def require(condition, detail):
    if not condition:
        raise ValueError(detail)


def pinned(path):
    data = path.read_bytes()
    require(hashlib.sha256(data).hexdigest() == PINS[path.name], f'Unexpected SHA-256: {path.name}')
    return data


def discover(review, folder, name):
    result = list((review / f'LexiFlow_Stage2_Dictionary_{folder}').rglob(name))
    require(len(result) == 1, f'Missing or ambiguous source: {name}')
    return result[0]


def read_csv(path):
    import io
    return list(csv.DictReader(io.StringIO(pinned(path).decode('utf-8-sig'), newline='')))


def unique(rows):
    result = {row['sense_id']: row for row in rows}
    require(len(result) == len(rows), 'Duplicate review sense')
    return result


def raw(element):
    return ''.join(element.itertext())


def xml(element):
    return ET.tostring(element, encoding='unicode').rstrip()


def examples(element):
    return [{'text': raw(node), 'xml_lang': node.get(XML_LANG), 'xml': xml(node)}
            for node in element if node.tag in {TEI + 'cit', TEI + 'eg', TEI + 'example'}
            and (node.tag != TEI + 'cit' or node.get('type') == 'example')]


def own_context(element, locator):
    return {'locator': locator, 'definitions': [raw(node) for node in nodes(element, 'def')],
            'pos': [raw(node) for node in nodes(element, 'gramGrp/pos')],
            'translations': [{'language': cit.get(XML_LANG), 'quotes': [raw(q) for q in nodes(cit, 'quote')]}
                             for cit in nodes(element, 'cit') if cit.get('type') == 'trans'],
            'examples': examples(element),
            'own_tei_fragments': [xml(node) for node in element if node.tag != TEI + 'sense']}


def source_rows(archive, source, requested, snapshot):
    targets = defaultdict(list)
    prefix = f'{source["pair"]}:{source["version"]}:'
    for row in requested:
        match = re.fullmatch(re.escape(prefix) + r'([1-9]\d*):([1-9]\d*)', row['original_sense'])
        require(match, f'Invalid TEI locator: {row["sense_id"]}')
        ordinal, sense_number = map(int, match.groups())
        targets[ordinal].append((row, sense_number))
    with tarfile.open(archive, 'r:xz') as bundle, bundle.extractfile(source['tei_member']) as stream:
        root = ET.parse(stream).getroot()
    body, = nodes(root, 'text/body')
    entries = nodes(body, 'entry')
    require(all(number <= len(entries) for number in targets), 'Missing source entry')
    for ordinal, wanted in sorted(targets.items()):
        entry = entries[ordinal - 1]
        entry_locator = f'{prefix}{ordinal}'
        senses = list(entry.iter(TEI + 'sense'))
        ids = {sense: f'{entry_locator}:{i}' for i, sense in enumerate(senses, 1)}
        parents = {child: sense for sense in senses for child in nodes(sense, 'sense')}
        headwords = values(orth for form in nodes(entry, 'form') if form.get('type') in (None, 'lemma')
                           for orth in nodes(form, 'orth'))
        for row, number in wanted:
            require(number <= len(senses), f'Missing source sense: {row["sense_id"]}')
            sense = senses[number - 1]
            headword_key = entry_locator + '/headword/' + quote(row['spelling'], safe='')
            require(row['spelling'] in headwords and row['entry_id'] == persistent_id('entry', headword_key, snapshot)
                    and row['sense_id'] == persistent_id('sense', headword_key + '/sense/' + ids[sense], snapshot),
                    f'Stable identity mismatch: {row["sense_id"]}')
            parent = parents.get(sense)
            quotes = [q for cit in nodes(sense, 'cit') if cit.get('type') == 'trans'
                      and cit.get(XML_LANG) == 'ru' for q in nodes(cit, 'quote')]
            translations = [value for value in values(quotes) if usable(value)]
            pos = values(nodes(sense, 'gramGrp/pos')) or values(nodes(entry, 'gramGrp/pos'))
            child_defs = ' | '.join(ids[child] + ' · ' + ' | '.join(defs)
                                    for child in nodes(sense, 'sense') if (defs := values(nodes(child, 'def'))))
            require(' | '.join(translations) == row['translations'] and ', '.join(pos) == row['pos']
                    and ids.get(parent, '') == row['original_parent']
                    and ' | '.join(values(nodes(sense, 'def'))) == row['direct_definitions_unreviewed']
                    and child_defs == row['child_definitions_unreviewed'],
                    f'TEI context differs from pinned review: {row["sense_id"]}')
            context = {'target': own_context(sense, ids[sense]),
                       'parent': own_context(parent, ids[parent]) if parent is not None else None,
                       'children': [own_context(child, ids[child]) for child in nodes(sense, 'sense')],
                       'entry_examples': examples(entry)}
            yield row['sense_id'], context, entry


def encode(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(',', ':'))


def emit(data, output):
    review = data / 'review'
    work = review / 'stage2-final-acceptance-20261212-verified'
    shortlist, p0, dispositions, audit = (json.loads(pinned(work / name)) for name in
        ('single-child-review.json', 'p0-source-check.json', 'priority-dispositions.json', 'audit.json'))
    conflicts = read_csv(discover(review, 'Expansion_final', 'review-differences.csv'))
    history = unique(read_csv(discover(review, 'Expansion_final', 'combined-2523-unique-review-register.csv')))
    flags = defaultdict(list)
    for item in read_csv(discover(review, 'Full_Audit', 'high-risk-events.csv')):
        flags[item['sense_id']].append({name: item[name] for name in
                                      ('flag', 'level', 'evidence', 'suggestion_not_applied')})
    shortlist_by_id, p0_by_id, conflicts_by_id = map(unique, (shortlist, p0, conflicts))
    require(Counter(row['language'] for row in shortlist) == COUNTS and len(p0) == 30
            and len(conflicts) == 20 and set(flags) == p0_by_id.keys(), 'Review scope differs')
    classified = unique(dispositions)
    for sid, row in shortlist_by_id.items():
        require(dict(row, disposition='single-child-context-for-human-review') == classified[sid],
                f'Shortlist decision differs: {sid}')
    all_rows = {**shortlist_by_id, **p0_by_id, **conflicts_by_id}
    evidence = {}
    staging = review / 'stage2-tei-staging-20261202-final'
    archives = data / 'interim/stage2-r01-freedict'
    for lang in COUNTS:
        source = audit['source'][lang]['source']
        license_bytes = source_evidence(staging, archives, source)
        (output / f'{lang}-COPYING.txt').write_bytes(license_bytes)
        selected = [row for row in all_rows.values() if row['language'] == lang]
        for sid, context, entry in source_rows(archives / source['archive'], source, selected,
                                               audit['source'][lang]['archive_sha256']):
            row = all_rows[sid]
            prior = history.get(sid, {})
            observations = {key: prior.get(key, '') for key in
                            ('expansion_status', 'expansion_proposal', 'expansion_notes', 'random_status',
                             'random_proposal', 'random_notes', 'requires_reconciliation')}
            reasons = []
            if sid in shortlist_by_id:
                reasons.append('single-child-context-for-human-review')
            if sid in p0_by_id:
                reasons.append('P0-exact-source-anomaly')
                context['p0_source_entry_tei'] = xml(entry)
            if sid in conflicts_by_id:
                require(observations['requires_reconciliation'] == 'true', f'Missing conflict history: {sid}')
                reasons.append('reconcile-conflicting-editorial-observations')
            evidence[sid] = dict(language=lang, spelling=row['spelling'], entry_id=row['entry_id'], sense_id=sid,
                                 pos=row['pos'], original_russian_translation=row['translations'],
                                 source_locator=row['original_sense'], parent_locator=row['original_parent'],
                                 source_url=source['release_url'], license=row['license'],
                                 attribution=source['title'] + source['credits'] + source['source_description'],
                                 previous_editorial_observations=observations, technical_anomalies=flags.get(sid, []),
                                 inclusion_reason=reasons, source_context=context,
                                 **dict.fromkeys(REVIEW_FIELDS, ''))
    require(evidence.keys() == all_rows.keys(), 'Missing evidence')
    tables = {f'{lang}-review.csv': [r for r in shortlist if r['language'] == lang] for lang in COUNTS}
    tables.update({'p0-review.csv': p0, 'editorial-conflicts.csv': conflicts})
    for name, rows in tables.items():
        with (output / name).open('w', encoding='utf-8-sig', newline='') as stream:
            writer = csv.DictWriter(stream, fieldnames=CSV_FIELDS, lineterminator='\n')
            writer.writeheader()
            for row in sorted(rows, key=lambda r: (r['language'], int(r['rank']), r['sense_id'])):
                full = evidence[row['sense_id']]
                context = full['source_context']
                rendered = {name: full[name] for name in CSV_FIELDS if name in full}
                rendered.update(parent_sense_context=context['parent'],
                                direct_definitions=context['target']['definitions'],
                                child_sense_definitions=[{'locator': c['locator'], 'definitions': c['definitions']}
                                                         for c in context['children'] if c['definitions']],
                                source_examples={k: v for k, v in [
                                    ('target', context['target']['examples']), ('entry', context['entry_examples']),
                                    ('parent', context['parent']['examples'] if context['parent'] else []),
                                    *((c['locator'], c['examples']) for c in context['children'])] if v})
                writer.writerow({key: value if isinstance(value, str) else encode(value) if value else ''
                                 for key, value in rendered.items()})
    with (output / 'source-context.jsonl').open('w', encoding='utf-8', newline='\n') as stream:
        for sid in sorted(evidence):
            stream.write(encode(evidence[sid]) + '\n')
    manifest = dict(status='editorial-review-only', apk_allowed=False, prior_admission_unchanged=True,
                    table_rows={name: len(rows) for name, rows in tables.items()}, unique_senses=len(evidence),
                    input_sha256=PINS, baseline=audit['baseline'],
                    sources={lang: audit['source'][lang]['source'] | {
                        'archive_sha256': audit['source'][lang]['archive_sha256'],
                        'packaged_license_file': f'{lang}-COPYING.txt'} for lang in COUNTS})
    (output / 'review-manifest.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + '\n',
                                               encoding='utf-8', newline='\n')
    (output / 'README_RU.md').write_text(README, encoding='utf-8', newline='\n')
    sums = ''.join(f'{hashlib.sha256(file.read_bytes()).hexdigest()}  {file.name}\n' for file in sorted(output.iterdir()))
    (output / 'SHA256SUMS.txt').write_text(sums, encoding='ascii', newline='\n')
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--data', type=Path, default=Path('research/data'))
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--zip', type=Path, required=True)
    args = parser.parse_args()
    require(not args.output.exists() and not args.zip.exists() and
            not args.zip.resolve().is_relative_to(args.output.resolve()), 'Choose separate new output paths')
    with TemporaryDirectory(dir=args.output.parent) as temp:
        package = Path(temp) / 'package'
        package.mkdir()
        manifest = emit(args.data, package)
        packed = Path(temp) / 'handoff.zip'
        with ZipFile(packed, 'w', compression=ZIP_DEFLATED, compresslevel=9) as archive:
            for path in sorted(package.iterdir()):
                item = ZipInfo(path.name, date_time=(1980, 1, 1, 0, 0, 0))
                item.create_system = 3
                item.external_attr = 0o100644 << 16
                archive.writestr(item, path.read_bytes(), compress_type=ZIP_DEFLATED, compresslevel=9)
        with ZipFile(packed) as archive:
            require(archive.testzip() is None, 'ZIP integrity check failed')
        with args.zip.open('xb') as archive, packed.open('rb') as original:
            shutil.copyfileobj(original, archive)
        package.rename(args.output)
    print(encode({'archive': str(args.zip.resolve()), 'bytes': args.zip.stat().st_size,
                  'sha256': hashlib.sha256(args.zip.read_bytes()).hexdigest(),
                  'table_rows': manifest['table_rows'], 'unique_senses': manifest['unique_senses']}))


if __name__ == '__main__':
    main()
