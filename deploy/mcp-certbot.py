import ipaddress
import os
import shutil
import signal
import ssl
import subprocess
import sys
import tempfile
import time
from datetime import datetime, timezone
from pathlib import Path

from cryptography import x509


CERTIFICATE = "fullchain.pem"
PRIVATE_KEY = "privkey.pem"
FILES = (CERTIFICATE, PRIVATE_KEY)
RENEW_INTERVAL = 12 * 60 * 60
RETRY_INTERVAL = 15 * 60


def usable_bundle(directory, public_ip):
    try:
        certificate = directory / CERTIFICATE
        leaf = x509.load_pem_x509_certificate(certificate.read_bytes())
        names = leaf.extensions.get_extension_for_class(x509.SubjectAlternativeName).value
        now = datetime.now(timezone.utc)
        if public_ip not in names.get_values_for_type(x509.IPAddress):
            return False
        if not leaf.not_valid_before_utc <= now < leaf.not_valid_after_utc:
            return False
        ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER).load_cert_chain(certificate, directory / PRIVATE_KEY)
        return True
    except (OSError, ValueError, x509.ExtensionNotFound):
        return False


def publish(lineage, directory, public_ip):
    if not usable_bundle(lineage, public_ip):
        return False
    files = {name: (lineage / name).read_bytes() for name in FILES}
    directory.mkdir(parents=True, exist_ok=True)
    current = directory / "current"
    previous = current.resolve() if current.is_symlink() else None
    if usable_bundle(directory, public_ip) and all((directory / name).read_bytes() == data for name, data in files.items()):
        return True

    generation = Path(tempfile.mkdtemp(prefix="bundle-", dir=directory))
    try:
        for name, data in files.items():
            path = generation / name
            path.write_bytes(data)
            path.chmod(0o600)
            (generation / f"next-{name}").symlink_to(Path("current") / name)
        # Publish both PEM files by switching the directory pointer once.
        pending = generation / "next"
        pending.symlink_to(generation.name)
        pending.replace(current)
    except OSError:
        shutil.rmtree(generation)
        raise

    # Emit change events for the file names registered with Spring's file watcher.
    for name in FILES:
        (generation / f"next-{name}").replace(directory / name)
    for old in directory.glob("bundle-*"):
        if old not in {generation, previous}:
            shutil.rmtree(old)
    print(f"Published MCP TLS certificate for {public_ip}", flush=True)
    return True


def refresh(lineage, directory, public_ip, cert_name):
    try:
        if publish(lineage, directory, public_ip):
            args = ["renew", "--cert-name", cert_name, "--no-random-sleep-on-renew"]
        else:
            args = ["certonly", "--standalone", "--cert-name", cert_name, "--ip-address", str(public_ip),
                    "--required-profile", "shortlived", "--agree-tos", "--register-unsafely-without-email",
                    "--keep-until-expiring"]
        result = subprocess.run(["certbot", "--non-interactive", *args], timeout=150)
        published = publish(lineage, directory, public_ip)
        return result.returncode == 0 and published
    except (OSError, subprocess.TimeoutExpired) as error:
        print(f"MCP certificate maintenance will retry: {type(error).__name__}", file=sys.stderr, flush=True)
        return False


def main():
    os.umask(0o077)
    public_ip = ipaddress.IPv4Address(os.environ["MCP_PUBLIC_IP"])
    directory = Path("/tls") / str(public_ip)
    if sys.argv[1:] == ["health"]:
        return 0 if usable_bundle(directory, public_ip) else 1
    cert_name = f"bridge-mcp-{public_ip}"
    lineage = Path("/etc/letsencrypt/live") / cert_name
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
    while True:
        success = refresh(lineage, directory, public_ip, cert_name)
        time.sleep(RENEW_INTERVAL if success else RETRY_INTERVAL)


if __name__ == "__main__":
    sys.exit(main())
