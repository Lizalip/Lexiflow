import json
import unittest

import stage2_fr_es_returns as fr
from stage2_frequency_sample import select


class EditorialReturnTests(unittest.TestCase):
    def setUp(self):
        target = dict(locator='L',definitions=[],examples=[],translations=[dict(language='ru',quotes=['гусь','ru'])])
        refs = fr.e.elements(target)
        self.row = dict(sense_id='id',entry_id='e',language='es',spelling='oca',pos='n',
                        original_sense='L',translations='гусь',elements_json=json.dumps(refs),
                        source_context=dict(target=target,children=[]),reverse_refs_json='{}',tier='S')
        self.ballot = dict(sense_id='id',notes='L',decision='retain_all',
                           quotes={k:dict(action='keep',replacement='',evidence='') for k in refs})

    def test_extra_quote_preserved(self):
        result = fr.quote_guard({'id':self.row},{'id':dict(reviewer_decision='needs_review')})
        self.assertEqual(result['id']['quotes']['L/trans/1/quote/2'],'ru')

    def test_hidden_quote_blocks_keep(self):
        with self.assertRaises(ValueError):
            fr.quote_guard({'id':self.row},{'id':dict(reviewer_decision='recommend_keep_contextual')})

    def test_pilot_no_implicit_admission(self):
        self.row['source_context']['target']['translations'][0]['quotes'] = ['гусь']
        self.row['elements_json'] = json.dumps(fr.e.elements(self.row['source_context']['target']))
        self.ballot['quotes'].pop('L/trans/1/quote/2')
        result = fr.pilot_evidence(self.row,self.ballot)
        self.assertFalse(result['sufficient_for_admission'])

    def test_partial_quotes_rejected(self):
        self.ballot['quotes'].pop('L/trans/1/quote/2')
        with self.assertRaises(ValueError):
            fr.pilot_evidence(self.row,self.ballot)

    def test_subset_preserves_questions(self):
        self.ballot['decision'] = 'subset'
        self.ballot['notes'] = 'L and C'
        self.ballot['quotes']['L/trans/1/quote/2'].update(action='question',evidence='check')
        self.row.update(tier='B')
        self.row['source_context']['children'] = [dict(locator='C',definitions=['context'])]
        result = fr.pilot_evidence(self.row,self.ballot)
        self.assertEqual(result['reason'],'explicit-subset-review')
        self.assertEqual(len(result['source_quotes']),2)
        self.assertFalse(result['sufficient_for_admission'])

    def test_invalid_reverse_ref(self):
        self.row['reverse_refs_json'] = '{"unknown": []}'
        with self.assertRaises(ValueError):
            fr.pilot_evidence(self.row,self.ballot)

    def test_duplicate_and_missing_ids(self):
        with self.assertRaises(ValueError):
            fr.post.disjoint({'id':self.row},{'id'},set())
        with self.assertRaises(ValueError):
            fr.B['select_return']({'id':1,'other':1},{'id':1},False)

    def test_immutable_field(self):
        source = dict(spelling='oca',sense_id='id')
        decision = dict(sense_id='id',reviewer_decision='needs_review',reviewer_notes='L',proposed_correction='')
        with self.assertRaises(ValueError):
            fr.previous['reconcile']({'id':source},{'id':dict(decision,spelling='Oca')},{'id':decision})

    def test_deterministic_screened_ranking(self):
        scores = dict(b=2,a=2,c=4,d=0,held=6)
        self.assertEqual(select(scores,'dbca',3),['c','a','b'])
        with self.assertRaises(ValueError):
            select(scores,'dbca',4)
