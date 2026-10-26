"""Regression tests: all process, network and systemd actions are mocked."""

import json
import subprocess
import unittest
from unittest.mock import Mock, patch

import guard
from network_cleanup import firewall_cleanup


class RecoveryTests(unittest.TestCase):
    def setUp(self):
        self.patches = [
            patch.object(guard, "restart_authorized", return_value=True),
            patch.object(guard, "physical_network_ready", return_value=True),
            patch.object(guard, "stop_vpn_client", return_value=True),
            patch.object(guard, "reset_vpn_network", return_value=True),
            patch.object(guard, "internet_reachable", return_value=True),
            patch.object(guard, "ipc_ready", return_value=True),
            patch.object(guard, "wait_for_vpn", return_value=False),
            patch.object(guard, "run", return_value=subprocess.CompletedProcess([], 0, "", "")),
        ]
        self.mocks = [p.start() for p in self.patches]
        self.addCleanup(lambda: [p.stop() for p in reversed(self.patches)])

    def test_failed_preparing_is_stopped_and_network_cleaned_after_deadline(self):
        order = Mock()
        order.attach_mock(guard.stop_vpn_client, "stop")
        order.attach_mock(guard.reset_vpn_network, "reset")
        order.attach_mock(guard.wait_for_vpn, "wait")
        self.assertFalse(guard.reconnect_vpn())
        self.assertEqual([c[0] for c in order.mock_calls], ["stop", "reset", "wait", "stop", "reset"])
        guard.run.assert_called_once_with(["/usr/bin/systemctl", "--user", "start", guard.VPN_UNIT], timeout=30)

    def test_successful_connection_is_not_disconnected_again(self):
        guard.wait_for_vpn.return_value = True
        self.assertTrue(guard.reconnect_vpn())
        guard.stop_vpn_client.assert_called_once()
        guard.reset_vpn_network.assert_called_once()

    def test_missing_permission_does_not_touch_a_working_connection(self):
        guard.restart_authorized.return_value = False
        self.assertFalse(guard.reconnect_vpn())
        guard.stop_vpn_client.assert_not_called()
        guard.reset_vpn_network.assert_not_called()

    def test_offline_wifi_is_not_restarted_and_no_client_is_launched(self):
        guard.physical_network_ready.return_value = False
        self.assertFalse(guard.reconnect_vpn())
        guard.stop_vpn_client.assert_not_called()
        guard.run.assert_not_called()

    def test_cleanup_failure_does_not_start_another_client(self):
        guard.reset_vpn_network.return_value = False
        self.assertFalse(guard.reconnect_vpn())
        guard.run.assert_not_called()

    def test_ordinary_internet_must_work_before_api_configuration_is_requested(self):
        guard.internet_reachable.return_value = False
        self.assertFalse(guard.reconnect_vpn())
        guard.reset_vpn_network.assert_called_once()
        guard.run.assert_not_called()

    def test_client_launch_failure_is_also_cleaned_up(self):
        guard.run.return_value = subprocess.CompletedProcess([], 1, "", "")
        self.assertFalse(guard.reconnect_vpn())
        guard.wait_for_vpn.assert_not_called()
        self.assertEqual(guard.reset_vpn_network.call_count, 2)


class RetryTests(unittest.TestCase):
    def test_failed_recovery_is_retried_even_when_cleanup_restored_ordinary_internet(self):
        state = {"vpn_retry_pending": True, "last_vpn_restart": 1000, "vpn_recovery_failures": 1}
        self.assertEqual(guard.decide(state, False, None, 1180, internet_available=True), "none")
        self.assertEqual(guard.decide(state, False, None, 1200, internet_available=True), "reconnect_vpn")

    def test_repeated_failures_back_off_instead_of_relaunching_every_three_minutes(self):
        state = {"vpn_retry_pending": True, "vpn_failures": 3, "last_vpn_restart": 1000, "vpn_recovery_failures": 3}
        self.assertEqual(guard.decide(state, False, None, 1300, internet_available=True), "none")
        self.assertEqual(guard.decide(state, False, None, 1720, internet_available=True), "reconnect_vpn")

    def test_a_telegram_only_failure_does_not_tear_down_a_working_vpn(self):
        state = {}
        for now in [1000, 1300, 1600]:
            self.assertEqual(guard.decide(state, False, None, now, internet_available=True), "none")

    def test_recovery_clears_the_pending_retry_and_failure_streak(self):
        state = {"vpn_retry_pending": True, "vpn_recovery_failures": 4, "outage": True}
        self.assertEqual(guard.decide(state, True, None, 2000), "none")
        self.assertNotIn("vpn_retry_pending", state)
        self.assertNotIn("vpn_recovery_failures", state)


class ProbeTests(unittest.TestCase):
    def test_connection_is_verified_without_connection_state_logging(self):
        tunnel = subprocess.CompletedProcess([], 0, json.dumps([{"flags": ["UP", "POINTOPOINT"]}]), "")
        with patch.object(guard, "run", return_value=tunnel), patch.object(guard, "probe", return_value=(True, "TLS ok")), \
                patch.object(guard, "vpn_connected_since", side_effect=AssertionError("logging is disabled")):
            self.assertTrue(guard.wait_for_vpn(0))

    def test_firewall_cleanup_preserves_docker_and_unrelated_policies(self):
        snapshot = """*filter
:INPUT ACCEPT [0:0]
:OUTPUT DROP [0:0]
:DOCKER - [0:0]
:amnvpn.OUTPUT - [0:0]
-A OUTPUT -j amnvpn.OUTPUT
-A FORWARD -j DOCKER
-A amnvpn.OUTPUT -j REJECT
COMMIT
"""
        commands = firewall_cleanup(snapshot, "iptables")
        self.assertEqual(len(commands), 3)
        self.assertEqual(commands[0], ["iptables", "-w", "5", "-t", "filter", "-D", "OUTPUT", "-j", "amnvpn.OUTPUT"])
        self.assertTrue(all("DOCKER" not in command and "-P" not in command for command in commands))

    def test_builtin_firewall_chains_cannot_be_removed(self):
        with self.assertRaises(ValueError):
            firewall_cleanup("*filter\n:amnvpn.OUTPUT DROP [0:0]\nCOMMIT", "iptables")


if __name__ == "__main__":
    unittest.main()
