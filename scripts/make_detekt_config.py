#!/usr/bin/env python3
"""Generate android/config/detekt/detekt.yml from the detekt CLI defaults.

Runs the detekt jar with --generate-config (so every rule/property name is
exactly right for the pinned detekt version), then applies the project's
Compose-friendly overrides: MagicNumber off, FunctionNaming/UnusedPrivateMember
ignore Compose annotations, relaxed long-method/parameter thresholds, generic
exception catching off, 200-char lines (matches ktlint's max_line_length).
"""
import subprocess
import sys
from pathlib import Path

import yaml

REPO = Path(__file__).resolve().parent.parent
OUT = REPO / "android" / "config" / "detekt" / "detekt.yml"


def main():
    jars = sorted((REPO / ".tools" / "detekt").rglob("*all.jar"))
    if not jars:
        print("detekt jar not found under .tools/detekt — download it first")
        return 1
    jar = jars[0]

    tmp = Path("/tmp/detekt-default.yml")
    subprocess.run(
        ["java", "-jar", str(jar), "--generate-config", "--config", str(tmp)],
        check=True,
    )
    cfg = yaml.safe_load(tmp.read_text())

    def rule(name):
        """Find a rule by name in any ruleset; never invents entries."""
        for section in cfg.values():
            if isinstance(section, dict) and name in section:
                return section[name]
        raise KeyError(f"rule {name} not in default config")

    rule("MagicNumber")["active"] = False
    # Compose screens are naturally long; the JNI bridge contract is 14+ funs.
    rule("LongMethod")["threshold"] = 220
    rule("CyclomaticComplexMethod")["threshold"] = 25
    too_many = rule("TooManyFunctions")
    for key in ("thresholdInFiles", "thresholdInClasses", "thresholdInInterfaces",
                "thresholdInObjects", "thresholdInEnums"):
        too_many[key] = 17
    rule("ReturnCount")["max"] = 4
    # Design-system files intentionally bundle several components/colors, so
    # the file name rarely matches a single declaration.
    rule("MatchingDeclarationName")["active"] = False
    long_params = rule("LongParameterList")
    long_params["functionThreshold"] = 8
    long_params["constructorThreshold"] = 8
    long_params["ignoreDefaultParameters"] = True

    rule("FunctionNaming")["ignoreAnnotated"] = ["Composable"]
    rule("UnusedPrivateMember")["ignoreAnnotated"] = ["Preview"]
    rule("MaxLineLength")["maxLineLength"] = 200

    rule("TooGenericExceptionCaught")["active"] = False
    rule("SwallowedException")["active"] = False

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(yaml.safe_dump(cfg, sort_keys=True, allow_unicode=True))
    print("wrote", OUT)
    return 0


if __name__ == "__main__":
    sys.exit(main())
