import json
import unittest
from unittest.mock import patch
import monitor


class MonitorTest(unittest.TestCase):
    def setUp(self):
        # Keep simulated provider warnings out of the live Actions annotations.
        self.enterContext(patch("builtins.print"))
        self.primary, self.backup = monitor.PREFERRED_MODELS[:2]
        self.free = dict(id=self.primary, supported_parameters=["structured_outputs"],
                         pricing=dict(prompt="0", completion="0"))
        self.source = {"reasons": {"MAINTENANCE": "Review the version."},
                       "reviewVocabulary": "compare the dependency tree before and after upgrading",
                       "update": {"releaseNotes": ""}}
        self.match = {"contextToken": "private-token",
                      "geminiRequest": {"contents": [{"parts": [{"text": json.dumps(self.source)}]}]}}
        self.action = "Compare the dependency tree before and after upgrading."

    def reply(self, model, **changes):
        answer = dict(excerptId="MAINTENANCE", reviewAction=self.action, alternativeAction=self.action)
        answer.update(changes)
        return {"model": model, "usage": {"cost": 0},
                "choices": [{"finish_reason": "stop", "message": {"content": json.dumps(answer)}}]}

    def test_free_model_order_is_independent_of_catalog_order_and_request_can_be_omitted(self):
        second = dict(self.free, id=self.backup, pricing=dict(prompt="0.00", completion="0", request="0"))
        self.assertEqual([self.primary, self.backup], monitor.free_models([second, self.free, self.free]))
        self.assertEqual([self.backup], monitor.free_models([second]))

    def test_no_unverified_models_or_charges(self):
        for field in ("completion", "prompt", "request", "internal_reasoning"):
            price = {**self.free["pricing"], field: "0.001"}
            self.assertEqual([], monitor.free_models([dict(self.free, pricing=price)]))
        for row in [dict(self.free, pricing={}), dict(self.free, pricing={"prompt": 0}),
                    dict(self.free, pricing=None), dict(self.free, supported_parameters=[])]:
            self.assertEqual([], monitor.free_models([row]))
        for slug in (self.primary.removesuffix(":free"), "google/gemini-example:free", "openrouter/free"):
            self.assertEqual([], monitor.free_models([dict(self.free, id=slug)]))
            with self.assertRaises(ValueError):
                monitor.openrouter_body(slug, self.source)

    @patch.dict("os.environ", OPENROUTER_API_KEY="")
    @patch("monitor.call")
    def test_missing_credential_or_empty_catalog_uses_only_rules(self, call):
        for models in ([], [self.primary]):
            answer, used = next(monitor.analyses(self.match, models))
            self.assertIsNone(used)
            self.assertNotIn("reviewAction", answer)
        with patch.dict("os.environ", OPENROUTER_API_KEY="test"):
            self.assertIsNone(next(monitor.analyses(self.match, []))[1])
        call.assert_not_called()

    @patch.dict("os.environ", OPENROUTER_API_KEY="test")
    @patch("monitor.call")
    def test_generated_action_strict_schema_and_price_ceiling(self, call):
        call.return_value = self.reply(self.primary)
        analysis, used = next(monitor.analyses(self.match, [self.primary]))
        self.assertEqual(used, self.primary)
        self.assertEqual(analysis["reviewAction"], self.action)
        self.assertEqual(analysis["reasonSummary"], "Review the version.")
        url, body, _ = call.call_args.args
        self.assertEqual(url, monitor.CHAT)
        self.assertTrue(body["response_format"]["json_schema"]["strict"])
        self.assertFalse(body["provider"]["allow_fallbacks"])
        self.assertTrue(body["provider"]["require_parameters"])
        self.assertEqual(body["provider"]["max_price"], {"prompt": 0, "completion": 0, "request": 0})
        self.assertNotIn("private-token", json.dumps(body))
        self.assertNotIn("contextToken", json.dumps(body))

    @patch.dict("os.environ", OPENROUTER_API_KEY="test")
    @patch("monitor.call")
    def test_try_next_free_model_for_rate_limit_or_ungrounded_response(self, call):
        for rejected in (monitor.Unavailable("HTTP 429"), self.reply("wrong-model"),
                         self.reply(self.primary, excerptId="invented"),
                         self.reply(self.primary, reviewAction=None), self.reply(self.primary, file="fake")):
            call.side_effect = [rejected, self.reply(self.backup)]
            _, used = next(monitor.analyses(self.match, [self.primary, self.backup]))
            self.assertEqual(used, self.backup)

    @patch.dict("os.environ", OPENROUTER_API_KEY="test")
    @patch("monitor.call")
    def test_cost_anomaly_stops_retries(self, call):
        call.return_value = dict(self.reply(self.primary), usage={"cost": 1})
        self.assertIsNone(next(monitor.analyses(self.match, [self.primary, self.backup]))[1])
        call.assert_called_once()

    @patch.dict("os.environ", OPENROUTER_API_KEY="test")
    @patch("monitor.api")
    @patch("monitor.call")
    def test_rejected_action_retries_with_verified_context(self, call, api):
        call.side_effect = [self.reply(self.primary, reviewAction="Check the invented file.java first.",
                                       alternativeAction="Too short."),
                            self.reply(self.backup)]
        api.side_effect = [monitor.Unavailable("HTTP 422"), {"created": True}]
        self.assertEqual(monitor.save_review("/p", self.match, [self.primary, self.backup]), self.backup)
        self.assertEqual(api.call_args.args[1]["contextToken"], "private-token")

    @patch.dict("os.environ", OPENROUTER_API_KEY="test")
    @patch("monitor.api")
    @patch("monitor.call")
    def test_second_generated_instruction_reuses_one_free_completion(self, call, api):
        call.return_value = self.reply(self.primary, reviewAction="Check the invented file.java first.")
        api.side_effect = [monitor.Unavailable("HTTP 422"), {"created": True}]
        self.assertEqual(monitor.save_review("/p", self.match, [self.primary]), self.primary)
        self.assertEqual(api.call_args.args[1]["analysis"]["reviewAction"], self.action)
        call.assert_called_once()

    def test_model_can_only_select_exact_excerpts(self):
        self.source["update"]["releaseNotes"] = "## Fixes\n* Fix a regression in startup.\nRelease metadata."
        self.source["reasons"]["FIX"] = "Review startup."
        source = monitor.prepare_evidence(self.source)
        self.assertEqual(source["excerpts"], {"MAINTENANCE": "", "FIX_1": "* Fix a regression in startup."})
        self.assertNotIn("releaseNotes", source["update"])
        response = self.reply(self.primary, excerptId="FIX_1")
        result = next(monitor.completion(response, self.primary, source))
        self.assertEqual(result["focus"], "FIX")
        self.assertEqual(result["evidenceQuote"], "* Fix a regression in startup.")

    def test_only_send_complete_ai_tests(self):
        report = dict(relevantCount=2, shouldSendEmail=True, htmlBody="AI recommendation " * 2)
        for mode in ("test", "initial-test", "dry-run"):
            monitor.require_ai_test(mode, report, 2)
            for count in (0, 1):
                with self.assertRaises(monitor.Unavailable):
                    monitor.require_ai_test(mode, report, count)
            with self.assertRaises(monitor.Unavailable):
                monitor.require_ai_test(mode, dict(report, htmlBody="unverified"), 2)
        monitor.require_ai_test("daily", report, 0)

    def test_uses_the_branded_empty_layout_and_surfaces_partial_coverage(self):
        report = dict(relevantCount=0, shouldSendEmail=False, htmlBody=(
            "<body>No new recommendations.<!--scan-warnings--><!--analysis-details--></body>"))
        result = monitor.finish_report(report, "repo", "2027-01-03", 9, 7, [], ["OSV <offline>"], "daily")
        self.assertEqual(result["subject"], "repo | Daily scan | 2027-01-03")
        self.assertIn("No new recommendations.", result["htmlBody"])
        self.assertIn("OSV &lt;offline&gt;", result["htmlBody"])
        self.assertNotIn("AI review", result["htmlBody"])
        self.assertNotIn("<!--", result["htmlBody"])

    def test_model_attribution_and_rules_stay_in_the_email(self):
        report = dict(relevantCount=3, shouldSendEmail=True, subject="repo | Stack review",
                      htmlBody="<body><!--scan-warnings--><!--analysis-details--></body>")
        result = monitor.finish_report(report, "repo", "2027-01-03", 9, 7, [self.primary] * 2, [], "daily")
        self.assertEqual(result["aiAnalyses"], 2)
        self.assertEqual(result["aiModels"], [self.primary])
        self.assertIn("2 AI reviews via OpenRouter", result["htmlBody"])
        self.assertIn("1 rule-based review", result["htmlBody"])
        self.assertEqual(result["htmlBody"].count(self.primary), 1)
        self.assertNotIn("Incomplete checks", result["htmlBody"])
