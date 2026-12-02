import unittest

from research_multilingual_qa import audit, draw, identity_map


class MultilingualQATest(unittest.TestCase):
    def test_scans_damage_duplicates_references_and_keeps_distinct_spellings(self):
        entries = [('e1','École','n'),('e2','école','adj'),('e3','École','n'),('e4','Ecole',None)]
        senses = [('s1','e1'),('s2','e2'),('s3','e3'),('s4','e4')]
        translations = [('s1', value) for value in ('Школа','Школа','школа','', 'см. статью',
                        'текст\ufffd','<b>текст</b>', 'д'*121)]
        translations += [('s2','выученный'),('s3','школа')]
        rows = [dict(sense_id=sense,entry_id=entry,spelling=word,pos=pos)
                for (sense,entry),(_,word,pos) in zip(senses,entries)]
        rows[0]['pos'] = 'n, v'
        rows[3]['pos'] = ''
        metrics, issues = audit((entries,senses,translations,rows),'fr')
        counts = metrics['issues']
        for kind in ('missing_translation','empty_translation','damaged_translation','technical_marker',
                     'reference_like','long_translation','duplicate_exact','duplicate_normalized',
                     'pos_missing','pos_multiple','pos_differs_from_entry'):
            self.assertEqual(1,counts[kind],kind)
        self.assertEqual(len(issues),sum(counts.values()))
        self.assertEqual(1,metrics['homograph_spellings'])
        self.assertEqual(1,metrics['spelling_groups_after_casefold'])
        self.assertEqual(1,metrics['spelling_groups_after_accent_fold'])
        self.assertEqual(2,metrics['spellings_with_diacritics'])
        self.assertEqual(121,metrics['max_translation_length'])

    def test_repeated_alternatives_across_senses_are_diagnostic_only(self):
        rows = [dict(sense_id=sense,entry_id=entry,spelling='Schal',pos='n')
                for sense,entry in [('s1','e1'),('s2','e2')]]
        metrics, issues = audit(([('e1','Schal','n'),('e2','Schal','n')],[('s1','e1'),('s2','e2')],
                                 [('s1','шарф'),('s2','Шарф')],rows),'de')
        self.assertEqual(2,metrics['senses'])
        self.assertEqual('repeated_translation_set_across_senses',issues[0]['issue'])
        self.assertEqual('s1',issues[0]['wording'])

    def test_sampling_is_stable_without_replacement_independent_of_input_order(self):
        rows = [dict(sense_id=str(index),reviewer='test',decision='accept',notes='test') for index in range(500)]
        sample = draw(rows,'it',20261202,200)
        self.assertEqual(sample,draw(reversed(rows),'it',20261202,200))
        ids = {row['sense_id'] for row in sample}
        self.assertEqual(200,len(ids))
        self.assertNotEqual(ids,{row['sense_id'] for row in draw(rows,'fr',20261202,200)})
        self.assertTrue(all(not row['decision'] and not row['reviewer'] and not row['notes'] for row in sample))
        self.assertEqual('accept',rows[0]['decision'])

    def test_crosswalk_rejects_repeated_sense_id(self):
        row = dict(sense_id='s',entry_id='e',spelling='fiore')
        self.assertEqual({'s':('e','fiore')},identity_map([row]))
        with self.assertRaisesRegex(ValueError,'duplicate sense ID'):
            identity_map([row,dict(row,entry_id='other')])
