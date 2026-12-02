import csv
import json
import sqlite3
import unittest
from contextlib import closing
from pathlib import Path
from tempfile import TemporaryDirectory

from release_package import DISTRIBUTION_BILINGUAL, checksum
from research_german_admission import decisions, fixture_records, populate, select
from research_german_package import compile_german, csv_bytes


class GermanAdmissionTest(unittest.TestCase):
    def test_child_keeps_own_part_of_speech_and_translation_without_unapproved_parent(self):
        records, ranks = fixture_records()
        compiled = compile_german(records,ranks,{'release_url':'https://example.invalid/de'})
        child = next(row for row in compiled[3] if row['original_parent'])
        accepted = select(compiled,{child['sense_id']})
        with TemporaryDirectory() as tmp:
            baseline = Path(tmp)
            with closing(sqlite3.connect(baseline/'dictionary.sqlite')) as db:
                db.executescript(DISTRIBUTION_BILINGUAL)
            with closing(sqlite3.connect(':memory:',uri=True)) as db:
                populate(db,baseline,accepted)
                self.assertEqual(db.execute('SELECT pos,parent_sense_id FROM sense').fetchall(),[('phrase',None)])
                self.assertEqual(db.execute('SELECT wording FROM translation').fetchall(),[('дорога',)])
                self.assertEqual(db.execute('PRAGMA foreign_key_check').fetchall(),[])

    def test_only_accepted_values_explicitly_authorized_by_owner_can_enter(self):
        baseline = [dict(sense_id='one', spelling='Schal', reviewer='', decision='', notes=''),
                    dict(sense_id='two', spelling='schal', reviewer='', decision='', notes='')]
        canonical = csv_bytes(baseline)
        with TemporaryDirectory() as tmp:
            review, owner = Path(tmp)/'review.csv', Path(tmp)/'owner.json'
            rows = [dict(row,reviewer='test reviewer',decision='accept') for row in baseline]

            def authorize(scope, reviewed=rows):
                with review.open('w',encoding='utf-8-sig',newline='') as stream:
                    writer = csv.DictWriter(stream,fieldnames=list(baseline[0]))
                    writer.writeheader()
                    writer.writerows(reviewed)
                owner.write_text(json.dumps(dict(owner='fixture owner',review_sha256=checksum(review),
                                                candidate_manifest_sha256='candidate',sense_ids=scope)),
                                 encoding='utf-8')
                return decisions(review,canonical,owner,'candidate')[0]

            self.assertEqual({'two'},authorize(['two']))
            with self.assertRaisesRegex(ValueError,'explicit acceptance'):
                authorize(['one','unreviewed'])
            with self.assertRaisesRegex(ValueError,'explicit acceptance'):
                authorize(['two'],[rows[0],dict(rows[1],decision='uncertain')])
            with self.assertRaisesRegex(ValueError,'immutable'):
                authorize(['two'],[rows[0],dict(rows[1],spelling='edited')])
            with self.assertRaisesRegex(ValueError,'unknown, repeated'):
                authorize(['one'],[rows[0],rows[0]])
            authorize(['one'])
            review.write_bytes(review.read_bytes()+b'\n')
            with self.assertRaisesRegex(ValueError,'authorization does not match'):
                decisions(review,canonical,owner,'candidate')
