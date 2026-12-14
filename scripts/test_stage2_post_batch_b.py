import unittest

import stage2_post_batch_b as research
import stage2_unranked_pool as tail


class PostBatchTest(unittest.TestCase):
    def test_tail_excludes_known_keys_and_ambiguous_context(self):
        def entry(children):
            root = tail.ET.fromstring(
                '<entry xmlns="http://www.tei-c.org/ns/1.0"><form><orth>Test</orth></form>'
                '<gramGrp><pos>n</pos></gramGrp><sense><cit type="trans" xml:lang="ru">'
                '<quote>тест</quote></cit>' + '<sense><def>fixture</def></sense>'*children +
                '</sense></entry>')
            return root
        self.assertEqual((set(),set()),tail.screen(entry(1),{'test'}))
        self.assertEqual(({'test'},{'test'}),tail.screen(entry(1),set()))
        for count in (0,2):
            self.assertEqual(({'test'},set()),tail.screen(entry(count),set()))

    def test_exact_five_edits_only(self):
        for sid,(head,pos,old,new,kind) in research.EDITS.items():
            raw = dict(sense_id=sid,entry_id='fixture',language='fixture',spelling=head,
                       original_sense='test:1',translations=old)
            target = dict(locator='test:1',translations=[dict(language='ru',quotes=[old])])
            source = dict(raw,pos=pos,source_context=dict(target=target))
            decision = dict(raw,proposed_correction=new,reviewer_decision='recommend_revise',
                            reason='unsupported-orthographic-revision')
            item = research.correction(source,decision)
            self.assertEqual(item['kind'],kind)
            self.assertEqual(item['requires_context_check'],head in {'Ost-Berlin','schönen'})
            for wrong in (dict(entry_id='other'),dict(sense_id='other'),dict(proposed_correction=new+'!'),
                          dict(original_sense='test:2'),dict(translations='подмена'),dict(reason='semantic-revision')):
                with self.assertRaises(ValueError):
                    research.correction(source,dict(decision,**wrong))
            with self.assertRaises(ValueError):
                research.correction(dict(source,pos='other'),decision)
            target['translations'][0]['quotes'].append('ещё')
            with self.assertRaises(ValueError):
                research.correction(source,decision)

    def test_queue_collision_by_identity_or_spelling(self):
        item = dict(language='de',spelling='A')
        research.disjoint({'a':item},{'b'},{('es','A')})
        for rows,ids,keys in (({'a':item},{'a'},set()),({'a':item},set(),{('de','A')}),
                              ({'a':item,'b':item},set(),set())):
            with self.assertRaises(ValueError):
                research.disjoint(rows,ids,keys)

    def test_old_batch_b_never_counted_again(self):
        result = research.forecast(100,dict(A=20,C=80,multi=10,attested=20),70)
        self.assertEqual((200,230,300,185,225,265),tuple(result[k] for k in
            ('ordinary_max','all_pending_max','ceiling','cautious','planning','optimistic')))
