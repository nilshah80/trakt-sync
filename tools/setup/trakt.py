#!/usr/bin/env python3
"""Trakt device authorization and read-only checks; no history/scrobble writes."""

import argparse
from contextlib import contextmanager
import fcntl
import json
import os
from pathlib import Path
import re
import shlex
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


ROOT = Path(__file__).resolve().parents[2]
TOKEN_KEYS = ("TRAKT_ACCESS_TOKEN", "TRAKT_REFRESH_TOKEN", "TRAKT_TOKEN_CREATED_AT", "TRAKT_TOKEN_EXPIRES_IN")


def load_env(path):
    result = {}
    for number, raw in enumerate(path.read_text().splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("export "):
            line = line[7:]
        if "=" not in line:
            raise ValueError(f"Invalid .env assignment on line {number}")
        key, value = line.split("=", 1)
        key = key.strip()
        if not re.fullmatch(r"[A-Z][A-Z0-9_]*", key):
            raise ValueError(f"Invalid .env key on line {number}")
        values = shlex.split(value, comments=True, posix=True)
        if len(values) > 1:
            raise ValueError(f"Quote the .env value on line {number}")
        if key in result:
            raise ValueError(f"Duplicate .env key: {key}")
        result[key] = values[0] if values else ""
    return result


def required(config, key):
    value = config.get(key, "").strip()
    if not value:
        raise ValueError(f"Fill {key} in .env first")
    return value


class SameHostRedirects(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        target = urlsplit(newurl)
        if (target.scheme != 'https' or target.hostname != urlsplit(req.full_url).hostname
                or target.port not in (None, 443) or target.username or target.password):
            raise ValueError("Unexpected redirect destination; no credentials forwarded")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def request(config, endpoint, payload=None, oauth=False, authenticated=False):
    key = "TRAKT_AUTH_BASE_URL" if oauth else "TRAKT_API_BASE_URL"
    expected_host = "auth.trakt.tv" if oauth else "api.trakt.tv"
    base = config.get(key, "https://" + expected_host).rstrip("/")
    parsed = urlsplit(base)
    if (parsed.scheme, parsed.hostname, parsed.port, parsed.path, parsed.query, parsed.fragment) != (
        "https", expected_host, None, "", "", ""
    ):
        raise ValueError(f"{key} must be https://{expected_host}")
    headers = {"Content-Type": "application/json",
               "User-Agent": config.get("TRAKT_USER_AGENT", "ShieldWatchSync-PoC/0.1"),
               "trakt-api-version": config.get("TRAKT_API_VERSION", "2"),
               "trakt-api-key": required(config, "TRAKT_CLIENT_ID")}
    if authenticated:
        headers["Authorization"] = "Bearer " + required(config, "TRAKT_ACCESS_TOKEN")
    data = None if payload is None else json.dumps(payload).encode()
    req = Request(base + endpoint, data=data, headers=headers, method="GET" if data is None else "POST")
    try:
        with build_opener(SameHostRedirects()).open(req, timeout=20) as response:
            if response.status == 204:
                return response.status, None
            return response.status, json.load(response)
    except HTTPError as error:
        # Keep provider error codes but never print response bodies containing credentials.
        try:
            body = json.loads(error.read().decode())
        except (ValueError, UnicodeError):
            body = {}
        return error.code, body


@contextmanager
def env_lock(path):
    lock_path = path.with_name(path.name + ".lock")
    descriptor = os.open(lock_path, os.O_CREAT | os.O_RDWR, 0o600)
    with os.fdopen(descriptor, "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        yield


def save_tokens(path, response):
    access = response.get("access_token")
    refresh = response.get("refresh_token")
    if not isinstance(access, str) or not access or not isinstance(refresh, str) or not refresh:
        raise ValueError("OAuth response did not contain both required tokens")
    values = {"TRAKT_ACCESS_TOKEN": access, "TRAKT_REFRESH_TOKEN": refresh,
              "TRAKT_TOKEN_CREATED_AT": str(response.get("created_at", int(time.time()))),
              "TRAKT_TOKEN_EXPIRES_IN": str(response.get("expires_in", ""))}
    lines, seen = [], set()
    for line in path.read_text().splitlines():
        match = re.match(r"\s*(?:export\s+)?([A-Z][A-Z0-9_]*)\s*=", line)
        if match and match[1] in values:
            key = match[1]
            lines.append(key + "=" + shlex.quote(values[key]))
            seen.add(key)
        else:
            lines.append(line)
    for key in TOKEN_KEYS:
        if key not in seen:
            lines.append(key + "=" + shlex.quote(values[key]))
    descriptor, temporary = tempfile.mkstemp(prefix=".env.tokens-", dir=path.parent)
    try:
        with os.fdopen(descriptor, "w") as stream:
            stream.write("\n".join(lines) + "\n")
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temporary, path)
        os.chmod(path, 0o600)
    finally:
        if os.path.exists(temporary):
            os.unlink(temporary)


def run(args):
    path = args.env.resolve()
    if not path.is_file():
        raise ValueError(".env is missing; copy .env.example to .env")
    config = load_env(path)
    if args.command == "config":
        for key in ("TRAKT_CLIENT_ID", *TOKEN_KEYS):
            print(key + ": " + ("set" if config.get(key) else "empty"))
        print("History/scrobble writes: not implemented in this helper")
        return
    required(config, "TRAKT_CLIENT_ID")
    if args.command == "public-check":
        status, body = request(config, "/shows/trending?limit=1")
        if status != 200 or not isinstance(body, list):
            raise ValueError(f"Public API check returned HTTP {status}")
        print(f"Public API check succeeded; returned {len(body)} result(s).")
    elif args.command == "account-check":
        status, body = request(config, "/users/settings", authenticated=True)
        if status != 200:
            raise ValueError(f"Account check returned HTTP {status}; authorize or refresh first")
        print("Authorized Trakt username:", body.get("user", {}).get("username", "[not supplied]"))
        print("No watched-history changes were made.")
    elif args.command == "auth":
        with env_lock(path):
            config = load_env(path)
            if config.get("TRAKT_ACCESS_TOKEN"):
                raise ValueError("An access token is already present; use account-check or refresh")
            status, codes = request(config, "/oauth/device/code", {"client_id": required(config, "TRAKT_CLIENT_ID")}, oauth=True)
            if status != 200:
                raise ValueError(f"Device-code request returned HTTP {status}")
            interval = max(float(codes["interval"]), 1)
            deadline = time.monotonic() + float(codes["expires_in"])
            verification_url = codes["verification_url"]
            if urlsplit(verification_url).scheme != "https" or urlsplit(verification_url).hostname not in {"auth.trakt.tv", "trakt.tv", "app.trakt.tv"}:
                raise ValueError("Unexpected verification URL returned by Trakt")
            print("Open:", verification_url, flush=True)
            print("Enter code:", codes["user_code"], flush=True)
            print("Approve your personal app there. Waiting at the server's polling interval...", flush=True)
            while time.monotonic() + interval < deadline:
                time.sleep(interval)
                status, tokens = request(config, "/oauth/device/token",
                    {"code": codes["device_code"], "client_id": required(config, "TRAKT_CLIENT_ID")}, oauth=True)
                if status == 200:
                    save_tokens(path, tokens)
                    print("Authorized. Tokens saved privately to .env; token values were not printed.")
                    return
                if status == 400:
                    continue
                if status == 429:
                    interval += 5
                    continue
                meanings = {404: "invalid device code", 409: "code already used", 410: "code expired", 418: "authorization denied"}
                raise ValueError(f"Authorization failed: {meanings.get(status, 'HTTP ' + str(status))}")
            raise ValueError("Device code expired; run auth again")
    elif args.command == "refresh":
        with env_lock(path):
            config = load_env(path)
            if config.get("TRAKT_WRITER_OWNER") == "shield":
                raise ValueError("Shield owns OAuth refresh. Use its native status; do not rotate its token from this setup helper.")
            status, tokens = request(config, "/oauth/token", {
                "client_id": required(config, "TRAKT_CLIENT_ID"),
                "refresh_token": required(config, "TRAKT_REFRESH_TOKEN"),
                "redirect_uri": required(config, "TRAKT_REDIRECT_URI"),
                "grant_type": "refresh_token"}, oauth=True)
            if status != 200:
                raise ValueError(f"Token refresh returned HTTP {status}; existing .env was preserved")
            save_tokens(path, tokens)
            print("Refreshed. Replaced both tokens privately; the prior refresh token is single-use.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("config", "public-check", "auth", "account-check", "refresh"))
    parser.add_argument("--env", type=Path, default=ROOT / ".env")
    args = parser.parse_args()
    try:
        run(args)
    except (ValueError, OSError, URLError, KeyError) as error:
        # Network exception strings can contain URLs; no token is ever put in a URL here.
        print("Trakt setup:", str(error))
        return 1
    except KeyboardInterrupt:
        print("Authorization cancelled; existing credentials were preserved.")
        return 130
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
