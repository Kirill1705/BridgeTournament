"""Install only BridgeTournament resources. Secrets are never printed or written to generated JSON."""
import argparse
import base64
import json
import os
from pathlib import Path
import re
import sys
import time
import urllib.error
import urllib.request
from urllib.parse import quote, urlencode

import alerts
import dashboard

FOLDER = "bridge-monitoring"
CONTACT = "bridge-technical"
PROVISION = "/api/v1/provisioning"
LOCAL = "http://127.0.0.1:3300"


def config():
    result = {}
    local = Path(__file__).resolve().parents[1] / ".env.observability"
    if local.exists():
        for line in local.read_text().splitlines():
            key, _, value = line.partition("=")
            if key and not key.startswith("#"):
                result[key] = value.strip().strip("'\"")
    result.update(os.environ)
    return result


class Grafana:
    def __init__(self, settings, cloud):
        self.base = LOCAL
        if cloud:
            self.base = settings.get("GRAFANA_URL", "").rstrip("/")
            if not re.fullmatch(r"https://[a-zA-Z0-9-]+\.grafana\.net", self.base) or not settings.get("GRAFANA_SERVICE_TOKEN"):
                sys.exit("Set GRAFANA_URL and GRAFANA_SERVICE_TOKEN")
            self.auth = "Bearer " + settings["GRAFANA_SERVICE_TOKEN"]
        else:
            credential = ("admin:" + settings["LOCAL_GRAFANA_PASSWORD"]).encode()
            self.auth = "Basic " + base64.b64encode(credential).decode()
        self.http = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())

    def call(self, endpoint, data=None, method="GET", missing=False):
        headers = {"Authorization": self.auth, "Content-Type": "application/json"}
        body = json.dumps(data).encode() if data is not None else None
        request = urllib.request.Request(self.base + endpoint, body, headers, method=method)
        try:
            with self.http.open(request, timeout=15) as result:
                return json.loads(result.read() or b"{}")
        except urllib.error.HTTPError as error:
            if missing and error.code == 404:
                return None
            sys.exit(f"Grafana {method} {endpoint} failed with HTTP {error.code}")

    def upsert(self, path, item, exists):
        self.call(PROVISION + path + ("/" + item["uid"] if exists else ""), item, "PUT" if exists else "POST")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def managed_source(sources, kind, uid):
    candidates = [s for s in sources if s["type"] == kind and
                  (s["uid"] == uid if uid else s["name"].startswith("grafanacloud-"))]
    if not uid:
        # Usage, alert history and insights may use the same source types.
        default = {"prometheus": "grafanacloud-prom", "loki": "grafanacloud-logs"}[kind]
        candidates = [s for s in candidates if s["uid"] == default] or candidates
    return candidates[0] if len(candidates) == 1 else None


def wait_for_production(api, uid):
    # An old sample from before a restart must not make a release look healthy.
    started = time.time()
    series = 'up{project="bridge",bridge_env="prod",job="bridge"}'
    query = urlencode({"query": f"timestamp({series}) and ({series} == 1)"})
    endpoint = "/api/datasources/proxy/uid/" + quote(uid, safe="") + "/api/v1/query?" + query
    print("Waiting for a new successful production scrape in Grafana Cloud...", flush=True)
    for attempt in range(16):
        if attempt:
            time.sleep(8)
        try:
            samples = api.call(endpoint)["data"]["result"]
        except (urllib.error.URLError, ConnectionError, TimeoutError):
            continue
        if any(float(sample["value"][1]) >= started for sample in samples):
            print("Verified live production Spring Boot metrics.")
            return
    sys.exit("No fresh production metrics. Check bridge-telemetry Alloy logs and Cloud write settings.")


def provision(settings, cloud, sync_only, verify_prod=False):
    api = Grafana(settings, cloud)
    environments = (["prod", "dev"] if sync_only else ["dev", "prod"]) if cloud else ["dev", "lab"]
    for attempt in range(45):
        try:
            api.call("/api/health")
            break
        except (urllib.error.URLError, ConnectionError):
            if attempt == 44:
                sys.exit("Grafana did not start")
            time.sleep(2)

    sources = api.call("/api/datasources")
    def source(kind, local_uid):
        uid = settings.get("GRAFANA_" + kind.upper() + "_UID") if cloud else local_uid
        match = managed_source(sources, kind, uid)
        if not match:
            sys.exit(f"Select the data source with GRAFANA_{kind.upper()}_UID")
        return {"uid": match["uid"], "type": kind}

    prom = source("prometheus", "bridge-prom")
    loki = source("loki", "bridge-logs")
    if verify_prod:
        wait_for_production(api, prom["uid"])
    if api.call("/api/folders/" + FOLDER, missing=True) is None:
        api.call("/api/folders", {"uid": FOLDER, "title": "BridgeTournament"}, "POST")
    board = dashboard.dashboard(prom, loki, environments)
    installed = api.call("/api/dashboards/db", dict(folderUid=FOLDER, dashboard=board, overwrite=True), "POST")
    print("BridgeTournament", api.base + installed["url"])
    contacts = api.call(PROVISION + "/contact-points")
    receiver = next((entry["name"] for entry in contacts if entry.get("uid") == CONTACT), None)
    if not sync_only and settings.get("ALERT_TELEGRAM_BOT_TOKEN") and settings.get("ALERT_TELEGRAM_CHAT_ID"):
        chat = settings["ALERT_TELEGRAM_CHAT_ID"]
        if not re.fullmatch(r"-?\d+", chat):
            sys.exit("Expected a numeric ALERT_TELEGRAM_CHAT_ID")
        message = ('{{ if eq .Status "firing" }}⚠️ Сработало{{ else }}✅ Восстановлено{{ end }} · BridgeTournament\n'
                   '{{ range .Alerts }}{{ .Labels.alertname }}\n{{ end }}')
        contact = dict(uid=CONTACT, name=CONTACT, type="telegram", disableResolveMessage=False,
                       settings={"bottoken": settings["ALERT_TELEGRAM_BOT_TOKEN"], "chatid": chat,
                                 "message": message, "parse_mode": "None"})
        api.upsert("/contact-points", contact, receiver is not None)
        receiver = CONTACT
    if cloud and not receiver:
        sys.exit("Set the alert bot and recipient locally, then provision the contact point first")
    existing = {entry["uid"] for entry in api.call(PROVISION + "/alert-rules")}
    # A developer connecting their laptop first must not trigger "production offline".
    for env in (["dev"] if cloud and not sync_only else environments):
        for spec in alerts.rules(env):
            item = alerts.rule(env, spec, prom, FOLDER, receiver)
            api.upsert("/alert-rules", item, item["uid"] in existing)
        print(env, "rules:", len(alerts.rules(env)), "destination:", receiver or "local Grafana only")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--cloud", action="store_true")
    parser.add_argument("--sync-only", action="store_true", help="Keep the contact point that is already provisioned")
    parser.add_argument("--verify-prod", action="store_true", help="Wait for a live VPS sample before provisioning")
    options = parser.parse_args()
    if options.verify_prod and not (options.cloud and options.sync_only):
        parser.error("--verify-prod requires --cloud --sync-only")
    provision(config(), options.cloud, options.sync_only, options.verify_prod)
