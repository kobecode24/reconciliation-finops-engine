#!/usr/bin/env python3
"""The same program has the same version everywhere: in Docker Compose, in the demo, in Kubernetes and in the tools."""
import re
import subprocess
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
IMAGE = re.compile(r"""^[^#]*?(?:\bimage: *|^FROM +)["']?(?:docker\.io/)?(?:library/)?(?P<name>[a-z0-9][\w./-]*):(?P<tag>\w[\w.-]*)""")

found = defaultdict(lambda: defaultdict(list))
for file in subprocess.run(["git", "ls-files", "*.yml", "*.yaml", "*Dockerfile"],
                           cwd=ROOT, capture_output=True, text=True, check=True).stdout.split():
    for number, line in enumerate((ROOT / file).read_text().splitlines(), 1):
        if image := IMAGE.match(line):
            # "1.23.3-envoy" is another edition of 1.23.3, and quay.io has the same images as Docker Hub
            version = re.match(r"[^-]*", image["tag"])[0]
            found[image["name"].removeprefix("quay.io/")][version].append(f"{file}:{number}")

different = {name: versions for name, versions in found.items() if len(versions) > 1}
for name, versions in sorted(different.items()):
    print(f"{name} has several versions:")
    for version, places in versions.items():
        print(f"  {version}: {', '.join(places)}")
print(f"{len(found)} images")
sys.exit(1 if different else 0)
