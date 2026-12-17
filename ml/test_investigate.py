import unittest
from unittest.mock import patch

from investigate import investigate, verify


class CycleTest(unittest.TestCase):
    edges = {1: ("a", "b"), 2: ("b", "c"), 3: ("c", "a"), 4: ("b", "d")}

    def test_requires_one_closed_cycle_including_case(self):
        self.assertEqual(["a", "b", "c"], verify(1, self.edges, [1, 2, 3]))
        for ids in ([1, 4, 3], [2, 3, 1], [1, 2, 99], [1, 2, 3] * 2, [True, 2, 3], []):
            with self.assertRaises(ValueError):
                verify(1, self.edges, ids)

    @patch("investigate.post")
    def test_never_publish_unseen_ids_or_send_labels(self, post):
        post.return_value = ({"response": '{"ids":[1,2,99]}'}, {})
        result = investigate({"center": 1, "expected": ["secret"], "payments": [
            {"transactionId": i, "sender": a, "receiver": b} for i, (a, b) in self.edges.items()]}, "local")
        self.assertIsNone(result["report"])
        self.assertEqual(["unseen ID"] * 2, result["errors"])
        self.assertNotIn("secret", str(post.call_args_list))

    @patch("investigate.post")
    def test_report_requires_session_approval(self, post):
        from investigate import live
        post.side_effect = [
            ({}, {"Mcp-Session-Id": "abc"}),
            ({"result": {"isError": False, "content": [{"text": '{"centerTransactionId":1,'
                '"payments":[{"transactionId":1,"sender":"a","receiver":"b"},'
                '{"transactionId":2,"sender":"b","receiver":"c"}],"accounts":["c"]}'}]}}, {}),
            ({"result": {"isError": False, "content": [{"text": '[{"transactionId":3,'
                '"sender":"c","receiver":"a"}]'}]}}, {}),
            ({"response": '{"ids":[1,2,3]}'}, {}),
            ({"result": {"isError": False, "content": [{"text": '{"clean":false}'}]}}, {}),
        ]
        case, call = live(1)
        with self.assertRaisesRegex(ValueError, "citation"):
            investigate(case, "local", call)
        self.assertEqual("abc", post.call_args.args[2]["Mcp-Session-Id"])
        self.assertEqual("check_report", post.call_args.args[1]["params"]["name"])

    @patch("investigate.post")
    def test_control_preserves_alert_but_cannot_continue(self, post):
        from controls import pair
        case = {"center": 1, "expected": ["a", "b", "c"], "payments": [
            {"transactionId": i, "sender": a, "receiver": b} for i, (a, b) in self.edges.items()]}
        positive, negative = pair(case)
        self.assertEqual(pair(case), (positive, negative))
        self.assertEqual(positive["center"], negative["center"])
        self.assertIn(negative["center"], [p["transactionId"] for p in negative["payments"]])
        self.assertFalse(any(p["sender"] == "b" for p in negative["payments"]))
        post.return_value = ({"response": '{"ids":[]}'}, {})
        self.assertTrue(investigate(negative, "local")["insufficient"])
        post.assert_not_called()
        self.assertTrue(investigate(positive, "local")["abstained"])
        post.assert_called_once()

    def test_failed_draft_is_not_an_abstention(self):
        from score_controls import score
        cases = [dict(expected=["a"], payments=[dict(transactionId=1)]), dict(expected=[], payments=[])]
        results = [dict(report="tx 1 (a to b)", errors=[], members=["a"]),
                   dict(report=None, errors=["unseen ID"] * 2, members=[])]
        self.assertEqual(dict(pairs=1, exact=1, abstained=0, unseen_drafts=2, rejected=1, false_reports=0),
                         score(cases, results))
        with self.assertRaises(ValueError):
            score(cases, results[:1])
        results[0]["report"] = "tx 2 (a to b)"
        with self.assertRaises(ValueError):
            score(cases, results)

    def test_follow_all_branches_and_stop_at_sender(self):
        from investigate import reachable
        edges = {**self.edges, 5: ("d", "a"), 6: ("x", "b"), 7: ("a", "z"), 8: ("c", "b")}
        self.assertEqual([1, 2, 4, 3, 8, 5], list(reachable(1, edges)))
