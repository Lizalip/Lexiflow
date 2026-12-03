"""Reconcile the 28 additional collection senses without authorizing them."""

import argparse
import json
from pathlib import Path
import runpy


ROOT = Path(__file__).resolve().parents[1]
CORE = runpy.run_path(str(ROOT / 'scripts/review-stage2-editorial.py'))
CATALOG = CORE['PREPARE']['CATALOG']
digest, read, write, field = (CORE[name] for name in ('digest','read','write','field'))
V1_PIN = 'bf7911e4ffab559b283c3d0a34d50d70e2a14128263f21a4f7167948c4042302'
VERSION = 'stage2-collection-extension-v2'
SCOPE = '28-added-collection-senses'
FOCUS = {
    'computer':'Устройство, а не профессия.',
    'email':'Исчисляемое сообщение. Употребление как название системы не иллюстрируется.',
    'goodbye':'Обе реплики употребляют формулу прощания как междометие.',
    'lesson':'Занятие и учебный материал. Переносное «урок жизни» исключён.',
    'manager':'Руководитель. Программный менеджер исключён.',
    'map':'Карта местности. Оба примера используют её для поиска места.',
    'market':'Торговое место с продавцами. Экономическое значение исключено.',
    'milk':'Молоко как напиток или ингредиент.',
    'office':'Помещение или место работы. Справки уровня статьи включают должность и обряд, поэтому дано определение точного значения.',
    'rice':'Рис как крупа или приготовленный гарнир.',
    'road':'Дорога как маршрут между местами.',
    'sorry':'Прилагательное со значением сожаления, а не самостоятельное извинение.',
    'station':'Пассажирская остановка или вокзал. Радиостанция исключена.',
    'student':'Оба примера про учащегося в вузе.',
    'study':'Оба примера употребляют глагол без прямого дополнения. Принято «учиться».',
    'tea':'Чай как напиток, без значения приёма пищи.',
    'teacher':'Преподаватель в классе и преподаватель языка.',
    'thank':'Оба примера показывают благодарность человеку и причину благодарности.',
    'train':'Железнодорожный состав. В справках уровня статьи встречаются шлейф и вереница, поэтому дано определение транспортного значения.',
    'water':'Обычная питьевая вода. Форма множественного числа исключена.',
    'Schau':'Выставка. Значение развлекательного шоу не добавлено.',
    'Vermögen':'Имущество и состояние. Значение способности исключено.',
    'wundern':'Переходное «удивлять кого-то». Возвратная форма соответствует другому смыслу. [IDS grammis](https://grammis.ids-mannheim.de/verbs/view/401244)',
    'reconciliación':'Примирение сторон после разногласий.',
    'señor':'Вежливое обращение перед фамилией. Перевод сохраняет «господин».',
    'on-dit':'Слух. Форма существительного во множественном числе сохраняется. [Académie française](https://www.dictionnaire-academie.fr/article/A9O0450)',
    'ricorso':'Юридическая апелляция. Переносное «прибегнуть к чему-либо» исключено.',
    'umorismo':'Юмор и чувство юмора в обычном употреблении.',
}
EXAMPLE_FIXES = {
    ('goodbye',2):('Goodbye, Emma! Have a safe trip.','До свидания, Эмма! Счастливого пути!'),
    ('student',2):('The university student took notes during the lecture.',
                   'Студент делал записи во время лекции.'),
    ('study',1):('She studies at a university in Madrid.','Она учится в университете в Мадриде.'),
    ('study',2):('He studies at a teacher training college.','Он учится в педагогическом колледже.'),
    ('señor',1):('Señor García, su mesa está lista.','Господин Гарсия, ваш столик готов.'),
}
DEFINITIONS = {
    'office':'A room or building where administrative or professional work is done.',
    'train':'A railway vehicle made up of connected cars that carry passengers or goods.',
}


def build(previous, pair, output, markdown=None):
    if digest(previous/'manifest.json') != V1_PIN:
        raise ValueError('Unexpected extension v1 manifest')
    manifest = read(previous/'manifest.json')
    for name in ('inventory','review'):
        if digest(previous/f'{name}.json') != manifest[f'{name}_sha256']:
            raise ValueError(f'Changed v1 {name}')
    original = CATALOG['verify'](pair)
    extra = {sense: ref for sense, ref in CATALOG['verify_catalog'](pair).items() if sense not in original}
    old_rows = read(previous/'review.json')
    refs = {row['sense_id']:(row['language'],row['entry_id']) for row in old_rows}
    if refs != extra or len(refs) != 28 or len(old_rows) != len(refs):
        raise ValueError('Changed additional collection scope')
    if set(FOCUS) != {row['spelling'] for row in old_rows}:
        raise ValueError('Every additional sense must have a review note')
    records = []
    for old in sorted(old_rows,key=lambda row:(row['language'],row['spelling'].casefold())):
        spelling = old['spelling']
        row = {key:old[key] for key in ('entry_id','sense_id','language','spelling','pos',
                                      'translations','accepted_attribution')}
        row['review_note'] = FOCUS[spelling]
        fields = []
        definition = DEFINITIONS.get(spelling,old['draft_definition'])
        if definition:
            fields.append(field('definition',definition,CORE['RECOMMEND']))
        for index,example in enumerate(old['draft_examples'],1):
            replacement = EXAMPLE_FIXES.get((spelling,index))
            if replacement:
                example = dict(text=replacement[0],russian=replacement[1])
            fields.append(field(f'example:{index}',example,CORE['RECOMMEND']))
        fields.append(field('grammar',old['draft_usage'],CORE['RECOMMEND']))
        records.append(dict(row,fields=fields))
    output.mkdir(parents=True,exist_ok=False)
    (output/'inventory.json').write_bytes((previous/'inventory.json').read_bytes())
    write(output/'review.json',records)
    write(output/'manifest.json',dict(version=VERSION,scope=SCOPE,usage='review-only',apk_allowed=False,
        baseline_sha256=CATALOG['PIN'],original_inventory_sha256=CATALOG['EDITORIAL_PIN'],
        previous_candidate_sha256=V1_PIN,inventory_sha256=digest(output/'inventory.json'),
        review_sha256=digest(output/'review.json'),original_credit='LexiFlow editorial draft · AI-assisted',
        source_licenses={}))
    fingerprint = digest(output/'manifest.json')
    print(fingerprint)
    if markdown:
        render(markdown,records,fingerprint)


def render(path, records, fingerprint):
    lines = ['# LexiFlow Stage 2 · 28 дополнительных значений', '',
        f'Manifest SHA-256 `{fingerprint}`.', '',
        'Редактура с помощью ИИ по принятым переводам и части речи. Все 94 поля ждут отдельного решения владельца. '
        'Рекомендуются 10 определений, 56 пар примеров и 28 заметок. Поля первой группы из 96 значений рассматриваются отдельно.',
        '', 'Для допуска укажите SHA-256, сферу внутреннего учебного показа и подтвердите права проекта на '
        'оригинальные материалы. При частичном допуске перечислите точные пары `sense_id` и `field_id`.',
        '', 'В v2 уточнены пять пар примеров, включая прощание, вузовский контекст, '
        'непереходное употребление study и обращение señor. Для office и train даны два определения точных значений.',
        '']
    for row in records:
        lines += [f"### {row['language'].upper()} · {row['spelling']} · {row['pos']}", '',
                  f"Значение `{row['sense_id']}`. Принятые переводы — {', '.join(row['translations'])}.",
                  '', row['review_note'], '']
        for item in row['fields']:
            value = item['value']
            if isinstance(value,dict):
                value = value['text']+' — '+value['russian']
            lines.append(f"- `{item['id']}` · {value}")
        lines.append('')
    path.write_text('\n'.join(lines).rstrip()+'\n',encoding='utf-8',newline='\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('previous','pair','output'):
        parser.add_argument(name,type=Path)
    parser.add_argument('--markdown',type=Path)
    args = parser.parse_args()
    build(args.previous,args.pair,args.output,args.markdown)
