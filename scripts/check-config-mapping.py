#!/usr/bin/env python3
################################################################################
# Check that the API ML launcher (start.sh) maps every configuration key declared
# in apiml-config.json and that the launcher does not read unknown variables.
#
# Usage:
#   scripts/check-config-mapping.py [SCHEMA START_SH ALLOWLIST]
#
# Problems are reported one per line, naming the schema key or the variable:
#   - a schema leaf has no ZWE_configs_<path> mapping in start.sh;
#   - start.sh reads a ZWE_configs_* variable that has no schema leaf;
#   - start.sh reads any other ZWE_* variable that is not in the allowlist.
# Matching is exact and case-sensitive. The allowlist (one entry per line,
# '<variable-or-schema-path> <category> <one-line reason>') classifies the
# variables and schema keys that are intentionally outside the direct mapping.
#
# Python 3 standard library only.
################################################################################

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_SCHEMA = ROOT / "apiml-package/src/main/resources/schemas/apiml-config.json"
DEFAULT_START_SH = ROOT / "apiml-package/src/main/resources/bin/start.sh"
DEFAULT_ALLOWLIST = ROOT / "apiml-package/src/test/resources/config-mapping-allowlist.txt"

CATEGORIES = (
    "base-schema",
    "global",
    "deprecated-fallback",
    "derived",
    "internal",
    "not-launcher",
)

CONFIG_PREFIX = "ZWE_configs_"
TOKEN_RE = re.compile(r"ZWE_[A-Za-z0-9_]+")
# Heredoc redirection: <<'NAME', <<NAME, <<-NAME, optionally quoted.
HEREDOC_RE = re.compile(r"<<-?\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\1")


def mask_arithmetic(line):
    """Blank out '$(( ... ))' arithmetic expansions so a '<<' shift is not read as a heredoc."""
    masked = []
    index = 0
    while index < len(line):
        if line.startswith("$((", index):
            end = index + 3
            # The two opening parentheses of the expansion count towards the depth.
            depth = 2
            while end < len(line) and depth > 0:
                if line[end] == "(":
                    depth += 1
                elif line[end] == ")":
                    depth -= 1
                end += 1
            masked.append(" " * (end - index))
            index = end
            continue
        masked.append(line[index])
        index += 1
    return "".join(masked)


class CheckerError(Exception):
    pass


def flatten_schema(schema):
    """Return every leaf of the schema as a dotted path."""
    defs = schema.get("$defs", {}) if isinstance(schema, dict) else {}

    def resolve(node):
        seen = set()
        while isinstance(node, dict) and isinstance(node.get("$ref"), str):
            ref = node["$ref"]
            if not ref.startswith("#/$defs/"):
                break
            name = ref[len("#/$defs/"):]
            if name in seen or name not in defs:
                break
            seen.add(name)
            node = defs[name]
        return node

    leaves = []

    def walk(node, path):
        node = resolve(node)
        if not isinstance(node, dict):
            return
        props = node.get("properties")
        if isinstance(props, dict) and props:
            for key, value in props.items():
                walk(value, path + [key])
            return
        for combiner in ("allOf", "anyOf", "oneOf"):
            alternatives = node.get(combiner)
            if isinstance(alternatives, list):
                found = False
                for alternative in alternatives:
                    alternative = resolve(alternative)
                    if isinstance(alternative, dict) and isinstance(alternative.get("properties"), dict):
                        found = True
                        walk(alternative, path)
                if found:
                    return
        if path:
            leaves.append(".".join(path))

    walk(schema, [])
    return leaves


def leaf_variable(path):
    """Return the launcher variable name for a schema leaf path."""
    return CONFIG_PREFIX + path.replace(".", "_").replace("-", "_")


def read_shell_code(path):
    """Return the shell lines of a file without comments and heredoc bodies."""
    try:
        text = Path(path).read_text()
    except OSError as exc:
        raise CheckerError("cannot read {}: {}".format(path, exc))
    code_lines = []
    heredoc_end = None
    for line in text.splitlines():
        if heredoc_end is not None:
            if line.strip() == heredoc_end:
                heredoc_end = None
            continue
        match = HEREDOC_RE.search(mask_arithmetic(line))
        if match:
            heredoc_end = match.group(2)
            # Drop the heredoc marker (and its delimiter name) from the code.
            line = line[:match.start()] + line[match.end():]
        if line.lstrip().startswith("#"):
            continue
        code_lines.append(line)
    return code_lines


def launcher_variables(path):
    """Return (exact variables, dynamic variable prefixes) read by a shell script."""
    exact = set()
    prefixes = set()
    for line in read_shell_code(path):
        for match in TOKEN_RE.finditer(line):
            token = match.group(0)
            rest = line[match.end():]
            # A token immediately followed by a shell expansion (e.g.
            # ZWE_configs_logging_debug_${feature}) is a variable name prefix.
            if rest.startswith("${") or rest.startswith("$"):
                prefixes.add(token)
            else:
                exact.add(token)
    return exact, prefixes


def load_allowlist(path):
    """Return (entries, problems) for the allowlist file."""
    try:
        text = Path(path).read_text()
    except OSError as exc:
        raise CheckerError("cannot read {}: {}".format(path, exc))
    entries = {}
    problems = []
    for lineno, raw in enumerate(text.splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split(None, 2)
        if len(parts) != 3:
            problems.append(
                "{}:{}: expected '<variable-or-schema-path> <category> <reason>'".format(path, lineno)
            )
            continue
        name, category, reason = parts
        if category not in CATEGORIES:
            problems.append(
                "{}:{}: unknown category '{}' (expected one of: {})".format(
                    path, lineno, category, ", ".join(CATEGORIES)
                )
            )
            continue
        if name in entries:
            problems.append("{}:{}: duplicate allowlist entry '{}'".format(path, lineno, name))
            continue
        entries[name] = (category, reason)
    return entries, problems


def check(schema_path, start_sh_path, allowlist_path):
    try:
        schema = json.loads(Path(schema_path).read_text())
    except (OSError, ValueError) as exc:
        raise CheckerError("cannot read schema {}: {}".format(schema_path, exc))

    leaves = flatten_schema(schema)
    leaf_variables = {leaf_variable(leaf): leaf for leaf in leaves}
    exact_vars, prefix_vars = launcher_variables(start_sh_path)
    allowlist, problems = load_allowlist(allowlist_path)

    # (a) every schema leaf must have a mapping.
    for leaf in sorted(leaves):
        variable = leaf_variable(leaf)
        mapped = (
            variable in exact_vars
            or any(variable.startswith(prefix) for prefix in prefix_vars)
            or leaf in allowlist
            or variable in allowlist
        )
        if not mapped:
            problems.append(
                "schema key {} has no mapping (expected {} in start.sh or an allowlist entry)".format(
                    leaf, variable
                )
            )

    # A dynamic prefix must cover at least one schema leaf.
    for prefix in sorted(prefix_vars):
        if prefix.startswith(CONFIG_PREFIX):
            if not any(variable.startswith(prefix) for variable in leaf_variables):
                problems.append(
                    "variable prefix {} in start.sh has no schema leaf".format(prefix)
                )
        elif prefix not in allowlist:
            problems.append(
                "variable prefix {} in start.sh is not in the allowlist".format(prefix)
            )

    # (b) and (c) every variable read by start.sh must be expected.
    for variable in sorted(exact_vars):
        if variable.startswith(CONFIG_PREFIX):
            if variable in leaf_variables:
                continue
            if variable in allowlist:
                continue
            problems.append(
                "variable {} in start.sh has no schema leaf (path {} is not in the schema)".format(
                    variable, variable[len(CONFIG_PREFIX):]
                )
            )
        else:
            if variable not in allowlist:
                problems.append(
                    "variable {} in start.sh is not in the allowlist".format(variable)
                )

    return leaves, exact_vars, problems


def main(argv):
    if len(argv) == 0:
        schema_path, start_sh_path, allowlist_path = DEFAULT_SCHEMA, DEFAULT_START_SH, DEFAULT_ALLOWLIST
    elif len(argv) == 3:
        schema_path, start_sh_path, allowlist_path = (Path(arg) for arg in argv)
    else:
        sys.stderr.write(
            "usage: {} [SCHEMA START_SH ALLOWLIST]\n".format(Path(sys.argv[0]).name)
        )
        return 2

    try:
        leaves, variables, problems = check(schema_path, start_sh_path, allowlist_path)
    except CheckerError as exc:
        sys.stderr.write("error: {}\n".format(exc))
        return 2

    for problem in problems:
        print(problem)
    if problems:
        return 1
    print("OK: {} schema leaves mapped, {} launcher variables classified".format(
        len(leaves), len(variables)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
