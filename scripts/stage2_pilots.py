"""Package or check research-only review batches. Never create an admission proposal."""
import argparse
import json
from pathlib import Path
import stage2_coverage as c
import stage2_evidence as e

DEST = {'multi':c.ROOT/'stage2-multitranslation-pilot-01','attested':c.ROOT/'stage2-source-attested-pilot-01'}
DECISIONS = ('retain_all','subset','technical','semantic','separate','context','exclude')
SCHEMA = dict(version=1,format='JSONL',fields=['sense_id','decision','notes','quotes'],decision=DECISIONS,
              quotes={'<exact key from elements_json>':dict(action=['keep','question','correct'],
                      replacement='string',evidence='string')},admission=False)
README = """# LexiFlow · внешняя исследовательская проверка
Отдельный JSONL UTF-8 по decision-schema.json, одна строка на sense_id. Исходные файлы не менять.
В notes обоснуйте решение с точным locator. В quotes перечислите ВСЕ ключи из elements_json.
Ключ указывает на целевой sense, номер цитаты перевода и номер quote, с единицы в порядке TEI.
Для каждого ключа обязательны action (keep, question, correct), replacement и evidence.
Для keep оставьте обе строки пустыми. Для question поясните сомнение в evidence, replacement пуст.
Для correct нужны предлагаемый текст и доказательство. Новую формулировку проверяют отдельно.
retain_all = все keep. subset = часть keep, остальные question. technical = только графика без смены
смысла. semantic = смысловая правка. В обоих случаях минимум один correct, остальные keep.
separate = подозрение на смешение значений, context = недостаточно данных, exclude = исключить.
Для последних трёх используйте question с объяснением по всем вариантам.
Различайте синонимы, видовую пару, грамматические формы, разные значения и область употребления.
Проверяйте исходную статью и POS. Порядок вариантов и разделитель не доказывают смысловое тождество.
Дочерний узел не определяет автоматически родителя. Не добавляйте вымышленных определений.
reverse_refs_json указывает лишь на буквальное обратное совпадение в зависимом снимке WikDict.
Рекомендации не дают разрешения на импорт. Сохраните авторство и CC BY-SA 3.0 из manifest и COPYING.
"""


def validate(source, record):
    require = c.require
    require(set(record)==set(SCHEMA['fields']) and record['sense_id']==source['sense_id']
            and record['decision'] in DECISIONS and isinstance(record['notes'],str) and record['notes'].strip(),
            'Invalid pilot decision')
    refs = e.elements(source['source_context']['target'])
    decisions = record['quotes']
    require(isinstance(decisions,dict) and refs and refs.keys()==decisions.keys()
            and refs==json.loads(source['elements_json']), 'All exact translation boundaries required')
    actions = set()
    for ref,original in refs.items():
        item = decisions[ref]
        require(isinstance(item,dict) and set(item)=={'action','replacement','evidence'}
                and all(isinstance(v,str) for v in item.values()),'Invalid element fields')
        action,after = item['action'],item['replacement']
        actions.add(action)
        require(action in ('keep','question','correct') and (action=='keep' or item['evidence'].strip())
                and (after.strip() and after!=original if action=='correct' else after==''),
                'Missing evidence or changed translation')
        if record['decision']=='technical' and action=='correct':
            require(c.V['technical'](original,after,'') and ' | ' not in after,'Unsupported technical change')
    decision = record['decision']
    allowed = {'retain_all':({'keep'},),'subset':({'keep','question'},),
               'technical':({'correct'},{'keep','correct'}),'semantic':({'correct'},{'keep','correct'})}
    require(actions in allowed.get(decision,({'question'},)), 'Inconsistent element decisions')
    replacements = [decisions[k]['replacement'] or v for k,v in refs.items()]
    if decision=='technical':
        require(len(set(replacements))==len(refs),'Technical change collapses distinct elements')
    return decision


def review(args):
    master,canonical = c.sealed(args.folder,args.sha256)
    c.require(master['category'] in DEST and master['baseline']['manifest.json']==c.B['FIRST'],
              'Wrong pilot or baseline')
    rows = {k:v for k,v in canonical.items() if v['language']==args.language}
    returned = c.B['load_rows'](args.decisions,args.decisions_sha256)
    selected = c.B['select_return'](rows,returned,args.partial)
    results = {sid:validate(row,returned[sid]) for sid,row in selected.items()}
    args.output.mkdir()
    c.write(args.output/'triage.json',dict(status='research-only',apk_allowed=False,
            master_sha256=args.sha256,decisions_sha256=args.decisions_sha256,
            recommendations=results,pending=sorted(rows.keys()-results.keys())))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode',choices=('multi','attested','review','summary'))
    parser.add_argument('--folder',type=Path)
    parser.add_argument('--sha256')
    parser.add_argument('--decisions',type=Path)
    parser.add_argument('--decisions-sha256')
    parser.add_argument('--partial',action='store_true')
    parser.add_argument('--language',choices=c.LANG)
    parser.add_argument('--output',type=Path)
    parser.add_argument('--update-inventory',type=Path)
    args = parser.parse_args()
    if args.mode=='review':
        return review(args)
    stats,coverage,pilots,(audit,groups,ids,master) = e.analyze()
    if args.mode=='summary':
        for name,folder in DEST.items():
            meta,rows = c.sealed(folder,c.AD['checksum'](folder/'master-manifest.json'))
            c.require(meta['category']==name and rows==pilots[name],'Pilot mismatch')
        if args.update_inventory:
            return c.update_inventory(args.update_inventory,args.output,audit,groups,ids,master)
        c.inventory(args.output,audit,groups,ids,master['sources'])
        c.write(args.output/'statistics.json',dict(coverage=coverage,evidence=stats))
        return
    title = ('Несколько переводов. Один дочерний контекст.' if args.mode=='multi'
             else 'Источник без однозначного определения. Перевод требует смысловой проверки.')
    c.package(DEST[args.mode],dict(master,parent_sha256=c.AD['checksum'](e.CACHE/'fingerprints.json')),
              pilots[args.mode],args.mode,README+'\n'+title+'\n',SCHEMA)


if __name__ == '__main__':
    main()
