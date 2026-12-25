#!/usr/bin/env python3
"""Write the snapshots of .github/nightly-snapshots.properties into the blueprint POMs.

The blueprints build against the versions their POMs name. The nightly build checks whether
they still build against the snapshots the framework publishes today, so it rewrites the
version properties of every blueprint POM in its own checkout before it builds. Nothing of
this is committed.

The rewrite works on the POM files, not with '-D' on the Maven command line. A Quarkus test
resolves the deployment artifacts of its extensions with a resolver of its own, inside the
test JVM, and that resolver reads the POMs again. A version which only Maven saw would meet
the version of the POM there. A rewritten file is the same for both, and for every script
which reads a version out of a POM (bin/camunda8_cluster.sh).

Usage:
  bin/nightly_snapshots.py --check         the file agrees with the POMs (checks.yaml)
  bin/nightly_snapshots.py --apply         rewrite the POMs (nightly.yaml only)
  bin/nightly_snapshots.py --get <name>    print the version the file gives a property

What --check and --apply refuse:
- a version which is not a snapshot: the night is for snapshots, releases are in the POMs.
  The version of Quarkus is the one exception, see FRAMEWORKS below,
- a Quarkus version which every POM already names: the line has done its work and goes,
- a property no blueprint POM names: a typo, or a property which was renamed,
- a snapshot of a version which a POM already names as a release. The release is newer than
  any snapshot of it, so the night would build against something older than the blueprints.
  After a release, the line in the file moves to the next snapshot.
"""

import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OVERLAY = ROOT / ".github" / "nightly-snapshots.properties"

# The frameworks a release of VanillaBP is built on. When our main branches move to a new major
# version of one, their snapshots need it, but the blueprint POMs stay on the old one until our
# release is out. Until then the night writes the new version, a release, into the POMs.
FRAMEWORKS = {"quarkus.version"}


def read_overlay() -> dict[str, str]:
    versions: dict[str, str] = {}
    for number, line in enumerate(OVERLAY.read_text(encoding="utf-8").splitlines(), 1):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        name, separator, version = line.partition("=")
        if not separator or not name.strip() or not version.strip():
            sys.exit(f"{OVERLAY.relative_to(ROOT)}:{number}: expected 'property=version', got '{line}'")
        versions[name.strip()] = version.strip()
    return versions


def blueprint_poms() -> list[Path]:
    listed = subprocess.run(
        ["git", "ls-files", "-z", "--", "blueprints-*"],
        cwd=ROOT, check=True, capture_output=True, text=True,
    ).stdout
    return sorted(ROOT / name for name in listed.split("\0") if name.endswith("/pom.xml"))


def element(name: str) -> re.Pattern[str]:
    return re.compile(r"(<" + re.escape(name) + r">)([^<]*)(</" + re.escape(name) + r">)")


def problems(versions: dict[str, str], poms: list[Path]) -> list[str]:
    found: list[str] = []
    texts = {pom: pom.read_text(encoding="utf-8") for pom in poms}
    for name, version in versions.items():
        if not version.endswith("-SNAPSHOT") and name not in FRAMEWORKS:
            found.append(f"{name}={version} is no snapshot. Releases belong in the blueprint POMs.")
            continue
        named = [(pom, match.group(2)) for pom, text in texts.items()
                 for match in element(name).finditer(text)]
        if not named:
            found.append(f"{name} is in no blueprint POM. Is it spelled the way the POMs spell it?")
            continue
        if name in FRAMEWORKS:
            if all(value == version for _, value in named):
                found.append(f"{name}={version} is what every blueprint POM already names. Remove the line.")
            continue
        release = version.removesuffix("-SNAPSHOT")
        ahead = sorted({str(pom.relative_to(ROOT)) for pom, value in named if value == release})
        if ahead:
            found.append(
                f"{name}={version} is the snapshot of {release}, and the POMs already name that"
                f" release ({len(ahead)} of them, for example {ahead[0]})."
                " Move the line to the next snapshot.")
    return found


def apply(versions: dict[str, str], poms: list[Path]) -> None:
    changed: dict[str, dict[str, int]] = {name: {} for name in versions}
    for pom in poms:
        text = pom.read_text(encoding="utf-8")
        new_text = text
        for name, version in versions.items():
            def replace(match: re.Match[str], name: str = name, version: str = version) -> str:
                changed[name][match.group(2)] = changed[name].get(match.group(2), 0) + 1
                return match.group(1) + version + match.group(3)
            new_text = element(name).sub(replace, new_text)
        if new_text != text:
            pom.write_text(new_text, encoding="utf-8")

    lines = ["The versions this night builds against, from `.github/nightly-snapshots.properties`:", ""]
    for name, version in versions.items():
        before = ", ".join(f"{value} ({count}x)" for value, count in sorted(changed[name].items()))
        lines.append(f"- `{name}` {version}, the POMs name {before}")
    report = "\n".join(lines) + "\n"
    print(report)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as file:
            file.write(report + "\n")


def main(arguments: list[str]) -> int:
    versions = read_overlay()
    if arguments[:1] == ["--get"] and len(arguments) == 2:
        if arguments[1] not in versions:
            sys.exit(f"{OVERLAY.relative_to(ROOT)} names no {arguments[1]}")
        print(versions[arguments[1]])
        return 0
    if arguments not in (["--check"], ["--apply"]):
        print(__doc__, file=sys.stderr)
        return 2
    poms = blueprint_poms()
    found = problems(versions, poms)
    if found:
        print(f"{OVERLAY.relative_to(ROOT)} does not fit the blueprint POMs:", file=sys.stderr)
        for problem in found:
            print(f"- {problem}", file=sys.stderr)
        return 1
    if arguments == ["--apply"]:
        apply(versions, poms)
    else:
        print(f"{OVERLAY.relative_to(ROOT)} fits the {len(poms)} blueprint POMs.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
