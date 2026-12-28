#!/usr/bin/env python3
"""Check that the BPMS profiles of a blueprint agree on how identifiers are scoped, and that
every profile which runs Camunda 8 says whether it uses a job lease.

'name-clash-avoidance' decides what an adapter calls a BPMN process, a message, a signal
and an error in the BPMS. Under 'use-prefix' the workflow module id goes in front of the
name and no tenant is used; under 'by-adapter', which is the DEFAULT, the plain names go
into a tenant named after the module. Changing that while an application runs is a
migration and not a setting: the identifiers the BPMS knows would change, and workflows
started earlier would no longer be found.

A blueprint configures one profile file per BPMS, and a migration blueprint runs one of
them after the other. Two profile files which leave ONE adapter under two different modes
therefore describe a switch nobody survives. That is what module-bpms-migration did: its
'camunda7' profile set 'use-prefix', its 'camunda8' profile named no mode for 'camunda7'
and so fell back to the default, and after the switch a message for a loan approval
started before it correlated against nothing. Measured on the 28th of September 2026, and
no test saw it.

Which is why the DEFAULT counts here. A file which says nothing is not a file with no
opinion: it is a file which says 'by-adapter'. Leaving the setting out of one of two
profiles is the whole defect this check is about.

The same holds between the application and the tests. The module test of a blueprint runs
under the same BPMS profile as the application, but it reads the profile files of its own
source root. Where that root has no file for a profile, the test runs that profile with
the default mode, and then it tests a configuration the blueprint does not ship. That is
what the module test of module-bpms-migration did in its 'camunda7' profile, found on the
28th of September 2026 as well.

Checked for every '<group>/<blueprint-id>/<platform>/', across all of its source roots:

  - a source root takes part when it has an 'application.yaml' or an
    'application-<profile>.yaml',
  - a profile is every '<profile>' one of these roots has a file for,
  - for each root and each profile, the files of the workflow modules are the base,
    '<module-id>/<module-id>.yaml' and '<module-id>/<module-id>-<profile>.yaml' in their main
    resources, because a module ships defaults and everything the application configures wins,
  - 'application.yaml' of that root is read on top of them and 'application-<profile>.yaml' of
    that root on top of that, which is what the platforms do; a root without that file runs the
    profile without it,
  - an adapter is IN USE in a profile when one root configures it under
    'vanillabp.adapters' for that profile or names it in a 'prioritized-adapters' list
    anywhere, and then it is in use in every root which runs that profile,
  - its mode is what the root names for it, or 'by-adapter'. A mode below
    'vanillabp.workflow-modules.<module>.adapters' or below a workflow of that module is more
    specific and wins there, so it is compared for that module or workflow of its own,
  - an adapter left under different modes anywhere in one blueprint fails, whether the
    two places are two profiles or the application and a test.

The same files answer a second question. The Camunda 8 adapter has no default for 'job-lease'
and ends the start while the key is missing, so a profile without it fails in every test which
starts the application. That needs a cluster and many minutes to show up. Here it takes a
second: a root which names an adapter of type 'camunda8' for a profile has to set 'job-lease'
for it. The adapter is known by its type and not by its id. An id without a 'type' is its own
type. Which value stands there is not checked, because the adapter does not judge it either.

An environment variable can override every file. No file of this repository shows that, so this
check cannot see it. CONTRIBUTING.md says which variables CI sets.

A source root is '<module>/src/<set>/resources' in a blueprint of several Maven modules,
and 'src/<set>/resources' in a blueprint which is one module itself, like module-standalone.
A module which runs no BPMS is left out, see MODULES_WITHOUT_A_BPMS.

The twins of a blueprint are compared too, because each twin can agree with itself and
still run another mode than its twin. That is what the Quarkus twins of the bpmn-*
blueprints did until the 11th of October 2026: they had no 'application-camunda7.yaml', so
Quarkus ran Camunda 7 under 'by-adapter' while the Spring Boot twins ran 'use-prefix', and
the READMEs of both promised 'use-prefix'. An adapter one twin uses and the other twin
names nowhere counts in that other twin under the default, as long as that twin has a
Maven profile of the adapter's name. A twin without such a profile does not run that BPMS,
so there is nothing to compare.

Usage: bin/check_scoping_modes.py              check the blueprints (CI)
       bin/check_scoping_modes.py --self-test  hold the check against made-up blueprints
"""

import re
import sys
import tempfile
from collections import defaultdict
from pathlib import Path

import yaml

PLATFORMS = ("springboot", "quarkus")

BASE_FILE = "application.yaml"

PROFILE_PREFIX = "application-"

PROFILE_FILE = f"{PROFILE_PREFIX}*.yaml"

SETTING = "name-clash-avoidance"

LEASE = "job-lease"

CAMUNDA_8 = "camunda8"

# What an adapter does when no profile names the setting. It is the mode VanillaBP 1
# deployed, which is why it is the default, and it is not the mode most blueprints want.
DEFAULT_MODE = "by-adapter"

# The Maven modules which run no BPMS at all, by the name of their directory. Their
# 'application.yaml' configures another application, so no profile of a BPMS applies to them.
# 'simulator' is the simulator of module-under-load, which plays the systems around the
# application and runs no workflow. The simulator of module-simulator sits one level deeper, in
# 'simulator/application', where this check does not look.
MODULES_WITHOUT_A_BPMS = ("simulator",)


def merged(base, overlay):
    """Overlay on top of base, the way a platform reads a profile file over the base one."""

    if not isinstance(base, dict) or not isinstance(overlay, dict):
        return overlay if overlay is not None else base
    result = dict(base)
    for key, value in overlay.items():
        result[key] = merged(base.get(key), value) if key in base else value
    return result


def prioritized_adapters(node):
    """Every adapter id named in a 'prioritized-adapters' list anywhere below this node."""

    found = set()
    if isinstance(node, dict):
        for key, value in node.items():
            if key == "prioritized-adapters" and isinstance(value, list):
                found.update(str(entry) for entry in value)
            else:
                found.update(prioritized_adapters(value))
    elif isinstance(node, list):
        for entry in node:
            found.update(prioritized_adapters(entry))
    return found


def adapter_settings(document):
    """The 'vanillabp' section and the adapters configured in it."""

    vanillabp = (document or {}).get("vanillabp")
    if not isinstance(vanillabp, dict):
        return {}, {}
    adapters = vanillabp.get("adapters")
    return vanillabp, adapters if isinstance(adapters, dict) else {}


def adapters_in_use(document):
    """The adapter ids this configuration names, as a set."""

    vanillabp, adapters = adapter_settings(document)
    return set(adapters) | prioritized_adapters(vanillabp)


def named_mode(adapters, adapter):
    """The mode an 'adapters' section names for an adapter, or None."""

    settings = adapters.get(adapter) if isinstance(adapters, dict) else None
    named = settings.get(SETTING) if isinstance(settings, dict) else None
    return str(named) if named is not None else None


def scopes_of(document):
    """The 'adapters' section of every level: the adapter itself, a module, a workflow.

    The key is what a level is for: '' for the adapter, '<module>' or '<module>/<workflow>'.
    """

    vanillabp, adapters = adapter_settings(document)
    scopes = {"": adapters}
    modules = vanillabp.get("workflow-modules")
    for module, settings in (modules if isinstance(modules, dict) else {}).items():
        if not isinstance(settings, dict):
            continue
        scopes[str(module)] = settings.get("adapters") or {}
        workflows = settings.get("workflows")
        for workflow, own in (workflows if isinstance(workflows, dict) else {}).items():
            if isinstance(own, dict):
                scopes[f"{module}/{workflow}"] = own.get("adapters") or {}
    return scopes


def mode_of(document, adapter, scope=""):
    """The mode this configuration leaves the adapter under at one level.

    The most specific level which names a mode wins, and without any it is the default.
    """

    scopes = scopes_of(document)
    levels = [scope, scope.split("/")[0], ""]
    for level in levels:
        named = named_mode(scopes.get(level, {}), adapter)
        if named is not None:
            return named
    return DEFAULT_MODE


def scopes_with_a_mode(document, adapter):
    """The levels below the adapter at which this configuration names a mode."""

    return {
        scope
        for scope, adapters in scopes_of(document).items()
        if scope and named_mode(adapters, adapter) is not None}


def without_a_lease(document):
    """The adapters of type 'camunda8' this configuration sets up without 'job-lease'."""

    _, adapters = adapter_settings(document)
    return sorted(
        adapter
        for adapter, settings in adapters.items()
        if str((settings or {}).get("type", adapter)) == CAMUNDA_8
        and (settings or {}).get(LEASE) is None)


def module_files(blueprint, profile=None):
    """The files in which the workflow modules of a blueprint ship their defaults."""

    suffix = f"-{profile}" if profile else ""
    return [
        file
        for resources in sorted([*blueprint.glob("**/src/main/resources")])
        if "target" not in resources.relative_to(blueprint).parts
        for file in sorted(resources.glob(f"*/*{suffix}.yaml"))
        if file.stem == f"{file.parent.name}{suffix}"]


def load(path):
    """A YAML file as a dictionary, or an empty one where the file does not exist."""

    if not path.exists():
        return {}
    return yaml.safe_load(path.read_text(encoding="utf-8")) or {}


def check_blueprint(blueprint, errors, root):
    """Compares every profile of every source root of one blueprint.

    Returns how many source roots and how many profile files it read, and the modes it
    found per adapter, for the comparison of the twins.
    """

    sources = [
        resources
        for resources in sorted([*blueprint.glob("*/src/*/resources"),
                                 *blueprint.glob("src/*/resources")])
        if (resources / BASE_FILE).exists() or any(resources.glob(PROFILE_FILE))
        if resources.parents[2].name not in MODULES_WITHOUT_A_BPMS
    ]
    profiles = sorted({
        profile.stem[len(PROFILE_PREFIX):]
        for resources in sources
        for profile in resources.glob(PROFILE_FILE)
    })

    # what each root runs in each profile, and where a reader finds it
    documents = {}
    in_use = defaultdict(set)
    files = 0
    defaults = {}
    for file in module_files(blueprint):
        defaults = merged(defaults, load(file))
    for resources in sources:
        for profile in profiles:
            base = defaults
            for file in module_files(blueprint, profile):
                base = merged(base, load(file))
            base = merged(base, load(resources / BASE_FILE))
            profile_file = resources / f"{PROFILE_PREFIX}{profile}.yaml"
            if profile_file.exists():
                files += 1
                where = f"{profile_file.relative_to(root)}"
            else:
                where = (f"{resources.relative_to(root)} (no {profile_file.name}, so"
                         f" profile '{profile}' runs on {BASE_FILE} alone)")
            document = merged(base, load(profile_file))
            documents[where] = (profile, document)
            in_use[profile] |= adapters_in_use(document)
            for adapter in without_a_lease(document):
                errors.append(
                    f"adapter '{adapter}': {where} sets up a Camunda 8 adapter without"
                    f" '{LEASE}'. The adapter has no default for it and ends the start. Add"
                    f" '{LEASE}: use' next to the other settings of the adapter, or"
                    " 'do-not-use' for a cluster which has no leases."
                )

    per_adapter = defaultdict(dict)
    specific = defaultdict(set)
    for profile, document in documents.values():
        for adapter in in_use[profile]:
            specific[adapter] |= scopes_with_a_mode(document, adapter)
    for where, (profile, document) in documents.items():
        for adapter in in_use[profile]:
            per_adapter[adapter][where] = mode_of(document, adapter)
            for scope in specific[adapter]:
                per_adapter[f"{adapter}' for '{scope}"][where] = mode_of(document, adapter, scope)

    for adapter, by_place in sorted(per_adapter.items()):
        if len(set(by_place.values())) > 1:
            said = "; ".join(
                f"{where} leaves it at '{mode}'" for where, mode in sorted(by_place.items()))
            errors.append(
                f"adapter '{adapter}': {said}. An application which loads one of these"
                " profiles after the other changes how that BPMS is addressed, so"
                " workflows started before the switch can no longer be found. And a test"
                " which runs another mode than the application tests a configuration the"
                " blueprint does not ship."
            )
    modes = {adapter: set(by_place.values()) for adapter, by_place in per_adapter.items()}
    return len(sources), files, modes


def maven_profiles(blueprint):
    """The ids of the Maven profiles which the POMs of one twin declare."""

    ids = set()
    for pom in blueprint.rglob("pom.xml"):
        if "target" in pom.parts:
            continue
        ids.update(re.findall(r"<profile>\s*<id>([^<]+)</id>", pom.read_text(encoding="utf-8")))
    return ids


def compare_twins(twins, errors, root):
    """Fails where the two twins of one blueprint leave an adapter under different modes."""

    if len(twins) < 2:
        return
    adapters = set().union(*(modes for _, modes in twins.values()))
    for adapter in sorted(adapters):
        said = {}
        for platform, (blueprint, modes) in sorted(twins.items()):
            if adapter in modes:
                said[platform] = modes[adapter]
            elif adapter in maven_profiles(blueprint):
                said[platform] = {DEFAULT_MODE}
        if len(said) > 1 and len({frozenset(found) for found in said.values()}) > 1:
            where = next(iter(twins.values()))[0].parent.relative_to(root)
            text = "; ".join(
                f"{platform} runs it under {', '.join(sorted(found))}"
                for platform, found in sorted(said.items()))
            errors.append(
                f"adapter '{adapter}' in {where}: {text}. The twins of a blueprint show the"
                " same application on two platforms, so they run the same mode."
            )


def problems_of(root):
    """Checks every blueprint below a root. Returns the errors, the roots and the files read."""

    errors = []
    roots = profiles = 0

    twins = defaultdict(dict)
    for pom in sorted(root.glob("*/*/*/pom.xml")):
        blueprint = pom.parent
        if blueprint.name not in PLATFORMS:
            continue
        read_roots, read_profiles, modes = check_blueprint(blueprint, errors, root)
        roots += read_roots
        profiles += read_profiles
        twins[blueprint.parent][blueprint.name] = (blueprint, modes)

    for pair in twins.values():
        compare_twins(pair, errors, root)
    return errors, roots, profiles


def self_test():
    """Made-up blueprints with one mistake each, and one without."""

    application = "loan-approval/src/main/resources/"
    good = {
        application + "application.yaml": "a: 1",
        application + "application-camunda8.yaml":
            "vanillabp: {adapters: {c8: {type: camunda8, name-clash-avoidance: use-prefix, job-lease: use}}}",
    }
    test_root = "loan-approval/src/test/resources/application-camunda8.yaml"
    module_file = application + "loan-approval/loan-approval.yaml"
    in_the_module = (
        "vanillabp: {workflow-modules: {loan-approval: {adapters: {c8: {name-clash-avoidance: %s}}}}}")
    cases = {
        "nothing is wrong": ({}, None),
        "a test profile without a lease": (
            {test_root: "vanillabp: {adapters: {c8: {type: camunda8, name-clash-avoidance: use-prefix}}}"},
            "without 'job-lease'"),
        "a test profile without a mode": (
            {test_root: "vanillabp: {adapters: {c8: {type: camunda8, job-lease: use}}}"},
            "leaves it at 'by-adapter'"),
        "the module file is a default for every root": (
            {test_root: "vanillabp: {adapters: {c8: {type: camunda8, job-lease: use}}}",
             module_file: "vanillabp: {adapters: {c8: {name-clash-avoidance: use-prefix}}}"}, None),
        "one root names another mode for the module": (
            {test_root: "vanillabp: {adapters: {c8: {type: camunda8, name-clash-avoidance: use-prefix,"
                        " job-lease: use}}, workflow-modules: {loan-approval: {adapters: {c8:"
                        " {name-clash-avoidance: by-adapter}}}}}"},
            "for 'loan-approval'"),
        "the module file names the mode of its module for every root": (
            {test_root: good[application + "application-camunda8.yaml"],
             module_file: in_the_module % "by-adapter"}, None),
    }
    wrong = 0
    for name, (files, expected) in cases.items():
        with tempfile.TemporaryDirectory() as directory:
            twin = Path(directory) / "group" / "blueprint" / "springboot"
            for path, content in {"pom.xml": "<project/>", **good, **files}.items():
                (twin / path).parent.mkdir(parents=True, exist_ok=True)
                (twin / path).write_text(content, encoding="utf-8")
            errors, _, _ = problems_of(Path(directory))
        fits = (not errors) if expected is None else any(expected in error for error in errors)
        print(f"{'ok' if fits else 'WRONG'}: {name}: {errors[0][:110] if errors else 'no problem'}")
        wrong += not fits
    return 1 if wrong else 0


def main():

    if "--self-test" in sys.argv[1:]:
        sys.exit(self_test())

    errors, roots, profiles = problems_of(Path(__file__).resolve().parent.parent)

    if errors:
        print("The BPMS profiles of a blueprint disagree or miss a setting:\n", file=sys.stderr)
        for error in errors:
            print(f"  - {error}", file=sys.stderr)
        print(
            f"\n{len(errors)} problem(s) found. For a mode: name it in every profile file which"
            " uses that adapter, the test's own included, or in none of them so the default"
            " applies everywhere. A blueprint which really wants to show a change of mode"
            " shows it as a migration, with a second adapter id.",
            file=sys.stderr,
        )
        sys.exit(1)

    print(f"BPMS profiles agree on scoping: {profiles} profile file(s) in {roots} source"
          " root(s)")


if __name__ == "__main__":
    main()
