import unittest
import numpy as np
import adapters as a
from hybrid import merge, fresh, Hybrid


class Contracts(unittest.TestCase):
    def test_cross_class_and_model_nms(self):
        p=[(0,0,10,10,.9,'RED'),(0,0,10,10,.8,'GREEN'),(20,0,30,10,.7,'LIGHT')]
        self.assertEqual(len(merge(p,40,20)),2)

    def test_invalid_and_clipped_boxes(self):
        p=[(-5,-5,10,10,.8,'x'),(5,5,4,8,.9,'x'),(0,0,np.nan,9,.9,'x')]
        self.assertEqual(merge(p,8,8),[(0.,0.,8.,8.,.8,'x')])

    def test_no_localization_no_classification(self):
        # Classifier sessions are deliberately absent; empty proposals cannot call them.
        self.assertEqual(Hybrid.__new__(Hybrid).classify(np.zeros((4,4,3),np.uint8),[]),[])

    def test_source_session_age(self):
        self.assertTrue(fresh('mp4',2,100,1600,'mp4',2))
        for args in [('mp4',2,100,1601,'mp4',2),('camera',2,100,200,'mp4',2),
                     ('mp4',1,100,200,'mp4',2),('mp4',2,201,200,'mp4',2)]:
            self.assertFalse(fresh(*args))

    def test_state_comes_only_from_roi(self):
        original=a.classify_aw
        try:
            a.classify_aw=lambda *args: ('YELLOW',.99)
            result=Hybrid.__new__(Hybrid).classify(np.zeros((10,10,3),np.uint8),[(0,0,8,8,.9,'RED')])
            self.assertEqual(result[0][5],'YELLOW')
        finally:
            a.classify_aw=original


class EvaluationContracts(unittest.TestCase):
    def test_wrong_state_and_missing_localization_penalize_end_to_end(self):
        from evaluate import summarize
        rows=[{'gt':[([0,0,10,10],'RED'),([20,0,30,10],'YELLOW')],
               'tags':[['RED'],['YELLOW']], 'predictions':[(0,0,10,10,.9,'GREEN')], 'latency_ms':20}]
        r=summarize(rows)
        self.assertEqual((r['box_tp'],r['box_fn'],r['box_fp']),(1,1,0))
        self.assertEqual(r['e2e_f1'],0)
        self.assertEqual(r['strata']['YELLOW']['e2e_recall'],0)


if __name__=='__main__':
    unittest.main()
