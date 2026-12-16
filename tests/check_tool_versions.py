#!/usr/bin/env python3
"""Check that the conda pins of the upstream modules are the tool versions RustQC's documentation
claims (tests/expected_tool_versions.yml). The full-size run checks the versions that really ran;
this catches a module bump in CI, before a release run. Exits 1 on a mismatch."""
import sys
from pathlib import Path

import yaml

root = Path(__file__).resolve().parent.parent
expected = yaml.safe_load((root / "tests" / "expected_tool_versions.yml").read_text())
errors = []
for tool, version in expected["upstream"].items():
    mods = expected["modules"][tool]
    for mod in [mods] if isinstance(mods, str) else mods:
        env = yaml.safe_load((root / mod / "environment.yml").read_text())
        pins = [d.split("::")[-1] for d in env["dependencies"] if isinstance(d, str)]
        found = [p.split("=")[1] for p in pins if p.split("=")[0] == tool]
        if found != [version]:
            errors.append(f"{mod}/environment.yml pins {tool} {found or 'nothing'}, the docs claim {version}")
for e in errors:
    print("FAIL:", e)
if errors:
    sys.exit(1)
print(f"OK: {sum(len(v) if isinstance(v, list) else 1 for v in expected['modules'].values())} modules pin the documented tool versions")
