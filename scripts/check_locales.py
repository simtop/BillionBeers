"""Validate translated strings and plural arguments before compiling a seeded app."""
import argparse
import os
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET


IGNORED = {"build", "bin", "node_modules", "rod", "DerivedData", "gradle-user-home"}
COMPOSE_FORMAT = re.compile(r"%%|%(?:(\d+)\$)?([-#+0,(<]*\d*(?:\.\d+)?)([a-zA-Z])")
FORMAT = re.compile(
    r"%%|%n|%(?:(\d+)\$)?([-#+ 0,(<]*\d*(?:\.\d+)?)([tT][a-zA-Z]|[a-zA-Z])"
)


def tables(root):
    # Include newly created files before staging. Skip generated copies and IDE output.
    for folder, dirs, _ in os.walk(root):
        dirs[:] = sorted(d for d in dirs if not d.startswith(".") and d not in IGNORED)
        path = Path(folder)
        if path.name in {"composeResources", "res"} and path.parent.parent.name == "src":
            yield path
            dirs.clear()


def signature(text, compose, label, errors):
    args = []
    implicit = 0
    pattern = COMPOSE_FORMAT if compose else FORMAT
    for match in pattern.finditer(text):
        position, flags, kind = match.groups()
        if not kind:  # %% and %n consume no arguments
            continue
        if compose:
            if not position or int(position) == 0 or flags or kind not in {"d", "s"}:
                errors.append(f"{label}: use numbered Compose arguments")
        elif len(kind) == 1:
            if kind not in "bBhHsScCdoxXeEfgGaA":
                continue
            kind = kind.lower()
        if "<" in flags:
            if not args:
                errors.append(f"{label}: no previous format argument")
                continue
            position = args[-1][0]
        if not position:
            implicit += 1
            position = f"implicit-{implicit}"
        args.append((position, kind))
    return tuple(sorted(args))


def read_table(folder, errors, compose):
    result = {}
    seen = set()
    for file in sorted(folder.glob("*.xml")):
        try:
            root = ET.parse(file).getroot()
        except (ET.ParseError, OSError) as error:
            errors.append(f"{file}: {error}")
            continue
        for item in root:
            if item.tag not in {"string", "plurals", "string-array"}:
                continue
            key = (item.tag, item.get("name", ""))
            if not key[1] or key in seen:
                errors.append(f"{file}: missing or duplicate name {key}")
                continue
            seen.add(key)
            if folder.name == "values" and item.get("translatable", "true").lower() == "false":
                continue
            leaves = [item] if item.tag == "string" else list(item)
            label = f"{file}: {key[1]}"
            if not leaves:
                errors.append(f"{label}: empty {item.tag}")
            if item.tag == "plurals":
                quantities = [child.get("quantity") for child in leaves]
                if any(not quantity or not quantity.strip() for quantity in quantities):
                    errors.append(f"{label}: missing plural quantity")
                if "other" not in quantities or len(set(quantities)) != len(quantities):
                    errors.append(f"{label}: missing other or repeated plural form")
            signatures = []
            for child in leaves:
                text = "".join(child.itertext())
                if not text.strip():
                    errors.append(f"{label}: empty value")
                formatted = compose or item.get("formatted") != "false"
                signatures.append(signature(text, compose, label, errors) if formatted else ())
            result[key] = set(signatures) if item.tag == "plurals" else signatures
    return result


def check(root, locales):
    errors = []
    for owner in tables(root):
        compose = owner.name == "composeResources"
        default = read_table(owner / "values", errors, compose)
        for locale in locales:
            folder = owner / f"values-{locale}"
            actual = read_table(folder, errors, compose)
            for key in sorted(default.keys() | actual.keys()):
                label = key[1]
                if key not in actual:
                    errors.append(f"{folder}: missing {label}")
                elif key not in default:
                    errors.append(f"{folder}: unknown {label}")
                elif default[key] != actual[key]:
                    errors.append(f"{folder}: placeholder mismatch for {label}")
    return errors


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("locales", nargs="+")
    args = parser.parse_args()
    errors = check(Path.cwd(), args.locales)
    if errors:
        print("\n".join(errors), file=sys.stderr)
        sys.exit(1)
    print("Resource parity passed for", ", ".join(args.locales))
