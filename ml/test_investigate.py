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
