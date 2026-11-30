#!/usr/bin/env python3
"""Apply the configured public profile to a Telegram bot verified by its username."""

import argparse
from http.client import HTTPSConnection, HTTPException
import json
import os
from pathlib import Path
from time import sleep


TOKEN_KEY = 'TELEGRAM_BOT_TOKEN'
FIELDS = {
    'name': ('getMyName', 'setMyName'),
    'description': ('getMyDescription', 'setMyDescription'),
    'short_description': ('getMyShortDescription', 'setMyShortDescription'),
}


def read_token(env_file):
    if env_file is None:
        return os.environ.get(TOKEN_KEY)
    for line in env_file.read_text(encoding='utf-8').splitlines():
        key, _, value = line.partition('=')
        if key.strip() == TOKEN_KEY:
            return value.strip().strip('"\'')
    return None


def call(token, method, parameters=None):
    for attempt in range(3):
        connection = HTTPSConnection('api.telegram.org', timeout=12)
        try:
            connection.request('POST', f'/bot{token}/{method}', json.dumps(parameters or {}),
                               {'Content-Type': 'application/json'})
            response = connection.getresponse()
            payload = json.loads(response.read())
            if not payload.get('ok'):
                raise SystemExit(f'{method} failed with HTTP {response.status}')
            return payload['result']
        except (OSError, HTTPException, ValueError) as error:
            if attempt == 2:
                raise SystemExit(f'{method} failed: {type(error).__name__}') from None
        finally:
            connection.close()
        sleep(.5)


def main():
    profiles = json.loads(Path(__file__).with_name('telegram-profiles.json').read_text(encoding='utf-8'))
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('profile', choices=profiles)
    parser.add_argument('--env-file', type=Path, help=f'Read {TOKEN_KEY} from this file')
    arguments = parser.parse_args()
    token = read_token(arguments.env_file)
    if not token:
        raise SystemExit(f'Set {TOKEN_KEY} or pass --env-file')

    profile = profiles[arguments.profile]
    username = call(token, 'getMe')['username']
    if username.casefold() != profile['username'].casefold():
        raise SystemExit(f'Expected @{profile["username"]}, but the token belongs to @{username}')
    for field, (getter, setter) in FIELDS.items():
        if field not in profile or call(token, getter)[field] == profile[field]:
            continue
        call(token, setter, {field: profile[field]})
        if call(token, getter)[field] != profile[field]:
            raise SystemExit(f'Telegram did not apply {field} for @{username}')
        print(f'Updated {field} for @{username}', flush=True)
    print(f'Verified {arguments.profile} profile for @{username}')


if __name__ == '__main__':
    main()
