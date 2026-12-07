#!/usr/bin/env python3
"""Set GitHub Actions repository secrets.

Usage:
    GITHUB_TOKEN=... FL_REPO=owner/repo python3 set_gh_secrets.py ENVFILE [KEY ...]

ENVFILE contains KEY=VALUE lines (e.g. /tmp/fl-sign.env). Each value is
sealed with a libsodium sealed box against the repository public key and PUT
to the GitHub Actions secrets API. No value is printed or stored elsewhere.
"""
import base64
import json
import os
import sys
import urllib.error
import urllib.request

API = "https://api.github.com"


def call(method, path, token, payload=None):
    data = json.dumps(payload).encode() if payload is not None else None
    req = urllib.request.Request(
        API + path,
        method=method,
        data=data,
        headers={
            "Authorization": "Bearer " + token,
            "Accept": "application/vnd.github+json",
            "Content-Type": "application/json",
            "X-GitHub-Api-Version": "2022-11-28",
        },
    )
    try:
        with urllib.request.urlopen(req) as res:
            body = res.read()
            return res.status, (json.loads(body) if body else None)
    except urllib.error.HTTPError as exc:
        body = exc.read()
        return exc.code, (json.loads(body) if body else {"raw": body.decode(errors="replace")[:200]})


def main():
    token = os.environ["GITHUB_TOKEN"]
    repo = os.environ.get("FL_REPO", "SecretArrow/fl")
    env_file = sys.argv[1] if len(sys.argv) > 1 else "/tmp/fl-sign.env"
    wanted = sys.argv[2:]

    values = {}
    with open(env_file) as fh:
        for line in fh:
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                values[key] = value

    names = wanted or list(values)
    missing = [n for n in names if n not in values]
    if missing:
        print("missing in env file:", ", ".join(missing))
        return 1

    repo_base = ("/repositories/" + os.environ["FL_REPO_ID"]) if os.environ.get("FL_REPO_ID") else ("/repos/" + repo)
    status, pk = call("GET", repo_base + "/actions/secrets/public-key", token)
    if status != 200:
        print("public-key failed:", status, pk)
        return 1

    from nacl.public import PublicKey, SealedBox

    box = SealedBox(PublicKey(base64.b64decode(pk["key"])))
    ok = True
    for name in names:
        sealed = box.encrypt(values[name].encode())
        body = {
            "encrypted_value": base64.b64encode(sealed).decode(),
            "key_id": pk["key_id"],
        }
        status, resp = call("PUT", repo_base + "/actions/secrets/%s" % name, token, body)
        print("%s: HTTP %s" % (name, status))
        ok = ok and status in (201, 204)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
