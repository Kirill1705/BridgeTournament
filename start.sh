#!/usr/bin/env bash
set -euo pipefail

# Production lives on the VPS; deploy the current main through GitHub Actions.
gh workflow run ci-cd.yml --repo Kirill1705/BridgeTournament --ref main
