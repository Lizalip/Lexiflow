import itertools
import sqlite3
import unittest
from contextlib import closing
from pathlib import Path
from tempfile import TemporaryDirectory

from release_package import DISTRIBUTION_BILINGUAL, RESEARCH_POLICY, TABLES
from research_multilingual import LANGUAGES, manifest, synthetic, write_rows


class MultilingualPackageTest(unittest.TestCase):
    def test_all_nonempty_language_combinations_preserve_rows_and_direction(self):
        counts = dict.fromkeys((*TABLES,'lexical_metadata'),0)
        counts.update(entry=2,sense=2,translation=2)
        baseline = dict(normalization='fixture',unicode_version='fixture',distribution_policy=RESEARCH_POLICY,
                        counts=counts,policies=[],attributions={},modifications=[],sources=[])
        additions = {code:(synthetic(code),{},b'') for code in LANGUAGES[1:]}
        with TemporaryDirectory() as tmp:
            root = Path(tmp)
            with closing(sqlite3.connect(root/'dictionary.sqlite')) as db, db:
                db.executescript(DISTRIBUTION_BILINGUAL)
                for code, target, head, translation in [('en','ru','book','книга'),('ru','en','книга','book')]:
                    db.execute('INSERT INTO entry VALUES (?,?,NULL,?,?,?)',(code,head,head,'ref',code))
                    db.execute('INSERT INTO sense VALUES (?,?,1,?)',(code+'-sense',code,'ref'))
                    db.execute('INSERT INTO translation VALUES (NULL,?,?,?,?,?,?)',
                               (code+'-sense',translation,translation,'ref','ref',target))
            for size in range(1,len(LANGUAGES)+1):
                for languages in itertools.combinations(LANGUAGES,size):
                    with self.subTest(languages=languages):
                        batches = {code:additions[code] for code in languages if code in additions}
                        assembly = languages,batches
                        path = root/'out.sqlite'
                        with closing(sqlite3.connect(path,uri=True)) as db:
                            write_rows(db,root,assembly)
                            actual = {code for code, in db.execute('SELECT DISTINCT language FROM entry')}
                            self.assertEqual(actual,set(languages)|({'ru'} if 'en' in languages else set()))
                            self.assertFalse(db.execute('PRAGMA foreign_key_check').fetchall())
                            self.assertFalse(db.execute('SELECT id FROM entry INTERSECT SELECT id FROM sense').fetchall())
                            self.assertEqual(db.execute("SELECT id FROM entry WHERE id='en'").fetchall(),
                                             [('en',)] if 'en' in languages else [])
                        doc = manifest(path,(baseline,assembly),True)
                        self.assertEqual(doc['language_pairs'],[pair for code in languages
                            for pair in (code+'-ru','ru-'+code)])
                        self.assertEqual(set(doc['multilingual_admission']['languages']),set(batches))
                        self.assertIs(doc['multilingual_admission']['apk_allowed'],False)
                        path.unlink()
