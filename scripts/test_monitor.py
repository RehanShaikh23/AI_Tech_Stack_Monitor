import json
import unittest
from unittest.mock import patch
import monitor


class MonitorTest(unittest.TestCase):
    def setUp(self):
        self.free = dict(id="google/gemini-example:free", supported_parameters=["structured_outputs"],
                         pricing=dict(prompt="0", completion="0", request="0"))
        self.prompt = {"generationConfig": {"responseJsonSchema": {"type": "object"}},
                       "systemInstruction": {"parts": [{"text": "rules"}]},
                       "contents": [{"parts": [{"text": json.dumps({
                           "reasons": {"MAINTENANCE": "Review the version."}, "update": {"releaseNotes": ""}
                       })}]}]}

    def test_no_paid_model_or_alternative(self):
        paid = dict(self.free, pricing=dict(prompt="0", completion="0.001", request="0"))
        for row in [paid, dict(self.free, id="google/gemini-3.5-flash"),
                    dict(self.free, id="google/gemma-4:free"), dict(self.free, pricing={}),
                    dict(self.free, supported_parameters=[])]:
            self.assertIsNone(monitor.free_gemini([row]))
        self.assertEqual(self.free["id"], monitor.free_gemini([self.free]))
        with self.assertRaises(ValueError):
            monitor.openrouter_body("google/gemini-3.5-flash", self.prompt)

    @patch("monitor.call")
    def test_no_model_means_no_completion_request(self, call):
        answer, used = monitor.analyze({"geminiRequest": self.prompt}, None)
        self.assertFalse(used)
        self.assertEqual(answer["focus"], "MAINTENANCE")
        call.assert_not_called()

    @patch.dict("os.environ", OPENROUTER_API_KEY="test")
    @patch("monitor.call")
    def test_compatible_chat_and_strict_price_ceiling(self, call):
        analysis = dict(focus="MAINTENANCE", reasonSummary="Review the version.", evidenceQuote="")
        call.return_value = {"choices": [{"finish_reason": "stop", "message": {"content": json.dumps(analysis)}}]}
        self.assertEqual(monitor.analyze({"geminiRequest": self.prompt}, self.free["id"]), (analysis, True))
        url, body, _ = call.call_args.args
        self.assertEqual(url, monitor.CHAT)
        self.assertTrue(body["response_format"]["json_schema"]["strict"])
        self.assertFalse(body["provider"]["allow_fallbacks"])
        self.assertEqual(set(body["provider"]["max_price"].values()), {0})
        self.assertNotIn("contextToken", json.dumps(body))
