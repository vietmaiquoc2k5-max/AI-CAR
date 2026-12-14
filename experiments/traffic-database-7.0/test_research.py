"""Contract tests use in-memory tag fixtures; never insert them into research data."""
import unittest
from research import classify, distance
from evaluate import delta


class SemanticsTest(unittest.TestCase):
    def test_surveillance_is_not_enforcement(self):
        kinds={r[0] for r in classify({'man_made':'surveillance','surveillance:type':'camera'})}
        self.assertEqual(kinds, {'surveillance_unknown'})

    def test_known_enforcement_is_distinguished(self):
        self.assertEqual(classify({'enforcement':'maxspeed'})[0][0], 'speed_enforcement')
        self.assertEqual(classify({'enforcement':'traffic_signals'})[0][0], 'red_light_enforcement')
        self.assertEqual(classify({'type':'enforcement'})[0][0], 'enforcement_unknown')

    def test_qualified_speed_not_plain_speed(self):
        items=classify({'maxspeed:conditional':'30 @ (wet)','maxspeed:backward':'50'})
        self.assertIn(('speed_limit_qualified','maxspeed:conditional','30 @ (wet)'),items)
        self.assertIn(('speed_limit','maxspeed:backward','50'),items)

    def test_restriction_is_preserved(self):
        self.assertEqual(classify({'restriction':'no_u_turn'}), [('turn_restriction','restriction','no_u_turn')])

    def test_geometry_units(self):
        self.assertAlmostEqual(distance((106,10),(106,10)),0)
        self.assertTrue(111000<distance((106,10),(106,11))<112000)
        self.assertEqual(delta(359,1),2)


if __name__=='__main__': unittest.main()
