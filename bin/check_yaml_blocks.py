#!/usr/bin/env python3
"""Check that a yaml block in a README says the same as the file it quotes.

Many READMEs quote a part of a configuration file, right below the sentence which names the
file. A setting which changes in the file leaves the block behind, and the block still looks
right. When one new setting came to every profile file, 57 blocks had to be changed by hand.

Checked is every yaml block of a 'README.md' below 'blueprints-*':

  - its file is the last yaml file which the paragraph right above the block names in
    backticks. A path is read from the root of the blueprint. A name without a directory
    stands for every file of that name in the blueprint, and the block has to fit one of them,
  - every key of the block has to be in the file, at the same place and with the same value.
    A key of the block without a value, for example one with a comment below it, only has to be
    there,
  - a block may leave out what it wants, and it may start at a key deeper in the file. So a
    README can quote three lines of a long file and explain the rest in its text.

A block whose paragraph names no file is an example and not a quotation. It is not compared,
and the output lists it, so nobody takes it for a checked one.

Usage: bin/check_yaml_blocks.py              check the READMEs (CI)
       bin/check_yaml_blocks.py --self-test  hold the comparison against made-up blocks
"""

import re
import sys
from pathlib import Path
from textwrap import dedent

import yaml

BLOCK = re.compile(r"^( *)```ya?ml\n(.*?)^ *```", re.DOTALL | re.MULTILINE)

FILE = re.compile(r"`([^`\s]+\.ya?ml)`")

IGNORED = ("target", "node_modules")


def paragraph_above(text, position):
    """The paragraph which ends right above the given position."""

    return re.split(r"\n\s*\n", text[:position].rstrip())[-1]


def missing_in(block, node, path=""):
    """What the block says and this node of the file does not, as a list of sentences."""

    where = path or "the block"
    if block is None:
        return []
    if isinstance(block, dict):
        if not isinstance(node, dict):
            return [f"'{where}' has no keys in the file"]
        found = []
        for key, value in block.items():
            below = f"{path}.{key}" if path else str(key)
            if key not in node:
                found.append(f"the file has no '{below}'")
            else:
                found += missing_in(value, node[key], below)
        return found
    if block != node:
        return [f"'{where}' is '{block}' in the block and '{node}' in the file"]
    return []


def nodes_of(node):
    """The document itself and every mapping below it."""

    if isinstance(node, dict):
        yield node
        for value in node.values():
            yield from nodes_of(value)
    elif isinstance(node, list):
        for value in node:
            yield from nodes_of(value)


def compare(block, document):
    """What the block says and the document does not, seen from the place where it fits best."""

    best = None
    for node in nodes_of(document):
        # the block may start deeper in the file, but only where its first keys really are
        if node is not document and not set(block) & set(node):
            continue
        found = missing_in(block, node)
        if best is None or len(found) < len(best):
            best = found
        if not found:
            break
    return best if best is not None else ["the file has no keys at all"]


def files_named(blueprint, name):
    """The files of a blueprint which a README means by this path or name."""

    if "/" in name:
        file = blueprint / name
        return [file] if file.is_file() else []
    return sorted(
        file
        for file in blueprint.rglob(name)
        if not set(file.relative_to(blueprint).parts) & set(IGNORED))


def check_readme(readme, root, errors, examples):
    """Compares every yaml block of one README. Returns how many it compared."""

    text = readme.read_text(encoding="utf-8")
    blueprint = readme.parent
    compared = 0
    for match in BLOCK.finditer(text):
        where = f"{readme.relative_to(root)}:{text.count(chr(10), 0, match.start()) + 1}"
        names = FILE.findall(paragraph_above(text, match.start()))
        if not names:
            examples.append(where)
            continue
        files = files_named(blueprint, names[-1])
        if not files:
            errors.append(f"{where}: quotes '{names[-1]}', and the blueprint has no such file")
            continue
        try:
            block = yaml.safe_load(dedent(match.group(2)))
        except yaml.YAMLError as problem:
            errors.append(f"{where}: is no valid yaml: {problem}")
            continue
        if not isinstance(block, dict):
            errors.append(f"{where}: holds no keys, so it cannot be compared with '{names[-1]}'")
            continue
        compared += 1
        results = []
        for file in files:
            document = yaml.safe_load(file.read_text(encoding="utf-8")) or {}
            results.append((compare(block, document), file))
        found, file = min(results, key=lambda result: len(result[0]))
        for problem in found:
            errors.append(f"{where}: {problem} ({file.relative_to(root)})")
    return compared


def self_test():

    file = yaml.safe_load("""
        vanillabp:
          adapters:
            camunda8:
              name-clash-avoidance: use-prefix
              job-lease: use
          prioritized-adapters: [camunda8, camunda7]
        loan-approval:
          group-hierarchy:
            LOAN_OFFICERS: [LOAN_APPROVAL_USERS]
        """)
    cases = {
        "a shortened block": ("vanillabp: {adapters: {camunda8: {job-lease: use}}}", 0),
        "a block which starts deeper": ("group-hierarchy: {LOAN_OFFICERS: [LOAN_APPROVAL_USERS]}", 0),
        "a key with a comment only": ("vanillabp:\n  adapters:\n    camunda8:\n      # settings", 0),
        "another value": ("vanillabp: {adapters: {camunda8: {job-lease: do-not-use}}}", 1),
        "a key the file does not have": ("vanillabp: {adapters: {camunda8: {rest-address: x}}}", 1),
        "a list in another order": ("vanillabp: {prioritized-adapters: [camunda7, camunda8]}", 1),
        "a key at another place": ("adapters: {job-lease: use}", 1),
    }
    wrong = 0
    for name, (block, expected) in cases.items():
        found = compare(yaml.safe_load(block), file)
        fits = bool(found) == bool(expected)
        print(f"{'ok' if fits else 'WRONG'}: {name}: {'; '.join(found) or 'fits'}")
        wrong += not fits
    return 1 if wrong else 0


def main():

    if "--self-test" in sys.argv[1:]:
        return self_test()

    root = Path(__file__).resolve().parent.parent
    errors, examples, compared = [], [], 0
    for readme in sorted(root.glob("blueprints-*/*/*/README.md")):
        compared += check_readme(readme, root, errors, examples)

    print(f"{len(examples)} yaml block(s) name no file, so they are examples and not compared:")
    for example in examples:
        print(f"  - {example}")
    if errors:
        print("\nyaml blocks which do not say what their file says:\n", file=sys.stderr)
        for error in errors:
            print(f"  - {error}", file=sys.stderr)
        print(
            f"\n{len(errors)} problem(s) found. Correct the block, or name the right file in"
            " the paragraph above it.",
            file=sys.stderr)
        return 1
    print(f"\n{compared} quoted yaml block(s) say the same as their file")
    return 0


if __name__ == "__main__":
    sys.exit(main())
