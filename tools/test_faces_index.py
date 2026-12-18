#!/usr/bin/env python3
import unittest

import faces_index


class FacesIndexTests(unittest.TestCase):

    def test_ascii_normalization(self):
        self.assertEqual(faces_index.ascii_("Kylian Mbappé"), "Kylian Mbappe")
        self.assertEqual(faces_index.ascii_("Martin Ødegaard"), "Martin Odegaard")
        self.assertEqual(faces_index.ascii_("Robert Lewandowski Ł"), "Robert Lewandowski L")
        self.assertEqual(faces_index.ascii_("Pascal Groß"), "Pascal Gross")

    def test_same_club_aliases_and_false_positives(self):
        self.assertTrue(faces_index.same_club("FC Bayern München", "Bayern Munich"))
        self.assertTrue(faces_index.same_club("Paris Saint-Germain", "PSG"))
        self.assertTrue(faces_index.same_club("Inter Milan", "FC Internazionale Milano"))
        self.assertTrue(faces_index.same_club("Wolverhampton Wanderers", "Wolves"))
        self.assertFalse(faces_index.same_club("Real Madrid", "Real Betis"))
        self.assertFalse(faces_index.same_club("Manchester United", "Manchester City"))
        self.assertFalse(faces_index.same_club("AC Milan", "Inter Milan"))
        self.assertFalse(faces_index.same_club("Inter Miami CF", "Inter Milan"))

    def test_priority_ordering(self):
        soon = {"Real Betis"}
        self.assertEqual(faces_index.priority("Real Betis", soon), 0)
        self.assertEqual(faces_index.priority("FC Bayern München", soon), 1)
        self.assertEqual(faces_index.priority("Getafe", soon), 2)


if __name__ == "__main__":
    unittest.main()
