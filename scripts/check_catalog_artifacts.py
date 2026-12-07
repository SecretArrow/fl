#!/usr/bin/env python3
"""Check every library in android/gradle/libs.versions.toml resolves.

HEADs the .pom of each catalog artifact on Google Maven and Maven Central,
so a missing/wrong version is caught locally instead of costing a CI cycle.
"""
import sys
import tomllib
import urllib.request

CATALOG = "android/gradle/libs.versions.toml"


def pom_ok(url):
    req = urllib.request.Request(url, method="HEAD")
    try:
        with urllib.request.urlopen(req, timeout=15) as res:
            return res.status == 200
    except Exception:
        return False


def main():
    data = tomllib.load(open(CATALOG, "rb"))
    versions = data.get("versions", {})
    bad = []
    total = 0
    for _alias, lib in sorted(data.get("libraries", {}).items()):
        group, name = lib["group"], lib["name"]
        v = lib.get("version")
        if isinstance(v, dict):
            ref = v.get("ref", "")
            ver = versions.get(ref, ref)
        elif v is None:
            ver = None
        else:
            ver = versions.get(str(v), str(v))
        if not ver:
            print(f"SKIP {group}:{name} (BOM/plan-managed)")
            continue
        total += 1
        gpath = group.replace(".", "/")
        pom = f"{name}-{ver}.pom"
        google = f"https://dl.google.com/dl/android/maven2/{gpath}/{name}/{ver}/{pom}"
        central = f"https://repo.maven.apache.org/maven2/{gpath}/{name}/{ver}/{pom}"
        if pom_ok(google) or pom_ok(central):
            print(f"OK   {group}:{name}:{ver}")
        else:
            print(f"MISS {group}:{name}:{ver}")
            bad.append(f"{group}:{name}:{ver}")
    print(f"\n{len(bad)} missing of {total} versioned artifacts")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
