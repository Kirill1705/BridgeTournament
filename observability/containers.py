"""Run on the Docker host. Only aggregate values reach Alloy, never the Docker socket."""
import argparse
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import time


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True, timeout=20).strip()


def memory(value):
    match = re.fullmatch(r"([\d.]+)\s*([KMGT]?i?B)", value.split("/")[0].strip(), re.I)
    amount, suffix = match.groups()
    return int(float(amount) * 1024 ** "BKMGT".index(suffix[0].upper()))


def schedule(project, destination):
    directory = Path(__file__).resolve().parent
    if not re.fullmatch(r"[a-z0-9][a-z0-9_-]*", project) or destination.resolve() != directory / "stats":
        raise SystemExit("Expected the deployment project and its stats directory")
    if any(c in str(directory) for c in "\n\r%"):
        raise SystemExit("Unsupported cron directory")
    if project == "bridgetournament-vps" and directory == Path("/opt/bridge-tournament/observability"):
        timer = "bridge-container-stats.timer"
        if shutil.which("systemctl") and subprocess.run(
                ["systemctl", "is-active", "--quiet", timer], timeout=10).returncode == 0:
            print("Docker statistics scheduled with", timer)
            return
    if not shutil.which("crontab"):
        raise SystemExit("No active statistics timer or crontab. Install bridge-container-stats.timer on the VPS.")
    job = f"* * * * * cd {shlex.quote(str(directory))} && python3 containers.py {project} stats"
    result = subprocess.run(["crontab", "-l"], capture_output=True, text=True, timeout=10,
                            env=dict(os.environ, LC_ALL="C"))
    if result.returncode and not (result.returncode == 1 and result.stderr.startswith("no crontab for ")):
        raise SystemExit("Could not read the user's crontab, leaving it untouched")
    if job in result.stdout.splitlines():
        print("Docker statistics scheduled every minute")
        return
    existing = result.stdout
    if existing and not existing.endswith("\n"):
        existing += "\n"
    subprocess.run(["crontab", "-"], input=existing + job + "\n", text=True, check=True, timeout=10)
    print("Scheduled Docker statistics every minute for", project)


def collect(project, destination):
    ids = docker("ps", "-q", "--filter", "label=com.docker.compose.project=" + project).split()
    if not ids:
        raise SystemExit("No running containers in " + project)
    format_string = '{{.Id}} {{index .Config.Labels "com.docker.compose.service"}} {{.RestartCount}}'
    metadata = docker("inspect", "--format", format_string, *ids)
    services = {identifier[:12]: (service, restarts)
                for identifier, service, restarts in (row.split() for row in metadata.splitlines())}
    output = [f"bridge_containers_sample_time {int(time.time())}"]
    for row in docker("stats", "--no-stream", "--format", "{{json .}}", *ids).splitlines():
        item = json.loads(row)
        name, restarts = services[item["ID"][:12]]
        if not re.fullmatch("[a-zA-Z0-9_-]+", name):
            continue
        label = '{service="' + name + '"}'
        output.extend([f'bridge_container_bytes{label} {memory(item["MemUsage"])}',
                       f'bridge_container_cpu_percent{label} {float(item["CPUPerc"].rstrip("%"))}',
                       f'bridge_container_restarts{label} {int(restarts)}'])
    destination.mkdir(parents=True, exist_ok=True)
    temporary = destination / f".containers-{os.getpid()}"
    temporary.write_text("\n".join(output) + "\n")
    temporary.chmod(0o644)
    temporary.replace(destination / "containers.prom")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("project")
    parser.add_argument("destination", type=Path)
    parser.add_argument("--schedule", action="store_true", help="Ensure a per-minute VPS snapshot in the deploy user's cron")
    args = parser.parse_args()
    collect(args.project, args.destination)
    if args.schedule:
        schedule(args.project, args.destination)
