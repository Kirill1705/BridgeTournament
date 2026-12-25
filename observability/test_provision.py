import json
from pathlib import Path
import subprocess
import unittest
from unittest.mock import Mock, patch
from urllib.parse import unquote_plus

import alerts
import dashboard
import discover
import containers
from provision import Grafana, managed_source, wait_for_production

METRICS = dict(type="prometheus", uid="test-prom")
LOGS = dict(type="loki", uid="test-loki")


class MonitoringTests(unittest.TestCase):
    @patch("containers.__file__", "/opt/bridge-tournament/observability/containers.py")
    @patch("containers.shutil.which", side_effect=lambda command: "/usr/bin/systemctl" if command == "systemctl" else None)
    @patch("containers.subprocess.run")
    def test_active_vps_timer_needs_no_crontab(self, run, which):
        run.return_value = subprocess.CompletedProcess([], 0)
        containers.schedule("bridgetournament-vps", Path(containers.__file__).parent / "stats")
        run.assert_called_once_with(["systemctl", "is-active", "--quiet", "bridge-container-stats.timer"], timeout=10)
        which.assert_called_once_with("systemctl")

    @patch("containers.shutil.which", return_value=None)
    def test_missing_scheduler_explains_how_to_enable_stats(self, which):
        with self.assertRaisesRegex(SystemExit, "bridge-container-stats.timer"):
            containers.schedule("bridge-test", Path(containers.__file__).resolve().parent / "stats")

    @patch("containers.shutil.which", return_value="/usr/bin/crontab")
    @patch("containers.subprocess.run")
    def test_stats_schedule_preserves_existing_jobs_and_does_not_duplicate(self, run, which):
        destination = Path(containers.__file__).resolve().parent / "stats"
        previous = "0 5 * * * /opt/backup\n"
        run.return_value = subprocess.CompletedProcess([], 0, stdout=previous)
        containers.schedule("bridge-test", destination)
        updated = run.call_args.kwargs["input"]
        self.assertTrue(updated.startswith(previous))
        self.assertEqual(1, updated.count("python3 containers.py bridge-test stats"))
        run.reset_mock()
        run.return_value = subprocess.CompletedProcess([], 0, stdout=updated)
        containers.schedule("bridge-test", destination)
        self.assertEqual(1, run.call_count)
        self.assertEqual(["crontab", "-l"], run.call_args.args[0])

    @patch("containers.shutil.which", return_value="/usr/bin/crontab")
    @patch("containers.subprocess.run")
    def test_unreadable_crontab_is_never_overwritten(self, run, which):
        run.return_value = subprocess.CompletedProcess([], 1, stderr="permission denied")
        with self.assertRaises(SystemExit):
            containers.schedule("bridge-test", Path(containers.__file__).resolve().parent / "stats")
        self.assertEqual(1, run.call_count)

    @patch("provision.time.sleep")
    @patch("provision.time.time", return_value=100)
    def test_production_check_requires_new_successful_scrape(self, clock, sleep):
        api = Mock()
        api.call.side_effect = [{"data": {"result": [{"value": [110, str(t)]}]}} for t in (98, 109)]
        wait_for_production(api, "cloud-prom")
        self.assertEqual(2, api.call.call_count)
        query = unquote_plus(api.call.call_args.args[0])
        self.assertIn('timestamp(up{project="bridge",bridge_env="prod",job="bridge"})', query)
        self.assertIn("== 1", query)
        api.call.side_effect = None
        api.call.return_value = {"data": {"result": []}}
        with self.assertRaises(SystemExit):
            wait_for_production(api, "cloud-prom")

    def test_docker_memory_uses_current_value(self):
        self.assertEqual(10485760, containers.memory("10MiB / 320MiB"))
        self.assertEqual(1610612736, containers.memory("1.5GiB / 4GiB"))

    def test_scoped_panels(self):
        board = dashboard.dashboard(METRICS, LOGS, ["lab", "dev"])
        self.assertEqual(len(board["panels"]), len({p["id"] for p in board["panels"]}))
        for panel in board["panels"]:
            for target in panel.get("targets", []):
                self.assertIn('bridge_env="$environment"', target["expr"])
                self.assertNotIn("#", target["expr"])
        for sensitive in ("actor_id", "tournament_id", "telegram_id", "session_id"):
            self.assertNotIn(sensitive, json.dumps(board))

    def test_routes_and_unique_ids(self):
        ids = set()
        for env in ["lab", "dev", "prod"]:
            for spec in alerts.rules(env):
                rule = alerts.rule(env, spec, METRICS, "test-folder", "technical")
                self.assertNotIn(rule["uid"], ids)
                ids.add(rule["uid"])
                self.assertEqual("technical", rule["notification_settings"]["receiver"])
                self.assertIn(f'bridge_env="{env}"', rule["data"][0]["model"]["expr"])
                self.assertEqual(env, rule["labels"]["bridge_env"])
        self.assertIn("bridge-prod-app", ids)
        self.assertNotIn("bridge-lab-app", ids)

    def test_rejects_non_cloud_hosts_before_transmitting_keys(self):
        for url in ("http://example.grafana.net", "https://fake.grafana.net.example.org", "https://localhost"):
            with self.assertRaises(SystemExit):
                Grafana({"GRAFANA_URL": url, "GRAFANA_SERVICE_TOKEN": "dummy"}, True)

    def test_auto_discovery_uses_only_managed_write_endpoints(self):
        self.assertEqual("https://prom.grafana.net/api/prom/push",
                         discover.write_endpoint("https://prom.grafana.net/api/prom", "prometheus"))
        self.assertEqual("https://logs.grafana.net/loki/api/v1/push",
                         discover.write_endpoint("https://logs.grafana.net", "loki"))
        self.assertIsNone(discover.write_endpoint("https://other.invalid", "loki"))
        self.assertIsNone(discover.write_endpoint("https://logs-local-nlb.internal.grafana.net", "loki"))
        self.assertIsNone(discover.write_endpoint("https://prom.internal.grafana.net/api/prom", "prometheus"))

    def test_cloud_sources_skip_usage_and_history_and_respect_explicit_uid(self):
        for kind, uid in (("loki", "grafanacloud-logs"), ("prometheus", "grafanacloud-prom")):
            primary = dict(type=kind, uid=uid, name="grafanacloud-stack-" + kind)
            usage = dict(type=kind, uid="usage", name="grafanacloud-usage")
            sources = [usage, primary]
            self.assertEqual(primary, managed_source(sources, kind, None))
            self.assertEqual(usage, managed_source(sources, kind, "usage"))
            self.assertIsNone(managed_source(sources, kind, "missing"))
            self.assertIsNone(managed_source([usage, dict(primary, uid="unknown")], kind, None))
