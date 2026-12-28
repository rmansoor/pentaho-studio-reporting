# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Offline tests for scripts/parity.py (python3 -m unittest discover -s scripts)."""
import unittest

import parity

SPEC = {
    "groups": [{"caption": "Territory", "showSummary": True}, {"caption": "Country", "showSummary": False}],
    "columns": [{"caption": "Product", "dataType": "STRING", "summary": "NONE"},
                {"caption": "Sales", "dataType": "NUMERIC", "summary": "SUM"}],
    "options": {"showGrandTotal": True},
}
OLD = {"rows": [
    {"kind": "GROUP", "cells": ["Territory: APAC  ·  Country: Japan"], "raw": []},
    {"kind": "DATA", "cells": ["Cars", "$1,000.50"], "raw": ["Cars", 1000.5]},
    {"kind": "GROUP", "cells": ["Territory: APAC  ·  Country: Singapore"], "raw": []},
    {"kind": "DATA", "cells": ["Ships", "$20.00"], "raw": ["Ships", 20.0]},
    {"kind": "GROUP", "cells": ["Territory: EMEA  ·  Country: France"], "raw": []},
    {"kind": "DATA", "cells": ["Planes", "$5.00"], "raw": ["Planes", 5.0]},
    {"kind": "TOTAL", "cells": ["Grand total", "$1,025.50"], "raw": [None, 1025.5]},
]}
ENGINE = [
    ["Product", "Sales"],
    ["Territory: APAC", ""], ["Country: Japan", ""], ["Cars", "1000.5"],
    ["Country: Singapore", ""], ["Ships", "$20.00"],
    ["", ""], ["APAC total", "$1,020.50"],
    ["Territory: EMEA", ""], ["Country: France", ""], ["Planes", "5"],
    ["EMEA total", "$5.00"],
    ["Grand total", "$1,025.50"],
]


class ParityTest(unittest.TestCase):
    def test_expected_sequence_skips_engine_only_summaries(self):
        kinds = [e[0] for e in parity.expected_rows(SPEC, OLD)]
        self.assertEqual(kinds, ["header", "header", "data", "header", "data", "summary",
                                 "header", "header", "data", "summary", "grand"])

    def test_matching_output_passes(self):
        parity.compare_rows(SPEC, OLD, [list(r) for r in ENGINE], "csv")

    def test_changed_value_reports_the_row_and_column(self):
        bad = [list(r) for r in ENGINE]
        bad[5] = ["Ships", "$21.00"]
        with self.assertRaises(parity.Mismatch) as m:
            parity.compare_rows(SPEC, OLD, bad, "csv")
        self.assertIn("row 5 (data), column 'Sales'", str(m.exception))
        self.assertIn("'$20.00'", str(m.exception))

    def test_missing_group_header_is_reported(self):
        bad = [r for r in ENGINE if r[0] != "Country: Singapore"]
        with self.assertRaises(parity.Mismatch) as m:
            parity.compare_rows(SPEC, OLD, bad, "xlsx")
        self.assertIn("expected group header 'Country: Singapore'", str(m.exception))

    def test_wrong_grand_total_and_truncated_output(self):
        bad = [list(r) for r in ENGINE]
        bad[-1] = ["Grand total", "$1,025.49"]
        with self.assertRaisesRegex(parity.Mismatch, "grand total"):
            parity.compare_rows(SPEC, OLD, bad, "html")
        with self.assertRaisesRegex(parity.Mismatch, "output ended"):
            parity.compare_rows(SPEC, OLD, ENGINE[:-3], "html")

    def test_values_compare_as_numbers_and_dates(self):
        self.assertTrue(parity.same("$1,234.50", "1234.5"))
        self.assertTrue(parity.same("12.5%", "0.125"))
        self.assertTrue(parity.same("2004-01-31", "January 31, 2004", "DATE"))
        self.assertFalse(parity.same("$1,234.50", "1234.51"))
        self.assertTrue(parity.same("0.18", "0.175"))  # rounded half up by the old renderer
        self.assertFalse(parity.same("0.18", "0.17"))
        self.assertEqual(parity.xlsx_date("38017"), "2004-01-31")


class CrosstabParityTest(unittest.TestCase):
    OLD = {"rows": [{"kind": "DATA", "cells": ["Cars", "$15", "$20", "$1", "$36"], "raw": ["Cars", 15, 20, 1, 36]},
                    {"kind": "DATA", "cells": ["Ships", "$7", "", "$7", "$14"], "raw": ["Ships", 7, None, 7, 14]}]}
    ENGINE = [["", "", "Year", "", "Year"], ["Product line", "", "Sales"], ["Cars", "", "$15", "", "$20", "", "$1", "", "$36"],
              ["Ships", "", "$7", "", "$0", "", "$7", "", "$14"]]

    def test_matching_crosstab_passes(self):
        parity.compare_crosstab(self.OLD, self.ENGINE)

    def test_wrong_cell_is_reported(self):
        bad = [list(r) for r in self.ENGINE]
        bad[2][4] = "$21"
        with self.assertRaisesRegex(parity.Mismatch, "Cars"):
            parity.compare_crosstab(self.OLD, bad)


if __name__ == "__main__":
    unittest.main()
