import unittest

from evaluate import match_image, summarize, validate_box


class EvaluationTest(unittest.TestCase):
    def test_one_truth_cannot_match_two_detections_or_another_class(self):
        box = [0, 0, 1, 1]
        rows = match_image([(0, 0.6, box), (1, 0.9, box), (0, 0.7, box)], [(0, box)])
        self.assertEqual([(c, hits[0]) for c, _, hits in rows], [(1, False), (0, True), (0, False)])
        result = summarize([(s, h) for c, s, h in rows if c == 0], 1)
        self.assertEqual((result["tp"], result["fp"], result["ap50"]), (1, 1, 1))

    def test_average_precision_uses_score_sweep_and_separate_iou_levels(self):
        rows = match_image([(0, 0.1, [0, 0, 1, 0.5])], [(0, [0, 0, 1, 1])])
        result = summarize([(s, h) for _, s, h in rows], 1)
        self.assertEqual((result["tp"], result["fn"], result["ap50"]), (0, 1, 1))
        self.assertAlmostEqual(result["ap50_95"], 0.1)
        result = summarize([(0.9, [False]*10), (0.8, [True]*10)], 1)
        self.assertAlmostEqual(result["ap50"], 0.5)

    def test_missing_ground_truth_differs_from_missing_predictions(self):
        self.assertIsNone(summarize([], 0)["ap50"])
        self.assertEqual(summarize([], 1)["ap50"], 0)
        with self.assertRaises(ValueError):
            validate_box(82, [0, 0, 1, 1])
        with self.assertRaises(ValueError):
            validate_box(0, [0, 0, float("nan"), 1])


if __name__ == "__main__":
    unittest.main()
