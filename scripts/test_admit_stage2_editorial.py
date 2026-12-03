import contextlib
from pathlib import Path
import runpy
import sqlite3
import tempfile
import unittest

TOOL = runpy.run_path(str(Path(__file__).with_name('admit-stage2-editorial.py')))
write, digest, read = (TOOL[name] for name in ('write','digest','read'))


class EditorialAdmissionTest(unittest.TestCase):
    def setUp(self):
        context = tempfile.TemporaryDirectory()
        self.addCleanup(context.cleanup)
        root = Path(context.name)
        self.base, self.review, self.output = (root/name for name in ('base','review','output'))
        self.base.mkdir()
        self.review.mkdir()
        self.approval = root/'approval.json'
        from research_multilingual import DDL
        self.db = self.base/'dictionary.sqlite'
        with contextlib.closing(sqlite3.connect(self.db)) as db, db:
            db.executescript(DDL)
            db.execute("INSERT INTO entry VALUES ('E','desk','n','desk','credit','en')")
            db.execute("INSERT INTO sense VALUES ('S','E',1,'credit',NULL,NULL)")
            db.execute("INSERT INTO translation(sense_id,wording,search_key,attribution_id,origin_attribution_id,language)"
                       "VALUES ('S','стол','стол','credit','credit','ru')")
        write(self.base/'manifest.json',dict(database_sha256=digest(self.db),modifications=[],policies=[],
            sources=[],attributions={},counts={},multilingual_admission={'languages':{}}))
        self.pin = digest(self.base/'manifest.json')
        self.rows = [dict(language='en',entry_id='E',sense_id='S',spelling='desk',pos='n',
            accepted_attribution=['credit','credit'],translations=['стол'],fields=[
                TOOL['REVIEW']['field']('definition','A table used for working.',TOOL['REVIEW']['RECOMMEND']),
                TOOL['REVIEW']['field']('example:1',dict(text='I sat at my desk.',russian='Я сидел за своим столом.'),
                                        TOOL['REVIEW']['RECOMMEND']),
                TOOL['REVIEW']['field']('grammar','desks',TOOL['REVIEW']['CORRECTION'])])]
        self.selected = [dict(sense_id='S',field_id='definition'),dict(sense_id='S',field_id='example:1')]
        self.rights = 'authorized-by-owner-for-internal-demo'

    def run_tool(self,mode='build',extension=False,scope=None):
        write(self.review/'inventory.json',[{'entry_id':'E','sense_id':'S'}])
        write(self.review/'review.json',self.rows)
        metadata = dict(version=TOOL['VERSION'],usage='review-only',apk_allowed=False,
            baseline_sha256=self.pin,review_sha256=digest(self.review/'review.json'),
            inventory_sha256=digest(self.review/'inventory.json'),original_credit='Synthetic test',
            source_licenses={})
        if extension:
            metadata.update(version=TOOL['EXTENSION_VERSION'], scope=TOOL['EXTENSION_SCOPE'],
                            previous_candidate_sha256=TOOL['EXTENSION_PARENT'],
                            original_inventory_sha256=TOOL['CATALOG']['EDITORIAL_PIN'])
        write(self.review/'manifest.json',metadata)
        candidate = digest(self.review/'manifest.json')
        write(self.approval,dict(owner='synthetic fixture only',usage=TOOL['USAGE'],decision='owner-approved',
            candidate_sha256=candidate,baseline_sha256=self.pin,original_rights=self.rights,fields=self.selected,
            candidate_scope=scope))
        TOOL['run'](mode,self.base,self.review,self.approval,candidate,digest(self.approval),self.output,
                    baseline_pin=self.pin,required_refs={'S':('en','E')},required_count=1)

    def test_exact_approved_fields_round_trip_and_base_is_unchanged(self):
        before = digest(self.db)
        self.run_tool()
        self.run_tool('validate')
        self.assertEqual(before,digest(self.db))
        self.assertEqual([['S','definition'],['S','example:1']],
                         read(self.output/'manifest.json')['editorial_admission']['fields'])
        with contextlib.closing(TOOL['connect'](self.output/'dictionary.sqlite')) as db:
            self.assertEqual(('S','стол'),db.execute('SELECT sense_id,wording FROM translation').fetchone())
            self.assertEqual(('S','definition','A table used for working.'),
                             db.execute('SELECT sense_id,kind,value FROM lexical_metadata').fetchone())
            self.assertEqual(('Я сидел за своим столом.',),
                             db.execute('SELECT body FROM example_translation').fetchone())

    def test_rejects_pending_foreign_duplicate_or_unlicensed_fields(self):
        cases = [
            ([dict(sense_id='S',field_id='grammar')],self.rights,'pending'),
            ([dict(sense_id='wrong',field_id='definition')],self.rights,'foreign'),
            (self.selected+self.selected,self.rights,'Duplicate'),
            (self.selected,'','rights'),
        ]
        for selected,rights,error in cases:
            with self.subTest(error=error):
                self.selected,self.rights = selected,rights
                with self.assertRaisesRegex(ValueError,error):
                    self.run_tool()
                self.assertFalse(self.output.exists())

    def test_rejects_modified_output_and_changed_accepted_translations(self):
        self.run_tool()
        with contextlib.closing(sqlite3.connect(self.output/'dictionary.sqlite')) as db,db:
            db.execute("UPDATE example SET body='Modified example'")
        with self.assertRaisesRegex(ValueError,'SHA-256'):
            self.run_tool('validate')
        self.rows[0]['translations'] = ['чужой перевод']
        with self.assertRaisesRegex(ValueError,'Russian translations'):
            self.run_tool('validate')

    def test_exact_field_kind_and_separate_output_are_required(self):
        self.rows[0]['fields'][0]['id'] = 'definition:1'
        self.selected = [dict(sense_id='S',field_id='definition:1')]
        with self.assertRaisesRegex(ValueError,'Unsupported field ID'):
            self.run_tool()
        self.output = self.base/'derived'
        with self.assertRaisesRegex(ValueError,'separate'):
            self.run_tool()

    def test_extension_needs_separate_scope_and_round_trips(self):
        with self.assertRaisesRegex(ValueError,'explicitly name its scope'):
            self.run_tool(extension=True)
        self.assertFalse(self.output.exists())
        scope = TOOL['EXTENSION_SCOPE']
        self.run_tool(extension=True,scope=scope)
        self.run_tool('validate',extension=True,scope=scope)
        metadata = read(self.output/'manifest.json')['editorial_admission']
        self.assertEqual(TOOL['EXTENSION_VERSION'],metadata['version'])
        self.assertEqual(scope,metadata['candidate_scope'])

    def test_extension_rejects_fields_from_outside_its_scope(self):
        self.rows[0]['sense_id'] = 'another'
        with self.assertRaisesRegex(ValueError,'references no longer match'):
            self.run_tool(extension=True,scope=TOOL['EXTENSION_SCOPE'])
        self.assertFalse(self.output.exists())

    def test_native_tags_are_checked_against_owner_without_weakening_old_rules(self):
        from research_multilingual import DDL
        import editorial_metadata
        with contextlib.closing(sqlite3.connect(':memory:')) as db:
            db.executescript(DDL)
            db.execute("INSERT INTO entry VALUES ('E','Wort','n','wort','credit','de')")
            db.execute("INSERT INTO sense VALUES ('S','E',1,'credit',NULL,NULL)")
            with self.assertRaises(sqlite3.IntegrityError):
                db.execute("INSERT INTO lexical_metadata(sense_id,kind,value,lang,attribution_id)"
                           "VALUES ('S','definition','Probe','de','credit')")
            editorial_metadata.upgrade(db)
            db.execute("INSERT INTO lexical_metadata(sense_id,kind,value,lang,attribution_id)"
                       "VALUES ('S','definition','Probe','de','credit')")
            editorial_metadata.verify_languages(db)
            for values in [('S','definition','Probe','xx','credit'),('S','cefr','Z9','de','credit'),
                           ('S','definition','Probe','de',None),('S','ipa','Probe','de','credit')]:
                with self.assertRaises(sqlite3.IntegrityError):
                    db.execute("INSERT INTO lexical_metadata(sense_id,kind,value,lang,attribution_id)"
                               "VALUES (?,?,?,?,?)",values)
            db.execute("UPDATE lexical_metadata SET lang='fr'")
            with self.assertRaisesRegex(ValueError,'owner'):
                editorial_metadata.verify_languages(db)


if __name__ == '__main__':
    unittest.main()
