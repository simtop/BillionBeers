import io
import unittest
from contextlib import redirect_stdout
from unittest.mock import patch

import report_mac_timing as timing
import retry_mac_capacity as mac


class TimingTest(unittest.TestCase):
    miss = dict(name="Native Tests (Apple)", id=10, run_attempt=1, runner_id=0,
                steps=[], labels=["macos-15"], conclusion="cancelled",
                created_at="2026-01-01T00:00:00Z", started_at="2026-01-01T00:00:00Z",
                completed_at="2026-01-01T00:15:00Z")
    success = dict(miss, id=11, run_attempt=2, runner_id=5, steps=[{"name": "Checkout"}],
                   conclusion="success", created_at="2026-01-01T01:00:00Z",
                   started_at="2026-01-01T01:01:05Z", completed_at="2026-01-01T01:25:00Z")

    def render(self, jobs, attempt=3):
        with redirect_stdout(io.StringIO()) as output:
            timing.report("owner/repo", 12, jobs, attempt)
        return output.getvalue()

    def test_capacity_wait_execution_and_recovery(self):
        with patch.object(mac, "get", return_value=[{"message": mac.ACQUISITION}, {"message": mac.CAPACITY}]):
            text = self.render([self.success, self.miss])
            self.assertIn("capacity miss | 15m00s | — | —", text)
            self.assertIn("success | 1m05s | 23m55s | 1h 10m00s", text)
            self.assertNotIn("| success |", self.render([self.success, self.miss], 1))

    def test_cancellation_and_runner_loss_do_not_imply_capacity(self):
        with patch.object(mac, "get", return_value=[]):
            text = self.render([self.miss, dict(self.success, conclusion="cancelled")])
            self.assertNotIn("capacity miss", text)
            self.assertIn("assignment unverified", text)
            self.assertIn("cancelled | 1m05s | 23m55s | —", text)

    def test_skip_and_copied_success_do_not_create_requests(self):
        copy = dict(self.success, run_attempt=3, id=12, created_at="2026-01-01T01:31:00Z")
        text = self.render([dict(self.miss, conclusion="skipped"), self.success, copy])
        self.assertEqual(1, text.count("/job/"))
        self.assertIn("/job/11", text)
