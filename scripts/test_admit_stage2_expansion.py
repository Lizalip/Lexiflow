import copy
from contextlib import closing
import hashlib
import json
from pathlib import Path
import runpy
import sqlite3
from tempfile import TemporaryDirectory
import unittest
import stage2_pilots as pilots


ADMISSION = runpy.run_path(str(Path(__file__).with_name('admit-stage2-expansion.py')))
BATCH = runpy.run_path(str(Path(__file__).with_name('prepare-stage2-additive-batch.py')))


class AdditiveAdmissionTest(unittest.TestCase):
    def test_return_csv_must_match_source_and_decision_file(self):
        reconcile = runpy.run_path(str(Path(__file__).with_name('prepare-stage2-batch-b.py')))['reconcile']
        source = dict(sense_id='fixture',original_sense='source:1',translations='текст',source_context={})
        decision = dict(sense_id='fixture',reviewer_decision='needs_review',reviewer_notes='test',
                        proposed_correction='')
        row = dict(decision,original_sense='source:1',translations='текст')
        reconcile({'fixture':source},{'fixture':row},{'fixture':decision})
        for edit in (dict(translations='изменено'),dict(original_sense='source:2'),
                     dict(reviewer_decision='recommend_keep_contextual'),dict(reviewer_notes='different')):
            with self.assertRaises(ValueError):
                reconcile({'fixture':source},{'fixture':dict(row,**edit)},{'fixture':decision})
        with self.assertRaises(ValueError):
            reconcile({'fixture':source},{},{'fixture':decision})

    def test_return_fragments_disjoint(self):
        merge = BATCH['merge_returns']
        self.assertEqual({'a':1,'b':2},merge([{'a':1},{'b':2}]))
        for later in ({'a':1},{'a':2},{}):
            with self.assertRaises(ValueError):
                merge([{'a':1},later])

    def test_sequential_sqlite_rebase_preserves_prior_translations(self):
        from argparse import Namespace
        with TemporaryDirectory() as working:
            root = Path(working)
            path = root/'dictionary.sqlite'
            with closing(sqlite3.connect(path)) as db:
                for name in ADMISSION['CORE']+ADMISSION['PRESERVED']:
                    columns = 'id, sense_id, wording' if name=='translation' else 'id'
                    db.execute(f'CREATE TABLE {name}({columns})')
                db.executescript("INSERT INTO sense VALUES('initial'); INSERT INTO translation VALUES(1,'initial','a');")
                first = dict(decision='owner-approved',usage=ADMISSION['USAGE'],sense_ids=['initial'])
                manifest = dict(additive_admissions=[first],attributions={},policies=[],modifications=[],
                                database_sha256=ADMISSION['checksum'](path),schema_version=5,
                                editorial_admission=dict(decision='owner-approved'))
                (root/'manifest.json').write_text(json.dumps(manifest),encoding='utf-8')
                pins = {k:ADMISSION['checksum'](root/k) for k in ('manifest.json','dictionary.sqlite')}
                later = dict(manifest,additive_admissions=[first,dict(first,sense_ids=['de'],rollback=pins)])
                args = Namespace(baseline_sha256='later',export_baseline=root)
                for extra in ('',"INSERT INTO translation VALUES(3,'initial','new');","INSERT INTO sense VALUES('unknown');"):
                    with closing(sqlite3.connect(':memory:',uri=True)) as candidate:
                        db.backup(candidate)
                        candidate.executescript("INSERT INTO sense VALUES('de'); INSERT INTO translation VALUES(2,'de','b');"+extra)
                        def verify():
                            return BATCH['verify_baseline'](args,dict(baseline=pins),later,candidate)
                        if extra:
                            with self.assertRaises(ValueError):
                                verify()
                        else:
                            self.assertEqual(pins,verify())

    def test_pilot_preserves_citation_boundaries_and_subset(self):
        target = dict(locator='fixture:1',translations=[dict(language='ru',quotes=['а','б']),
                                                       dict(language='ru',quotes=['в'])])
        elements = pilots.e.elements(target)
        a,b,c = elements
        self.assertEqual('fixture:1/trans/2/quote/1',c)
        source = dict(sense_id='fixture',source_context=dict(target=target),elements_json=json.dumps(elements))
        keep = dict(action='keep',replacement='',evidence='')
        question = dict(action='question',replacement='',evidence='test')
        decision = dict(sense_id='fixture',decision='subset',notes='test',quotes={a:keep,b:question,c:keep})
        self.assertEqual('subset',pilots.validate(source,decision))
        for edit in (dict(decision='technical'),dict(decision='retain_all'),dict(quotes={a:keep,b:question}),
                     dict(translations='а'),dict(quotes={a:keep,b:dict(question,evidence=''),c:keep})):
            with self.assertRaises(ValueError):
                pilots.validate(source,dict(decision,**edit))
        corrected = dict(decision,decision='semantic',quotes={a:keep,b:dict(question,action='correct',
                         replacement='другой'),c:keep})
        self.assertEqual('semantic',pilots.validate(source,corrected))
        with self.assertRaises(ValueError):
            pilots.validate(source,dict(corrected,decision='technical'))

    def test_hold_and_conflicting_fields(self):
        with self.assertRaisesRegex(ValueError,'Duplicate JSONL field'):
            BATCH['REVIEW']['jsonl'](b'{"sense_id":"a","quotes":{"a":1,"a":2}}')
        row = dict(sense_id='a',translations='тест')
        decision = dict(sense_id='a',reviewer_decision='recommend_keep_contextual',
                        proposed_correction='',reviewer_notes='test')
        proposed,excluded = BATCH['separate']({'a':row},{'a':decision},{},set(),{'a'})
        self.assertFalse(proposed)
        self.assertEqual('historical-review-overlap',excluded[0]['reason'])

    def test_immutable_archive_manifest_and_inventory(self):
        from zipfile import ZipFile
        digest = BATCH['REVIEW']['digest']
        with TemporaryDirectory() as working:
            path = Path(working)/'test.zip'
            meta = dict(language='fr',sources={'fr':dict(license_sha256=digest(b'test'))},
                        baseline={'manifest.json':'a'*64,'dictionary.sqlite':'b'*64},
                        count=2,batch_manifest_sha256='0'*64,status='editorial-review-only',apk_allowed=False)
            files = {'manifest.json':json.dumps(meta).encode(),'COPYING.txt':b'test',
                     'fr-review.csv':b'sense_id,language\na,fr\n',
                     'source-context.jsonl':b'{"sense_id":"a","language":"fr"}'}
            with ZipFile(path,'w') as archive:
                for name,blob in files.items():
                    archive.writestr(name,blob)
                archive.writestr('SHA256SUMS.txt',''.join(f'{digest(b)}  {k}\n' for k,b in files.items()))
            pin = digest(path.read_bytes())
            for archive,manifest in [('0'*64,'0'*64),(pin,'0'*64),(pin,digest(files['manifest.json']))]:
                with self.assertRaises(ValueError):
                    BATCH['archive_input'](path,archive,manifest)

    def test_partial_is_explicit_and_never_extends_scope(self):
        select = BATCH['select_return']
        rows = {'de':1,'es':2}
        self.assertEqual({'de':1},select(rows,{'de':{}},True))
        for decisions,partial in (({},True),({'fr':{}},True),({'es':{}},False)):
            with self.assertRaises(ValueError):
                select(rows,decisions,partial)

    def test_independent_language_rebase(self):
        pins = {'manifest.json':'first','dictionary.sqlite':'base'}
        first = dict(decision='owner-approved',usage=ADMISSION['USAGE'],sense_ids=['old'])
        original = dict(additive_admissions=[first],attributions={'id':[1]},policies=[],modifications=[])
        de = dict(first,sense_ids=['de'],rollback=pins)
        current = dict(original,additive_admissions=[first,de])
        verify = BATCH['verify_lineage']
        verify(original,current,pins)
        for change in (dict(attributions={}),dict(additive_admissions=[de]),
                       dict(additive_admissions=[first,dict(de,sense_ids=['old'])]),
                       dict(additive_admissions=[first,dict(de,rollback={})])):
            with self.assertRaises(ValueError):
                verify(original,dict(current,**change),pins)
        with closing(sqlite3.connect(':memory:')) as db:
            db.executescript('CREATE TABLE entry(id,language,spelling); INSERT INTO entry VALUES(1,"de","A");')
            es = dict(language='es',entry_id=2,spelling='A',proposed_translation='а',category='source')
            self.assertEqual(1,BATCH['proposed_counts']([es],db)['es']['new_spellings'])
            db.execute('INSERT INTO entry VALUES(2,"es","A")')
            self.assertEqual(0,BATCH['proposed_counts']([es],db)['es']['new_spellings'])

    def test_invalid_return_or_multi_subset_never_approved(self):
        row = dict(sense_id='a',translations='он | она',original_sense='x')
        d = dict(sense_id='a',reviewer_decision='recommend_revise',proposed_correction='он',reviewer_notes='test')
        self.assertFalse(BATCH['separate']({'a':row},{'a':d},{},set())[0])
        for change in (dict(original_sense='y'),dict(reviewer_decision='accept'),dict(reviewer_notes=''),
                       dict(proposed_correction=''),dict(unrecognized=None)):
            with self.assertRaises(ValueError):
                BATCH['separate']({'a':row},{'a':dict(d,**change)},{},set())

    def test_bad_fingerprint_and_conflicting_reviewer_rows(self):
        with TemporaryDirectory() as working:
            path = Path(working)/'return.jsonl'
            row = dict(sense_id='fixture',language='fr',spelling='exemple')
            raw = (json.dumps(row)+'\n').encode()
            path.write_bytes(raw)
            pin = hashlib.sha256(raw).hexdigest()
            self.assertEqual({'fixture':row},BATCH['load_rows'](path,pin))
            self.assertEqual(({'fixture'},{('fr','exemple')}),
                             ADMISSION['REVIEW']['pending_inventory']([f'{path}={pin}']))
            with self.assertRaisesRegex(ValueError,'Fingerprint'):
                BATCH['load_rows'](path,'0'*64)
            with self.assertRaisesRegex(ValueError,'fingerprint'):
                ADMISSION['REVIEW']['pending_inventory']([f'{path}={"0"*64}'])
            with self.assertRaisesRegex(ValueError,'Fingerprint'):
                ADMISSION['pinned'](path,'1'*64)
            raw += (json.dumps(dict(row,reviewer_decision='reject'))+'\n').encode()
            path.write_bytes(raw)
            with self.assertRaisesRegex(ValueError,'Duplicate JSONL'):
                BATCH['load_rows'](path,hashlib.sha256(raw).hexdigest())

    def test_preservation_rejects_an_edited_accepted_row(self):
        tables = ADMISSION['CORE'] + ADMISSION['PRESERVED']
        with TemporaryDirectory() as working:
            folder = Path(working)
            with closing(sqlite3.connect(folder/'dictionary.sqlite')) as baseline, baseline:
                for table in tables:
                    baseline.execute(f'CREATE TABLE {table}(id INTEGER PRIMARY KEY, literal TEXT)')
                baseline.execute("INSERT INTO entry VALUES (1,'accepted')")
            with closing(sqlite3.connect('file::memory:',uri=True)) as candidate:
                for table in tables:
                    candidate.execute(f'CREATE TABLE {table}(id INTEGER PRIMARY KEY, literal TEXT)')
                candidate.execute("INSERT INTO entry VALUES (1,'changed')")
                with self.assertRaisesRegex(ValueError,'Existing rows changed: entry'):
                    ADMISSION['verify_preservation'](candidate,folder)

    def test_return_preserves_scope_and_keeps_semantic_revisions_separate(self):
        separate = BATCH['separate']
        source = dict(sense_id='fixture',language='es',translations='перевод',
                      original_sense='fixture:1:1',original_parent='')
        policy = dict(title=[],credits=[],source_description=[])
        change = dict(sense_id='fixture',reviewer_decision='recommend_revise',
                      reviewer_notes='semantic change',proposed_correction='другое слово')
        proposed,excluded = separate({'fixture':source},{'fixture':change},{'es':policy},set())
        self.assertEqual([],proposed)
        self.assertEqual('semantic-revision',excluded[0]['reason'])
        _,excluded = separate({'fixture':source},{'fixture':change},{'es':policy},{'fixture'})
        self.assertEqual('existing-admission',excluded[0]['reason'])
        with self.assertRaisesRegex(ValueError,'Immutable'):
            separate({'fixture':source},{'fixture':dict(change,translations='подмена')},{'es':policy},set())
        with self.assertRaisesRegex(ValueError,'Immutable'):
            separate({'fixture':source},{'fixture':dict(change,entry_id='modified')},{'es':policy},set())
        with self.assertRaisesRegex(ValueError,'missing'):
            separate({'fixture':source},{},{'es':policy},set())

    def test_owner_approval_binds_batch_baseline_and_internal_use(self):
        approval = dict(owner='Test owner', decision='owner-approved', date='2026-12-12',
                        response='approved', usage='internal-research-apk', scope='all-proposed-senses',
                        proposal_sha256='a'*64, baseline_manifest_sha256='b'*64)
        validate = ADMISSION['approval_scope']
        validate(approval,'a'*64,'b'*64)
        with self.assertRaisesRegex(ValueError,'Owner approval'):
            validate({},'a'*64,'b'*64)
        for field in ('decision','usage','scope','proposal_sha256','baseline_manifest_sha256'):
            with self.subTest(field=field), self.assertRaises(ValueError):
                validate(dict(approval, **{field:'different'}),'a'*64,'b'*64)

    def test_technical_normalization_excludes_semantic_or_accent_changes(self):
        validate = ADMISSION['verify_decision']
        good = dict(sense_id='fixture', category='unambiguous-technical-correction',
                    reviewer_decision='recommend_revise', proposed_usage='internal-research-apk',
                    approval='pending-owner', already_in_v5=False, source_locator='fixture:1:1',
                    original_russian_translation='cло́во | сло́во',
                    proposed_translation='сло́во', proposed_correction='сло́во')
        validate(good)
        for modified in ('слово','фраза','сло́во | сло́во'):
            with self.subTest(modified=modified), self.assertRaises(ValueError):
                validate(dict(good,proposed_translation=modified,proposed_correction=modified))
        with self.assertRaises(ValueError):
            validate(dict(good,already_in_v5=True))

    def test_additive_insert_preserves_existing_rows_and_rolls_back_duplicates(self):
        with closing(sqlite3.connect(':memory:')) as db:
            db.executescript('''
                CREATE TABLE entry(id TEXT PRIMARY KEY,spelling TEXT,pos TEXT,search_key TEXT,
                                   attribution_id TEXT,language TEXT);
                CREATE TABLE sense(id TEXT PRIMARY KEY,entry_id TEXT,position INTEGER,attribution_id TEXT,
                                   pos TEXT,parent_sense_id TEXT);
                CREATE TABLE translation(id INTEGER PRIMARY KEY,sense_id TEXT,wording TEXT,search_key TEXT,
                                         attribution_id TEXT,origin_attribution_id TEXT,language TEXT);
                INSERT INTO entry VALUES ('known','Hof','n','hof','old-credit','de');
                INSERT INTO sense VALUES ('old-sense','known',1,'old-credit','n',NULL);
                INSERT INTO translation VALUES (42,'old-sense','двор','двор','old-credit','old-credit','ru');
            ''')
            policy = dict(snapshot='a'*64)
            manifest = dict(attributions={},policies=[policy],modifications=[])
            source = dict(entry_id='known',sense_id='new-sense',language='de',spelling='Hof',pos='n',
                          source_locator='fixture:1:2',parent_locator='',category='source-attested-unchanged',
                          proposed_translation='усадьба')
            proof = {'new-sense':(source,policy,'n')}
            with db:
                counts = ADMISSION['insert_rows'](db,manifest,proof)
            self.assertEqual({'de': dict(senses=1,new_entries=0,new_spellings=0,proposed_translations=1,technical=0)}, counts)
            self.assertEqual([(42,'old-sense','двор'),(43,'new-sense','усадьба')],
                             db.execute('SELECT id,sense_id,wording FROM translation ORDER BY id').fetchall())
            self.assertEqual([(1,), (2,)], db.execute('SELECT position FROM sense ORDER BY position').fetchall())
            with self.assertRaisesRegex(ValueError,'already admitted'), db:
                ADMISSION['insert_rows'](db,copy.deepcopy(manifest),proof)
            self.assertEqual(2,db.execute('SELECT count(*) FROM sense').fetchone()[0])


if __name__ == '__main__':
    unittest.main()
