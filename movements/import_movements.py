#!/usr/bin/env python3
"""Validate Howell JSON files and optionally import them via Docker psql (local/SSH)."""

import argparse
import json
from pathlib import Path
import shlex
import subprocess
import sys


def validate(data):
    if not isinstance(data, dict) or data.get("type") != "howell":
        raise ValueError("type must be howell")
    pairs = data.get("pairs")
    rounds = data.get("rounds")
    if type(pairs) is not int or pairs < 2 or pairs % 2:
        raise ValueError("pairs must be a positive even number >= 2")
    if type(rounds) is not int or rounds < 1:
        raise ValueError("rounds must be a positive integer")
    body = data.get("body")
    if not isinstance(body, list) or len(body) != rounds * (pairs // 2):
        raise ValueError("body must contain pairs/2 meetings per round")
    opponents = set()
    played_sets = set()
    round_pairs = set()
    round_sets = set()
    repeated_opponents = False
    for index, node in enumerate(body):
        if not isinstance(node, list) or len(node) != 3 or any(type(n) is not int for n in node):
            raise ValueError(f"meeting {index}: expected three integers [NS, EW, board set]")
        ns = node[0]
        ew = node[1]
        board_set = node[2]
        round_number = index // (pairs // 2) + 1
        if not 1 <= ns <= pairs or not 1 <= ew <= pairs or ns == ew:
            raise ValueError(f"meeting {index}: invalid pair numbers")
        if not 1 <= board_set <= rounds:
            raise ValueError(f"meeting {index}: invalid board set")
        opponent_key = tuple(sorted((ns, ew)))
        repeated_opponents |= opponent_key in opponents
        opponents.add(opponent_key)
        if (round_number, board_set) in round_sets:
            raise ValueError(f"meeting {index}: board set at two tables in one round")
        round_sets.add((round_number, board_set))
        for pair in (ns, ew):
            if (round_number, pair) in round_pairs:
                raise ValueError(f"meeting {index}: pair at two tables in one round")
            round_pairs.add((round_number, pair))
            if (board_set, pair) in played_sets:
                raise ValueError(f"meeting {index}: pair plays a board set twice")
            played_sets.add((board_set, pair))
    return data, repeated_opponents


def load_movements(paths):
    movements = {}
    for path in paths:
        files = sorted(path.glob("*.json")) if path.is_dir() else [path]
        for file in files:
            try:
                data, repeated_opponents = validate(json.loads(file.read_text(encoding="utf-8")))
                if repeated_opponents:
                    print(f"{file}: warning: some opponents meet more than once", file=sys.stderr)
            except (ValueError, OSError) as error:
                raise ValueError(f"{file}: {error}") from error
            key = (data["type"], data["pairs"], data["rounds"])
            if key in movements:
                raise ValueError(f"duplicate movement key: {key}")
            movements[key] = data
    if not movements:
        raise ValueError("no movement files found")
    return movements


def expected_rows(movements):
    # The type is allowlisted and all body values have been checked to be integers.
    return ",\n".join(
        f"('howell', {data['pairs']}, {data['rounds']}, '{json.dumps(data['body'], separators=(',', ':'))}')"
        for data in movements.values()
    )


def import_sql(movements):
    return f"""
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '30s';
CREATE TEMP TABLE expected_movements (
    type text, pairs_count integer, rounds_count integer, body text,
    PRIMARY KEY (type, pairs_count, rounds_count)
) ON COMMIT DROP;
INSERT INTO expected_movements VALUES {expected_rows(movements)};
LOCK TABLE movements IN SHARE ROW EXCLUSIVE MODE;
DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM movements m JOIN expected_movements e
        USING (type, pairs_count, rounds_count)
        WHERE m.author_id IS NULL AND m.author_label IS NULL AND m.description IS NULL
        GROUP BY m.type, m.pairs_count, m.rounds_count HAVING count(*) > 1) THEN
        RAISE EXCEPTION 'Duplicate movement keys in DB; import cancelled';
    END IF;
END $$;
UPDATE movements m SET body = e.body FROM expected_movements e
WHERE m.type = e.type AND m.pairs_count = e.pairs_count AND m.rounds_count = e.rounds_count
    AND m.author_id IS NULL AND m.author_label IS NULL AND m.description IS NULL
    AND m.body::jsonb IS DISTINCT FROM e.body::jsonb;
INSERT INTO movements (id, type, pairs_count, rounds_count, body)
SELECT gen_random_uuid(), e.type, e.pairs_count, e.rounds_count, e.body
FROM expected_movements e WHERE NOT EXISTS (
    SELECT 1 FROM movements m WHERE m.type = e.type
        AND m.pairs_count = e.pairs_count AND m.rounds_count = e.rounds_count
        AND m.author_id IS NULL AND m.author_label IS NULL AND m.description IS NULL);
COMMIT;
"""


def verify_sql(movements):
    return f"""
WITH expected(type, pairs_count, rounds_count, body) AS (VALUES {expected_rows(movements)})
SELECT coalesce(json_agg(json_build_object('type', m.type, 'pairs', m.pairs_count,
    'rounds', m.rounds_count, 'body', m.body::json)), '[]')
FROM movements m JOIN expected e USING (type, pairs_count, rounds_count)
WHERE m.author_id IS NULL AND m.author_label IS NULL AND m.description IS NULL;
"""


def psql(args, sql):
    command = ["docker", "exec", "-i", args.container, "sh", "-c",
               'exec psql -X -qAt -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"']
    if args.ssh:
        ssh = ["ssh", "-o", "BatchMode=yes", "-o", "ConnectTimeout=15"]
        if args.ssh_config:
            ssh.extend(["-F", args.ssh_config])
        if args.ssh_control_path:
            ssh.extend(["-S", args.ssh_control_path])
        if args.known_hosts:
            ssh.extend(["-o", f"UserKnownHostsFile={args.known_hosts}"])
        command = ssh + [args.ssh, shlex.join(command)]
    result = subprocess.run(command, input=sql, text=True, capture_output=True, check=True)
    return result.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paths", nargs="*", type=Path, help="JSON files/directories; default: movements/howell")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--apply", action="store_true", help="import all files in one transaction, preserving existing UUIDs")
    mode.add_argument("--verify", action="store_true", help="compare DB contents to files without writing")
    parser.add_argument("--container", help="PostgreSQL Docker container (required for --apply/--verify)")
    parser.add_argument("--ssh", help="SSH target, for example bridge-deploy@example.org")
    parser.add_argument("--ssh-config", help="optional SSH configuration file (-F)")
    parser.add_argument("--ssh-control-path", help="reuse an authenticated SSH connection")
    parser.add_argument("--known-hosts", help="SSH known_hosts file; system defaults otherwise")
    args = parser.parse_args()
    if (args.apply or args.verify) and not args.container:
        parser.error("--container is required for database operations")
    try:
        movements = load_movements(args.paths or [Path(__file__).resolve().parent / "howell"])
        print(f"Validated {len(movements)} movements, {sum(len(m['body']) for m in movements.values())} meetings.")
        if args.apply:
            psql(args, import_sql(movements))
        if args.apply or args.verify:
            actual = json.loads(psql(args, verify_sql(movements)))
            restored = {(m["type"], m["pairs"], m["rounds"]): validate(m) for m in actual}
            if len(actual) != len(movements) or restored != movements:
                raise ValueError("DB verification failed: missing, duplicate or different movements")
            print(f"Verified {len(actual)} movements in {args.ssh or 'local Docker'}/{args.container}.")
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        print(getattr(error, "stderr", None) or str(error), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
