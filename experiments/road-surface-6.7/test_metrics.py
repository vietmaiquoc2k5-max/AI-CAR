import unittest
import numpy as np
from evaluate import confusion,metrics

class MetricContracts(unittest.TestCase):
 def test_void_pixels_are_not_true_negatives_or_false_positives(self):
  gt=np.array([[[0,0,0],[255,0,255],[0,0,255]]],np.uint8)
  self.assertEqual(confusion(np.array([[True,True,False]]),gt),[1,0,0,1])
 def test_missing_road_and_false_positive_penalized(self):
  gt=np.array([[[255,0,255],[0,0,255]]],np.uint8)
  m=metrics(confusion(np.array([[False,True]]),gt))
  self.assertEqual(m['road_iou'],0);self.assertEqual(m['recall'],0);self.assertEqual(m['false_positive_rate'],1)
 def test_empty_support_is_not_a_perfect_score(self):
  self.assertIsNone(metrics([0,0,0,0])['road_iou'])

if __name__=='__main__':unittest.main()
