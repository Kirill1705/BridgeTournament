#!/usr/bin/python3
"""Remove only Amnezia network state, with the daemon stopped first."""

import argparse
from datetime import datetime
import os
from pathlib import Path
import shlex
import subprocess
import tempfile


PREFIX = "amnvpn."
SYSTEM_VPN_UNIT = "AmneziaVPN.service"


def firewall_cleanup(snapshot, executable):
    """Detach and remove only Amnezia chains from an iptables-save snapshot."""
    table = None
    chains = []
    rules = []
    for line in snapshot.splitlines():
        if line.startswith("*"):
            table = line[1:].strip()
        elif line == "COMMIT":
            table = None
        elif line.startswith(":"):
            declaration = line[1:].split()
            if table and declaration[0].startswith(PREFIX):
                if declaration[1] != "-":
                    raise ValueError("Refusing to remove a built-in firewall chain")
                chains.append((table, declaration[0]))
        elif table and line.startswith("-A "):
            rules.append((table, shlex.split(line)))
    commands = []
    for table, rule in rules:
        if rule[1].startswith(PREFIX):
            continue
        for option in ("-j", "--jump", "-g", "--goto"):
            if option in rule:
                index = rule.index(option)
                if index + 1 < len(rule) and rule[index + 1].startswith(PREFIX):
                    commands.append([executable, "-w", "5", "-t", table, "-D", *rule[1:]])
                    break
    for table, chain in chains:
        commands.append([executable, "-w", "5", "-t", table, "-F", chain])
    for table, chain in chains:
        commands.append([executable, "-w", "5", "-t", table, "-X", chain])
    return commands


def checked(args, timeout=30):
    return subprocess.run(args, capture_output=True, text=True, timeout=timeout, check=True)


def cleanup_system(restart=True, snapshot_dir=None):
    if os.geteuid() != 0:
        raise RuntimeError("System cleanup must be run through sudo or the system sleep unit")
    checked(["/usr/bin/systemctl", "stop", SYSTEM_VPN_UNIT], timeout=110)
    try:
        cleanup_network(snapshot_dir)
    except Exception:
        # A failed pre-sleep cleanup must not leave the daemon permanently stopped.
        checked(["/usr/bin/systemctl", "start", SYSTEM_VPN_UNIT])
        raise
    if restart:
        checked(["/usr/bin/systemctl", "start", SYSTEM_VPN_UNIT])
        print("Amnezia network state removed; VPN daemon ready for a manual connection", flush=True)
    else:
        print("Amnezia network state removed; VPN daemon remains stopped for sleep", flush=True)


def cleanup_network(snapshot_dir=None):
    if snapshot_dir is None:
        backup = Path(tempfile.mkdtemp(
            prefix="bridge-vpn-rescue-" + datetime.now().strftime("%Y%m%d-%H%M%S-"),
            dir="/var/tmp",
        ))
    else:
        backup = snapshot_dir
        backup.mkdir(parents=True, exist_ok=True, mode=0o700)
    print(f"Network snapshots: {backup}", flush=True)
    commands = []
    # Plan both address families before changing any firewall rules.
    for save, executable in (("iptables-save", "iptables"), ("ip6tables-save", "ip6tables")):
        snapshot = checked([f"/usr/sbin/{save}"]).stdout
        (backup / f"{save}.txt").write_text(snapshot)
        commands.extend(firewall_cleanup(snapshot, f"/usr/sbin/{executable}"))
    (backup / "routes.json").write_text(checked([
        "/usr/sbin/ip", "-json", "route", "show", "table", "all",
    ]).stdout)
    (backup / "rules.json").write_text(checked([
        "/usr/sbin/ip", "-json", "rule", "show",
    ]).stdout)
    (backup / "dns.txt").write_text(checked(["/usr/bin/resolvectl", "status"]).stdout)
    for command in commands:
        checked(command)
    print(f"Removed Amnezia firewall rules with {len(commands)} scoped operations", flush=True)
    interface = Path("/sys/class/net/tun2")
    if interface.exists():
        if not (interface / "tun_flags").exists():
            raise RuntimeError("tun2 is not a TUN device; refusing to remove it")
        checked(["/usr/bin/resolvectl", "revert", "tun2"])
        checked(["/usr/sbin/ip", "link", "delete", "dev", "tun2"])
    checked(["/usr/bin/resolvectl", "flush-caches"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--sleep", action="store_true")
    mode.add_argument("--recover", action="store_true")
    args = parser.parse_args()
    cleanup_system(restart=not args.sleep,
                   snapshot_dir=Path("/run/bridge-vpn-guard-last-sleep") if args.sleep else None)
