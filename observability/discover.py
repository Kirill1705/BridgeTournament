"""Fill nonsecret Cloud endpoints from the stack's managed data sources, where available."""
from pathlib import Path
import re
from urllib.parse import quote, urlparse

from provision import Grafana, config, managed_source


def write_endpoint(url, kind):
    address = urlparse(url)
    if not re.fullmatch(r"https://[a-zA-Z0-9.-]+\.grafana\.net", f"{address.scheme}://{address.netloc}"):
        return None
    if address.hostname.endswith(".internal.grafana.net"):
        return None
    if kind == "prometheus" and address.path.rstrip("/") in ("", "/api/prom", "/api/prom/push"):
        return f"https://{address.netloc}/api/prom/push"
    if kind == "loki" and address.path.rstrip("/") in ("", "/loki", "/loki/api/v1/push"):
        return f"https://{address.netloc}/loki/api/v1/push"
    return None


def discover():
    settings = config()
    api = Grafana(settings, True)
    sources = api.call("/api/datasources")
    path = Path(__file__).resolve().parents[1] / ".env.observability"
    text = path.read_text()
    for kind, prefix in [("prometheus", "METRICS"), ("loki", "LOGS")]:
        uid = settings.get("GRAFANA_" + kind.upper() + "_UID")
        source = managed_source(sources, kind, uid)
        if not source:
            print("Select the source in GRAFANA_" + kind.upper() + "_UID")
            continue
        login = str(source.get("basicAuthUser") or source.get("user") or "")
        if not login.isdigit() and not settings.get("GRAFANA_" + prefix + "_USER"):
            details = api.call("/api/datasources/uid/" + quote(source["uid"], safe=""))
            login = str(details.get("basicAuthUser") or details.get("user") or "")
        for suffix, value in [("URL", write_endpoint(source["url"], kind)), ("USER", login if login.isdigit() else None)]:
            key = "GRAFANA_" + prefix + "_" + suffix
            if settings.get(key):
                continue
            if not value:
                print("Enter manually from Cloud Portal:", key)
                continue
            text = re.sub(f"^{key}=$", key + "=" + value, text, flags=re.MULTILINE)
            print("Configured", key)
    path.write_text(text)


if __name__ == "__main__":
    discover()
