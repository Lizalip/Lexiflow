"""Second-pass editorial review. This tool cannot issue owner approval."""
import argparse
import csv
import json
from pathlib import Path
import runpy

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'research/prototypes/sqlite_poc'
PREPARE = runpy.run_path(str(ROOT / 'scripts/prepare-final-editorial.py'))
digest = PREPARE['digest']
V1_PIN = '2422506751d11d125654eb7b547dec8080397fac25721cf4637d722b7301815d'
VERSION = 'stage2-editorial-admission-v3'
ASSIST_SOURCE = '60abf7793290a125a7ee6653bd0de87c2b43df5ce1a9043f1e4162b1a3513b8d'
RECOMMEND = 'recommend-internal-demo'
INSUFFICIENT = 'insufficient-evidence'
CORRECTION = 'requires-correction'

CORRECTIONS = {
    ('de', 'Mitarbeiter'): (
        'In diesem Beispielsinn: eine mitarbeitende Person, die einer Leitung unterstellt ist.',
        {'text': 'Die Leiterin bat einen ihrer Mitarbeiter, den Bericht zu prüfen.',
         'russian': 'Руководительница попросила одного из своих подчинённых проверить отчёт.'},
        'Mitarbeiter само по себе означает сотрудника. Оба примера явно задают подчинённость, '
        'поскольку допущен перевод «подчиненный».'),
    ('fr', 'anonyme'): (
        'Dont le nom n’est pas connu ou n’est pas indiqué.',
        {'text': 'Un auteur anonyme a publié ce poème.',
         'russian': 'Безымянный автор опубликовал это стихотворение.'},
        'Выбран контекст безымянного автора, а не неуказанного жертвователя.'),
    ('es', 'ahí'): (
        'Indica un lugar señalado, próximo a quien escucha o mencionado antes.',
        None, 'Конкретный контекст рядом с собеседником. Противопоставление aquí/ahí/allí зависит от региона.'),
    ('de', 'über'): (
        'In der hier belegten lokalen Bedeutung: höher als etwas, ohne es zu berühren.',
        None, 'Только пространственное «над». В примере позиция, поэтому Dativ.'),
    ('fr', 'tout'): (
        'Dans ce sens adverbial, marque la totalité ou l’entièreté.',
        None, 'Подтверждается наречное чтение «целиком/сплошь», без артиклевой функции.'),
    ('fr', 'être'): (
        'Se trouver dans un lieu.',
        None, 'Использована локативная ветвь из пакета помощи. Оба примера соответствуют «находиться».'),
    ('it', 'perché'): (
        'Come congiunzione, introduce il motivo di ciò che si afferma.',
        None, 'Только причинный союз. Вопросительное perché не добавлено.'),
}
NOTES = {
    ('de','begleiten'): 'Два допущенных употребления: сопровождать человека и аккомпанировать певцу.',
    ('de','entlang'): 'Оба примера с постпозицией, соответствующей принятому POS.',
    ('de','selbstständig'): 'Оба примера о работе на себя, без переноса на «самостоятельный».',
    ('de','können'): 'Принято «мочь». Примеры показывают возможность прийти и способность плавать.',
    ('es','mañana'): 'Оба примера наречные: «завтра». Утреннее значение исключено.',
    ('es','qué'): 'В обоих примерах вопросительное местоимение употреблено самостоятельно.',
    ('es','día'): 'Первый пример о длительности, второй о повторяемости по дням.',
    ('es','política'): 'В обоих примерах сфера публичной жизни, а не стратегия организации.',
    ('fr','État'): 'Примеры относятся к государству, одобренный перевод «штат» не расширен.',
    ('it','già'): 'Оба примера о событии или состоянии, наступившем ранее.',
    ('it','società'): 'Принято «общество». Деловое значение «компания» оставлено вне подборки.',
    ('it','membro'): 'Оба примера говорят о членстве. Анатомическое значение исключено.',
    ('it','qualità'): 'Примеры показывают свойство материала, а не степень качества.',
    ('en','website'): 'Новые примеры относятся к сайту целиком. Исходная техническая разметка в одном переводе сохранена.',
    ('en','please'): 'Оба примера с формулой вежливости, а не с глаголом.',
    ('en','bread'): 'Общие грамматические свойства, существующие примеры и формы сохранены.',
    ('en','read'): 'Формы привязаны к глагольному значению. Произношение прошедшего времени не добавлено.',
}
GRAMMAR_PENDING = {('de','über'),('fr','standard'),('fr','tout')}


def psv(name):
    with (SOURCE / name).open(encoding='utf-8', newline='') as stream:
        rows = list(csv.DictReader(stream, delimiter='|'))
    indexed = {(row['language'], row['spelling']): row for row in rows}
    if len(indexed) != len(rows):
        raise ValueError(f'Duplicate draft key: {name}')
    return indexed


def read(path):
    return json.loads(path.read_text(encoding='utf-8'))


def write(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, sort_keys=True, indent=2)+'\n',
                    encoding='utf-8', newline='\n')


def make(v1, package, output, markdown):
    if digest(v1/'manifest.json') != V1_PIN:
        raise ValueError('Unexpected v1 manifest')
    old = read(v1/'manifest.json')
    if digest(v1/'inventory.json') != old['inventory_sha256']:
        raise ValueError('Unexpected v1 inventory')
    output.mkdir(parents=True, exist_ok=True)
    PREPARE['CATALOG']['verify'](package, inventory=output/'inventory.json')
    rows = read(output/'inventory.json')
    if rows != read(v1/'inventory.json') or len(rows) != 96:
        raise ValueError('P3D1 reference inventory changed')
    examples = psv('editorial_admission_examples.psv')
    grammar = psv('editorial_admission_grammar.psv')
    previous = {}
    source_licenses = {}
    for language, info in old['languages'].items():
        file = v1/f'{language}-candidate.json'
        license_file = v1/f'{language}-COPYING.txt'
        if digest(file) != info['candidate_sha256'] or digest(license_file) != info['copying_sha256']:
            raise ValueError(f'Unexpected v1 file for {language}')
        (output/license_file.name).write_bytes(license_file.read_bytes())
        source_licenses[language] = dict(file=license_file.name,sha256=info['copying_sha256'],
                                         source=info['source'],archive_sha256=info['source_archive_sha256'])
        for item in read(file):
            previous[item['sense_id']] = item
    records = []
    for row in sorted(rows,key=lambda r: (r['language'],r['spelling'].casefold())):
        key = (row['language'],row['spelling'])
        old_row = previous.pop(row['sense_id'],None)
        proposed = []
        note = NOTES.get(key,'Использованы значения, допускаемые приведённым переводом и частью речи.')
        if old_row is not None:
            if any(row[k]!=old_row[k] for k in ('entry_id','pos','spelling','translations')):
                raise ValueError(f'Mismatched v1 reference: {key}')
            editorial = old_row['editorial']
            definition = editorial['definition']
            pairs = list(editorial['examples'])
            if key in CORRECTIONS:
                definition, replacement, note = CORRECTIONS[key]
                if replacement:
                    pairs[0] = replacement
            proposed.append(field('definition', definition, RECOMMEND))
            pronunciation = old_row['source_hints']
            seen = set()
            for form in pronunciation['pronunciation_forms']:
                for ipa in form['pron_unreviewed']:
                    if ipa in seen: continue
                    seen.add(ipa)
                    proposed.append(field(f'ipa:{len(seen)}',ipa,INSUFFICIENT,
                        origin='freedict-tei', evidence=dict(source_entry=pronunciation['source_entry'],
                        source_sense=pronunciation['source_sense'], orth=form['orth'], source_credit=next(iter(
                            row['attribution'])))))
        else:
            if row['language'] != 'en':
                raise ValueError(f'Missing v1 reference: {key}')
            pairs = []
        additions = examples.pop(key,None)
        if additions:
            pairs.append(dict(text=additions['example'],russian=additions['russian']))
            if additions['example2']:
                pairs.append(dict(text=additions['example2'],russian=additions['russian2']))
        accepted_examples = len(row['examples']) + len(row['extensions'].get('entry_usage_examples',[]))
        if accepted_examples + len(pairs) < 2:
            raise ValueError(f'Fewer than two examples: {key}')
        proposed.extend(field(f'example:{i}',pair,RECOMMEND) for i,pair in enumerate(pairs,1))
        if key in grammar:
            proposed.append(field('grammar',grammar.pop(key)['grammar'],
                                  CORRECTION if key in GRAMMAR_PENDING else RECOMMEND))
        records.append(dict(language=row['language'],entry_id=row['entry_id'],sense_id=row['sense_id'],
            spelling=row['spelling'],pos=row['pos'],translations=row['translations'],
            accepted_attribution=row['attribution'],accepted_examples=accepted_examples,fields=proposed,review_note=note))
    if previous or examples or grammar:
        raise ValueError('Orphan editorial input')
    write(output/'review.json',records)
    manifest = dict(version=VERSION,usage='review-only',apk_allowed=False,assistance_draft_sha256=ASSIST_SOURCE,
                    baseline_sha256=PREPARE['CATALOG']['PIN'],original_review_sha256=V1_PIN,
                    review_sha256=digest(output/'review.json'),inventory_sha256=digest(output/'inventory.json'),
                    reviewer='LexiFlow editorial pass · AI-assisted · not independent',
                    original_credit='LexiFlow editorial draft · AI-assisted',source_licenses=source_licenses)
    write(output/'manifest.json',manifest)
    with (output/'field-review.tsv').open('w',encoding='utf-8-sig',newline='') as stream:
        writer = csv.writer(stream,delimiter='\t')
        writer.writerow(('language','spelling','entry_id','sense_id','field','recommendation','owner_decision'))
        for row in records:
            for item in row['fields']:
                writer.writerow((row['language'],row['spelling'],row['entry_id'],row['sense_id'],
                                 item['id'],item['recommendation'],'pending'))
    if markdown:
        render(markdown,records,digest(output/'manifest.json'))
    print(digest(output/'manifest.json'))


def field(key,value,recommendation,origin='lexiflow-original-ai-assisted',**extra):
    return dict(id=key,value=value,origin=origin,recommendation=recommendation,**extra)


def render(path,records,pin):
    lines = ['# LexiFlow Stage 2 · сводный лист редакторского допуска','',
        'Второй редакторский проход с помощью ИИ по 96 точным значениям принятого P3D1. '
        'Независимая экспертиза и решение владельца остаются открытыми.','',
        f'SHA-256 manifest кандидата: `{pin}`.','',
        'Примеры и определения с отметкой «рекомендуется» — оригинальные редакторские тексты LexiFlow, '
        'подготовленные с помощью ИИ. Рекомендованная грамматика представлена как заметки об употреблении. '
        'Три грамматические заметки ждут дополнительной сверки. IPA взята из FreeDict+WikDict/DBnary, CC BY-SA 3.0, '
        'с точными локаторами в JSON. Вариант и соответствие формы ждут сверки.','',
        'Формулировка для владельца: «Утверждаю для внутреннего показа поля с рекомендацией '
        f'`recommend-internal-demo` из manifest `{pin}`, подтверждаю права проекта на '
        'оригинальные материалы для этого использования». Если допуск частичный, укажите ID значений и полей.','']
    language = None
    for row in records:
        if language != row['language']:
            language = row['language']
            lines.extend([f'## {language.upper()}',''])
        lines += [f"### {row['spelling']} · {row['pos']}",'',
                  f"Статья `{row['entry_id']}`, значение `{row['sense_id']}`.",
                  f"Принятые переводы — {', '.join(row['translations'])}. "
                  f"Принятых примеров — {row['accepted_examples']}. {row['review_note']}",'']
        for item in row['fields']:
            value = item['value']
            label = {'definition':'Определение','grammar':'Грамматика','ipa':'IPA','example':'Пример'}[item['id'].split(':')[0]]
            recommendation = {RECOMMEND:'рекомендуется',INSUFFICIENT:'не хватает подтверждения',
                              CORRECTION:'требуется доработка'}[item['recommendation']]
            if isinstance(value,dict):
                value = value['text']+' — '+value['russian']
            lines.append(f'- {label} ({recommendation}) — {value}')
        lines.append('')
    path.write_text('\n'.join(lines).rstrip()+'\n',encoding='utf-8',newline='\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('v1','package','output'):
        parser.add_argument(name,type=Path)
    parser.add_argument('--markdown',type=Path)
    args = parser.parse_args()
    make(args.v1,args.package,args.output,args.markdown)
