#!/usr/bin/python3
"""Restore the desktop VPN and BridgeTournament polling after network failures."""

import argparse
import configparser
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
import fcntl
import json
import os
from pathlib import Path
import re
import signal
import socket
import subprocess
import time


CONTAINER = "bridgetournament-prod-app-1"
VPN_UNIT = "amnezia-bridge-vpn.service"
SYSTEM_VPN_UNIT = "AmneziaVPN.service"
PREFLIGHT_ACTION = "org.local.bridge-vpn-guard.check-restart"
RESET_ACTION = "org.local.bridge-vpn-guard.check-network-reset"
RESET_UNIT = "bridge-vpn-network-reset.service"
IPC_SOCKET = "/tmp/local:AmneziaVpnIpcInterface"
VPN_ROOT = Path("/opt/AmneziaVPN/client")
VPN_CONFIG = Path.home() / ".config/AmneziaVPN.ORG/AmneziaVPN.conf"
STATE_DIR = Path.home() / ".local/state/bridge-vpn-guard"
SLEEP_STATE = STATE_DIR / "sleep.json"
COOLDOWN = 180
FAILURES_REQUIRED = 2
BOT_RECOVERY_GRACE = 300
BOT_FAILURES_REQUIRED = 3
BOT_RESTART_COOLDOWN = 900
# Allow normal retry gaps, but do not combine unrelated outages indefinitely.
POLLING_EVIDENCE_TTL = 300
NETWORK_ERROR = re.compile(
    r"Caused by: (?:java\.net\.(?:UnknownHostException|SocketTimeoutException|"
    r"ConnectException|NoRouteToHostException|SocketException)|"
    r"javax\.net\.ssl\.(?:SSLException|SSLHandshakeException|SSLProtocolException))"
)
BACKOFF = re.compile(r"GetUpdates Request, retrying in (\d+) millis")
LOG_HEADER = re.compile(r"^\S+\s+(?:TRACE|DEBUG|INFO|WARN|ERROR)\s")


def log(message):
    print(message, flush=True)


def sleep_state():
    try:
        state = json.loads(SLEEP_STATE.read_text())
    except (FileNotFoundError, json.JSONDecodeError):
        return {}
    boot = Path("/proc/sys/kernel/random/boot_id").read_text().strip()
    if state.get("boot") != boot:
        SLEEP_STATE.unlink(missing_ok=True)
        return {}
    return state


def run(args, timeout=12):
    try:
        return subprocess.run(args, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return subprocess.CompletedProcess(args, 124, "", "command timed out")


def container_info():
    result = run([
        "/usr/bin/docker", "inspect", "--format",
        '{{.Id}} {{.State.Status}} {{.State.StartedAt}}', CONTAINER,
    ])
    if result.returncode:
        raise RuntimeError("Cannot inspect the configured bot container")
    identity, status, started = result.stdout.strip().split()
    return identity, status, started


def probe(status):
    """Check real TLS on the host, and DNS plus TCP inside the bot container."""
    host = run([
        "/usr/bin/curl", "--noproxy", "*", "--silent", "--show-error",
        "--connect-timeout", "4", "--max-time", "6", "--output", "/dev/null",
        "https://api.telegram.org/",
    ], timeout=8)
    if host.returncode:
        return False, f"host Telegram HTTPS failed (curl exit {host.returncode})"
    if status == "running":
        container = run([
            "/usr/bin/docker", "exec", CONTAINER, "timeout", "8", "bash", "-c",
            "getent ahostsv4 api.telegram.org >/dev/null && "
            "exec 3<>/dev/tcp/api.telegram.org/443",
        ], timeout=10)
        if container.returncode:
            return False, "bot container Telegram DNS/TCP failed"
    return True, "Telegram HTTPS and bot container DNS/TCP are reachable"


def internet_reachable():
    """Never disrupt a working VPN because only Telegram or Docker is down."""
    def reachable(url):
        result = run([
            "/usr/bin/curl", "--noproxy", "*", "--silent", "--show-error",
            "--connect-timeout", "3", "--max-time", "5", "--output", "/dev/null",
            url,
        ], timeout=7)
        return result.returncode == 0

    # One endpoint uses an IP, so a broken DNS server alone does not tear down VPN.
    with ThreadPoolExecutor(max_workers=3) as executor:
        return any(executor.map(reachable, [
            "https://1.1.1.1/cdn-cgi/trace", "https://www.gstatic.com/generate_204",
            "https://chatgpt.com/",
        ]))


def parse_polling_failure(text, started, now):
    """Associate a retry with its own network exception, ignoring old process logs."""
    try:
        process_started = datetime.fromisoformat(started.replace("Z", "+00:00")).timestamp()
    except ValueError:
        return None
    latest = None
    current = None
    for row in text.splitlines():
        stamp, separator, message = row.partition(" ")
        if not separator:
            continue
        try:
            moment = datetime.fromisoformat(stamp.replace("Z", "+00:00")).timestamp()
        except ValueError:
            continue
        if moment <= process_started or not now - 60 <= moment <= now:
            continue
        if LOG_HEADER.search(message):
            current = None
        match = BACKOFF.search(message)
        if match:
            current = {"stamp": stamp, "time": moment, "delay": int(match.group(1))}
        if current is not None and NETWORK_ERROR.search(message):
            if latest is None or current["time"] > latest["time"]:
                latest = current
    return latest


def polling_backoff(started, now):
    """Read recent polling evidence; no Telegram requests or process restarts."""
    result = run([
        "/usr/bin/docker", "logs", "--timestamps", "--tail", "240",
        "--since", str(int(now - 60)), CONTAINER,
    ])
    if result.returncode:
        return None
    return parse_polling_failure(result.stdout + "\n" + result.stderr, started, now)


def clear_polling_evidence(state):
    for key in ("polling_since", "polling_last_time", "polling_last_stamp", "polling_failures"):
        state.pop(key, None)


def clear_bot_evidence(state):
    clear_polling_evidence(state)
    state.pop("container_failure_since", None)
    state.pop("container_failures", None)


def polling_restart_needed(state, failure, now):
    if not failure:
        if now - state.get("polling_last_time", now) > POLLING_EVIDENCE_TTL:
            clear_polling_evidence(state)
        return False
    # Re-reading the same log event is not another failed polling attempt.
    if failure["stamp"] == state.get("polling_last_stamp"):
        return False
    if not now - 60 <= failure["time"] <= now:
        return False
    # A low retry delay means a fresh retry cycle, not a continuously stuck poller.
    if failure["delay"] < 15000:
        clear_polling_evidence(state)
        return False
    if failure["time"] - state.get("polling_last_time", failure["time"]) > POLLING_EVIDENCE_TTL:
        clear_polling_evidence(state)
    state.setdefault("polling_since", max(failure["time"], state.get("network_recovered_at", 0)))
    state["polling_last_stamp"] = failure["stamp"]
    state["polling_last_time"] = failure["time"]
    state["polling_failures"] = state.get("polling_failures", 0) + 1
    return (now - state["polling_since"] >= BOT_RECOVERY_GRACE
            and state["polling_failures"] >= BOT_FAILURES_REQUIRED
            and now - state.get("last_bot_restart", 0) >= BOT_RESTART_COOLDOWN)


def decide(state, healthy, backoff, now, internet_available=False, container_issue=False):
    """Choose one bounded recovery action; mutate only the small local state."""
    if healthy:
        state["failures"] = 0
        state["vpn_failures"] = 0
        state.pop("vpn_retry_pending", None)
        state.pop("vpn_recovery_failures", None)
        state.pop("container_failure_since", None)
        state.pop("container_failures", None)
        if state.get("outage", False):
            state["network_recovered_at"] = now
            clear_polling_evidence(state)
        state["outage"] = False
        if polling_restart_needed(state, backoff, now):
            return "restart_bot"
        return "none"
    clear_polling_evidence(state)
    state["failures"] = state.get("failures", 0) + 1
    state["outage"] = True
    if internet_available and not state.get("vpn_retry_pending"):
        state["vpn_failures"] = 0
        if container_issue:
            state.setdefault("container_failure_since", now)
            state["container_failures"] = state.get("container_failures", 0) + 1
            if (now - state["container_failure_since"] >= BOT_RECOVERY_GRACE
                    and state["container_failures"] >= BOT_FAILURES_REQUIRED
                    and now - state.get("last_bot_restart", 0) >= BOT_RESTART_COOLDOWN):
                return "restart_bot"
        else:
            state.pop("container_failure_since", None)
            state.pop("container_failures", None)
        return "none"
    state.pop("container_failure_since", None)
    state.pop("container_failures", None)
    state["vpn_failures"] = state.get("vpn_failures", 0) + 1
    if state["vpn_failures"] >= FAILURES_REQUIRED:
        failures = min(max(state.get("vpn_recovery_failures", 0) - 1, 0), 3)
        cooldown = min(COOLDOWN * (2 ** failures), 900)
        if now - state.get("last_vpn_restart", 0) >= cooldown:
            return "reconnect_vpn"
    return "none"


def vpn_pids():
    candidates = {}
    for entry in Path("/proc").glob("[0-9]*"):
        try:
            if entry.stat().st_uid != os.getuid():
                continue
            if (entry / "exe").resolve() != VPN_ROOT / "bin/AmneziaVPN":
                continue
            status = (entry / "status").read_text()
            parent = int(re.search(r"^PPid:\s+(\d+)", status, re.M).group(1))
            candidates[int(entry.name)] = parent
        except (PermissionError, FileNotFoundError, ProcessLookupError):
            continue
    return [pid for pid, parent in candidates.items() if parent not in candidates]


def restart_authorized():
    # Unprivileged callers cannot submit non-empty Polkit action details.
    # This harmless action is granted by the same rule as the scoped unit restart.
    result = run([
        "/usr/bin/pkcheck", "--action-id", PREFLIGHT_ACTION,
        "--process", str(os.getpid()),
    ])
    if result.returncode:
        return False
    result = run([
        "/usr/bin/pkcheck", "--action-id", RESET_ACTION,
        "--process", str(os.getpid()),
    ])
    return result.returncode == 0


def physical_network_ready():
    devices = run([
        "/usr/bin/env", "LC_ALL=C", "/usr/bin/nmcli", "--terse", "--fields",
        "DEVICE,TYPE,STATE", "device", "status",
    ])
    if devices.returncode:
        return False
    physical = set()
    for row in devices.stdout.splitlines():
        fields = row.split(":", 2)
        if len(fields) == 3:
            device, kind, state = fields
            if kind in ("wifi", "ethernet", "gsm", "cdma") and state.startswith("connected"):
                physical.add(device)
    routes = run(["/usr/sbin/ip", "-json", "route", "show", "default"])
    if routes.returncode:
        return False
    try:
        return any(route.get("dev") in physical for route in json.loads(routes.stdout))
    except (json.JSONDecodeError, TypeError):
        return False


def ipc_ready():
    try:
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as connection:
            connection.settimeout(0.5)
            connection.connect(IPC_SOCKET)
        return True
    except OSError:
        return False


def vpn_connected_since(since):
    result = run([
        "/usr/bin/journalctl", "--user", "--unit", VPN_UNIT, "--since", f"@{since}",
        "--no-pager", "--output", "cat", "--grep", "Connection state:",
    ])
    states = re.findall(r"Connection state: '([^']+)'", result.stdout)
    return bool(states) and states[-1] == "Connected"


def wait_for_vpn(since):
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        # The client may disable connection-state logging. A newly created live
        # tunnel plus real TLS is authoritative; a log line alone is insufficient.
        tunnel = run(["/usr/sbin/ip", "-json", "link", "show", "dev", "tun2"])
        try:
            active = tunnel.returncode == 0 and any("UP" in link.get("flags", []) for link in json.loads(tunnel.stdout))
        except (json.JSONDecodeError, TypeError):
            active = False
        if active:
            healthy, reason = probe("restarting")
            if healthy:
                return True
        time.sleep(2)
    log("VPN did not establish a verified connection within 60 seconds; see its journal")
    return False


def stop_vpn_client():
    stopped = run(["/usr/bin/systemctl", "--user", "stop", VPN_UNIT], timeout=30)
    if stopped.returncode:
        log("Could not stop the managed VPN client; recovery aborted")
        return False
    for pid in vpn_pids():
        try:
            os.kill(pid, signal.SIGTERM)
        except ProcessLookupError:
            pass
    deadline = time.monotonic() + 8
    while vpn_pids() and time.monotonic() < deadline:
        time.sleep(0.25)
    for pid in vpn_pids():
        try:
            os.kill(pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
    deadline = time.monotonic() + 3
    while vpn_pids() and time.monotonic() < deadline:
        time.sleep(0.1)
    return not vpn_pids()


def reset_vpn_network():
    # This unit is root-owned and only removes Amnezia's own network state.
    result = run([
        "/usr/bin/systemctl", "--no-ask-password", "start", RESET_UNIT,
    ], timeout=125)
    if result.returncode:
        log("Amnezia network cleanup failed; no new client will be launched. See " + RESET_UNIT)
        return False
    return True


def reconnect_vpn():
    # Do not tear down a working connection before checking the required permission.
    if not restart_authorized():
        log("VPN left untouched: scoped service restart/network reset permission is missing")
        log("Install scripts/vpn-guard/install-system.sh once from a local terminal")
        return False
    if not physical_network_ready():
        log("Physical network is unavailable; postponing VPN recovery without changing Wi-Fi")
        return False
    if not stop_vpn_client() or not reset_vpn_network():
        return False
    if not internet_reachable():
        log("Ordinary internet is still unavailable after cleanup; VPN startup postponed")
        return False
    deadline = time.monotonic() + 15
    while not ipc_ready():
        if time.monotonic() >= deadline:
            log("System Amnezia IPC is not ready; client launch aborted")
            return False
        time.sleep(0.5)
    since = int(time.time())
    result = run(["/usr/bin/systemctl", "--user", "start", VPN_UNIT], timeout=30)
    if result.returncode == 0:
        log("Amnezia network state cleaned up; client started; verifying connection")
        if wait_for_vpn(since):
            return True
    # A failed Preparing/Connecting attempt must not leave DNS/firewall/routes
    # pointing into a dead tunnel until the next attempt or a laptop reboot.
    if stop_vpn_client() and reset_vpn_network():
        log(f"Failed VPN attempt stopped and cleaned up; ordinary internet reachable={internet_reachable()}")
    return False


def restart_bot(state, backoff, now):
    log("Last-resort bot restart: persistent polling or container connectivity failures after the recovery grace period")
    state["outage"] = True
    state["last_bot_restart"] = now
    save_state(state)
    result = run(["/usr/bin/docker", "restart", "--time", "20", CONTAINER], timeout=35)
    if result.returncode:
        log("Bot restart failed; recovery remains pending")
        return False
    state["outage"] = False
    clear_bot_evidence(state)
    state["handled_backoff"] = backoff["stamp"] if backoff else ""
    log("Bot restarted; PostgreSQL was not restarted")
    return True


def launch_vpn():
    config = configparser.ConfigParser(interpolation=None)
    config.read(VPN_CONFIG)
    index = config.getint("Servers", "defaultServerIndex", fallback=-1)
    if index < 0:
        raise RuntimeError("No default Amnezia VPN server is configured")
    # --connect toggles the connection, so do not combine it with autoConnect.
    auto_connect = config.getboolean("Conf", "autoConnect", fallback=False)
    arguments = [] if auto_connect else ["--connect", str(index)]
    environment = os.environ.copy()
    environment["QT_QPA_PLATFORM"] = "xcb"
    environment["LD_LIBRARY_PATH"] = f"{VPN_ROOT}/lib:{VPN_ROOT}"
    environment["QML_IMPORT_PATH"] = str(VPN_ROOT / "qml")
    environment["QML2_IMPORT_PATH"] = str(VPN_ROOT / "qml")
    environment["QT_PLUGIN_PATH"] = str(VPN_ROOT / "plugins")
    environment["QT_QPA_PLATFORM_PLUGIN_PATH"] = str(VPN_ROOT / "plugins/platforms")
    environment["QTWEBENGINEPROCESS_PATH"] = str(VPN_ROOT / "bin/QtWebEngineProcess")
    environment["QTDIR"] = str(VPN_ROOT)
    log(f"Launching Amnezia with selected server index {index}")
    executable = str(VPN_ROOT / "bin/AmneziaVPN")
    os.execve(executable, [executable, *arguments], environment)


def save_state(state):
    temporary = STATE_DIR / "state.tmp"
    temporary.write_text(json.dumps(state))
    temporary.replace(STATE_DIR / "state.json")


def check(force=False):
    STATE_DIR.mkdir(parents=True, exist_ok=True, mode=0o700)
    pending = sleep_state()
    if pending:
        if force and pending.get("phase") == "failed":
            SLEEP_STATE.unlink(missing_ok=True)
        else:
            if force:
                log("Sleep recovery is pending; see bridge-vpn-resume.service before reconnecting")
            return not force
    with (STATE_DIR / "lock").open("w") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return False
        path = STATE_DIR / "state.json"
        try:
            state = json.loads(path.read_text())
        except (FileNotFoundError, json.JSONDecodeError):
            state = {}
        boot = Path("/proc/sys/kernel/random/boot_id").read_text().strip()
        identity, status, started = container_info()
        if state.get("boot") != boot or state.get("container") != identity:
            state = {"boot": boot, "container": identity}
        if state.get("started") != started:
            clear_bot_evidence(state)
            state["outage"] = False
            state["started"] = started
        if status not in ("running", "restarting"):
            if state.get("status") != status:
                log(f"Bot container is {status}; automatic recovery is paused")
            state.update(status=status, failures=0, vpn_failures=0, outage=False)
            clear_bot_evidence(state)
            save_state(state)
            return not force
        state["status"] = status
        now = time.time()
        healthy, reason = probe(status)
        backoff = polling_backoff(started, now) if healthy and status == "running" else None
        container_issue = reason == "bot container Telegram DNS/TCP failed"
        internet_available = healthy or container_issue or internet_reachable()
        action = "reconnect_vpn" if force else decide(
            state, healthy, backoff, now, internet_available, container_issue,
        )
        if force:
            state["outage"] = True
        success = True
        if not healthy and state.get("failures") == 1:
            log(f"First failed check: {reason}; general internet reachable={internet_available}")
        if action == "reconnect_vpn":
            # Record the attempt before acting, even if launching fails.
            state["last_vpn_restart"] = now
            state["vpn_retry_pending"] = True
            save_state(state)
            log(f"VPN recovery requested: {reason}")
            success = reconnect_vpn()
            if not success:
                state["vpn_recovery_failures"] = state.get("vpn_recovery_failures", 0) + 1
            if success:
                state.pop("vpn_retry_pending", None)
                state.pop("vpn_recovery_failures", None)
                identity, status, started = container_info()
                healthy, reason = probe(status)
                success = healthy
                if healthy:
                    decide(state, True, None, time.time())
                    log("VPN restored; allowing the bot to reconnect on its own without restarting")
        elif action == "restart_bot":
            success = restart_bot(state, backoff, now)
        if healthy and state.get("health") != "healthy":
            log(reason)
        state["health"] = "healthy" if healthy else "unhealthy"
        save_state(state)
        return success


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("check", "probe", "reconnect", "launch", "permissions"))
    action = parser.parse_args().action
    if action == "launch":
        launch_vpn()
    elif action == "permissions":
        authorized = restart_authorized()
        log(f"VPN restart preflight authorized={authorized}; no VPN changes were made")
        return 0 if authorized else 1
    elif action == "probe":
        identity, status, started = container_info()
        healthy, reason = probe(status)
        log(f"container={status}; healthy={healthy}; {reason}")
        return 0 if healthy else 1
    else:
        return 0 if check(force=action == "reconnect") else 1
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (OSError, RuntimeError, ValueError) as error:
        log(f"Guard failed ({type(error).__name__}); see service status")
        raise SystemExit(1)
