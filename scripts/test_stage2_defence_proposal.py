import unittest

from stage2_defence_proposal import tally, unsafe


class DefenceScopeTest(unittest.TestCase):
    def setUp(self):
        target = dict(locator='L',translations=[dict(language='ru',quotes=['слово'])],definitions=[])
        self.row = dict(source_context=dict(target=target,children=[dict(locator='C',definitions=['context'])]),
                        translations='слово',proposed_translation='слово',category='source-attested-unchanged',
                        original_sense='L',reviewer_notes='L and C')

    def test_single_literal(self):
        self.assertIsNone(unsafe(self.row))

    def test_hidden_translation(self):
        self.row['source_context']['target']['translations'][0]['quotes'].append('[[другое]]')
        self.assertEqual('extra-source-quote',unsafe(self.row))

    def test_changed_translation(self):
        self.row['proposed_translation'] = 'другое'
        self.assertEqual('deferred-correction',unsafe(self.row))

    def test_missing_context(self):
        self.row['reviewer_notes'] = 'L'
        self.assertEqual('insufficient-context',unsafe(self.row))

    def test_inconsistent_totals(self):
        with self.assertRaises(ValueError):
            tally({'id':dict(reviewer_decision='needs_review')},
                  dict(reviewed_records=1,decision_counts={'recommend_keep_contextual':1}))
