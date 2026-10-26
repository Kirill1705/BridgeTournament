#!/usr/bin/python3
"""Disconnect Amnezia before userspace freezes; reconnect after the network returns."""

import argparse
from contextlib import contextmanager
import fcntl
import json
from pathlib import Path
import subprocess
import time

import guard
from rescue_network import stop_desktop_client


RESUME_UNIT = "bridge-vpn-resume.service"
TIMER_UNIT = "bridge-vpn-guard.timer"
VPN_TUNNEL = Path("/sys/class/net/tun2")
WAITING_FOR_NETWORK = 75


def save_sleep(state):
    guard.STATE_DIR.mkdir(parents=True, exist_ok=True, mode=0o700)
    temporary = guard.SLEEP_STATE.with_suffix(".tmp")
    temporary.write_text(json.dumps(state))
    temporary.replace(guard.SLEEP_STATE)


@contextmanager
def guard_lock():
    with (guard.STATE_DIR / "lock").open("w") as lock:
        deadline = time.monotonic() + 15
        while True:
            try:
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                break
            except BlockingIOError:
                if time.monotonic() >= deadline:
                    raise RuntimeError("A manual guard command is still running; sleep preparation aborted")
                time.sleep(0.25)
        yield


def prepare():
    previous = guard.sleep_state()
    timer = guard.run(["/usr/bin/systemctl", "--user", "is-active", "--quiet", TIMER_UNIT])
    bot_running = False
    if timer.returncode == 0:
        try:
            identity, status, started = guard.container_info()
            bot_running = status in ("running", "restarting")
        except RuntimeError:
            pass
    state = {
        "boot": Path("/proc/sys/kernel/random/boot_id").read_text().strip(),
        "phase": "preparing",
        "resume_vpn": bool(previous.get("resume_vpn") or bot_running
                           or VPN_TUNNEL.exists()),
    }
    # Publish the pause before stopping any unit, so new timer checks cannot race us.
    save_sleep(state)
    stopped = guard.run([
        "/usr/bin/systemctl", "--user", "stop", RESUME_UNIT, "bridge-vpn-guard.service",
    ], timeout=40)
    if stopped.returncode:
        raise RuntimeError("Could not pause active VPN recovery before sleep")
    with guard_lock():
        stop_desktop_client()
        state["phase"] = "sleeping"
        save_sleep(state)
    guard.log(f"Sleep prepared: desktop client stopped; restore VPN after wake={state['resume_vpn']}")


def physical_network_ready():
    return guard.physical_network_ready()


def wait_for_network():
    deadline = time.monotonic() + 90
    stable_since = None
    while time.monotonic() < deadline:
        if physical_network_ready() and guard.internet_reachable():
            if stable_since is None:
                stable_since = time.monotonic()
            elif time.monotonic() - stable_since >= 5:
                return True
        else:
            stable_since = None
        time.sleep(2)
    guard.log("Waiting for physical network and ordinary HTTPS; VPN was not started. Retrying in 30 seconds")
    return False


def resume():
    state = guard.sleep_state()
    if not state:
        return 0
    if not state.get("resume_vpn"):
        guard.SLEEP_STATE.unlink(missing_ok=True)
        guard.log("Wake completed; VPN was inactive before sleep and remains inactive")
        return 0
    state["phase"] = "waiting"
    save_sleep(state)
    if not wait_for_network():
        return WAITING_FOR_NETWORK
    with guard_lock():
        state["phase"] = "connecting"
        save_sleep(state)
        guard.log("Physical network and ordinary HTTPS are stable; restoring VPN")
        if not guard.reconnect_vpn():
            state["phase"] = "failed"
            save_sleep(state)
            guard.log("VPN wake recovery failed; automatic restart loop paused. See the Amnezia journal")
            return 1
        try:
            bot_state = json.loads((guard.STATE_DIR / "state.json").read_text())
        except (FileNotFoundError, json.JSONDecodeError):
            bot_state = {}
        bot_state.update(failures=0, vpn_failures=0, outage=True)
        guard.save_state(bot_state)
        guard.SLEEP_STATE.unlink(missing_ok=True)
    # Use the existing checks to reset bot polling only if its container is running.
    guard.check()
    guard.log("VPN wake recovery verified; normal guard checks resumed")
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("prepare", "resume"))
    action = parser.parse_args().action
    if action == "prepare":
        prepare()
        return 0
    return resume()


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (OSError, RuntimeError, ValueError, subprocess.SubprocessError) as error:
        guard.log(f"Sleep recovery failed ({type(error).__name__}); see bridge-vpn-sleep.service and {RESUME_UNIT}")
        raise SystemExit(1)
