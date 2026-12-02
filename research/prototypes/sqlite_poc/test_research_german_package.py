import json
import sqlite3
import unittest
from contextlib import closing
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

from release_package import DISTRIBUTION_BILINGUAL, RESEARCH_POLICY, checksum
from research_german_package import compile_german, run
from research_package import validate_research_pair


class GermanPackageTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.base = self.root/'baseline'
        self.base.mkdir()
        self.out = self.root/'candidate'
        self.meta = self.out/'manifest.json'
        self.db = self.out/'dictionary.sqlite'
        baseline = dict(schema_version=3, package_format=3, corpus_version='research-fixture',
                        distribution_policy=RESEARCH_POLICY, counts={'entry': 2, 'sense': 2, 'translation': 2,
                        'form': 0, 'example': 0, 'example_translation': 0, 'lexical_metadata': 0},
                        policies=[], modifications=[], attributions={}, sources=[])
        with closing(sqlite3.connect(self.base/'dictionary.sqlite')) as db, db:
            db.executescript(DISTRIBUTION_BILINGUAL)
            for entry, spelling, lang, translation, target in (
                    ('old-en', 'book', 'en', 'книга', 'ru'), ('old-ru', 'книга', 'ru', 'book', 'en')):
                db.execute("INSERT INTO entry VALUES (?,?,'n',?,'ref',?)",(entry,spelling,spelling,lang))
                db.execute("INSERT INTO sense VALUES (?,?,1,'ref')",('sense-'+entry,entry))
                db.execute("INSERT INTO translation VALUES (NULL,?,?,?,'ref','ref',?)",
                           ('sense-'+entry,translation,translation,target))
        source = dict(title=['Fixture'], credits=['Fixture'], source_description=[],
                      source_urls=[], release_url='https://example.invalid/de')
        self.records = [dict(id=f'entry-{i}', selected_spellings=[spelling], pos=[pos],
                             senses=[dict(id=f'sense-{i}', parent_id=None, translations=[translated], pos=[])])
                        for i, (spelling, pos, translated) in enumerate((
                            ('Schal', 'n', 'шарф'), ('schal', 'adj', 'пресный'), ('Schal', 'n', 'платок'),
                            ('Straße', 'n', 'улица'), ('Gebäude', 'n', 'зда́ние')))]
        self.frequencies = {row['selected_spellings'][0]: i for i, row in enumerate(self.records,1)}
        replacement = patch('research_german_package.load_inputs', return_value=(
            baseline, self.records, self.frequencies, source, source, b'Synthetic test license'))
        self.addCleanup(replacement.stop)
        replacement.start()
        self.baseline_hash = checksum(self.base/'dictionary.sqlite')
        run('build',self.base,self.root,self.root,self.out)

    def validate(self):
        return run('validate',self.base,self.root,self.root,self.out)

    def mutate_db(self, sql):
        with closing(sqlite3.connect(self.db)) as db, db:
            db.execute(sql)
        data = json.loads(self.meta.read_bytes())
        data['database_sha256'] = checksum(self.db)
        self.meta.write_text(json.dumps(data),encoding='utf-8')

    def test_valid_package_is_reproducible_and_keeps_case_homographs_and_directions(self):
        self.assertEqual(self.validate()['german_admission']['unique_spellings'],4)
        second = self.root/'second'
        run('build',self.base,self.root,self.root,second)
        for path in self.out.iterdir():
            self.assertEqual(checksum(path),checksum(second/path.name))
        self.assertEqual(self.baseline_hash,checksum(self.base/'dictionary.sqlite'))
        with closing(sqlite3.connect(self.db)) as db:
            self.assertEqual(db.execute("SELECT spelling FROM entry WHERE language='de' AND search_key='schal' "
                                        "ORDER BY spelling").fetchall(), [('Schal',),('Schal',),('schal',)])
            for query, answer in [('strasse','Straße'),('gebäude','Gebäude')]:
                self.assertEqual(db.execute("SELECT spelling FROM entry WHERE language='de' AND search_key=?",
                                            (query,)).fetchone()[0],answer)
            self.assertEqual(db.execute("SELECT e.spelling FROM translation t JOIN sense s ON s.id=t.sense_id "
                                        "JOIN entry e ON e.id=s.entry_id WHERE t.language='ru' "
                                        "AND e.language='de' AND t.search_key='зда́ние'").fetchall(), [('Gebäude',)])
            self.assertEqual(db.execute("SELECT id FROM entry WHERE language<>'de' ORDER BY id").fetchall(),
                             [('old-en',),('old-ru',)])
        with self.assertRaisesRegex(ValueError,'unsupported schema'):
            validate_research_pair(self.out)

    def test_rebuilt_checksum_does_not_hide_changed_translation(self):
        self.mutate_db("UPDATE translation SET language='en' WHERE wording='шарф'")
        with self.assertRaisesRegex(ValueError,'row mismatch in translation'):
            self.validate()

    def test_rebuilt_checksum_does_not_hide_changed_baseline(self):
        self.mutate_db("UPDATE entry SET pos='v' WHERE id='old-en'")
        with self.assertRaisesRegex(ValueError,'row mismatch in entry'):
            self.validate()

    def test_rebuilt_checksum_does_not_hide_missing_index(self):
        self.mutate_db("DROP INDEX translation_language_search")
        with self.assertRaisesRegex(ValueError,'distribution schema'):
            self.validate()

    def test_rebuilt_checksum_does_not_hide_orphan_sense(self):
        self.mutate_db("UPDATE sense SET entry_id='missing' WHERE entry_id='old-en'")
        with self.assertRaisesRegex(RuntimeError,'foreign key'):
            self.validate()

    def test_negative_review_and_license_contract(self):
        manifest = self.meta.read_bytes()
        self.meta.write_bytes(manifest.replace(b'"apk_allowed":false',b'"apk_allowed":true'))
        with self.assertRaisesRegex(ValueError,'manifest'):
            self.validate()
        self.meta.write_bytes(manifest.replace(b'CC BY-SA 3.0',b'CC0 1.0'))
        with self.assertRaisesRegex(ValueError,'manifest'):
            self.validate()
        self.meta.write_bytes(manifest)
        (self.out/'COPYING-DE.txt').write_bytes(b'damaged')
        with self.assertRaisesRegex(ValueError,'license or notice'):
            self.validate()

    def test_rejects_missing_parent(self):
        self.records[0]['senses'][0]['parent_id'] = 'another-entry'
        with self.assertRaisesRegex(ValueError,'invalid parent'):
            compile_german(self.records,self.frequencies,{'release_url':'https://example.invalid'})
