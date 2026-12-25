#!/usr/bin/env python3
"""Every link from a document to another file or heading of this repository has to lead somewhere. Links to other sites are not
checked, because those sites can be down."""
import re
import subprocess
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LINK = re.compile(r"""(?:\]\(|src="|href="|srcset=")([^)"\s]+)""")


def text(document):
    """Without code blocks, which can contain anything."""
    return re.sub(r"```.*?```", "", document.read_text(), flags=re.S)


def anchors(document):
    """The names that GitHub gives to the headings."""
    seen, result = Counter(), set()
    for heading in re.findall(r"^#{1,6} (.+)$", text(document), re.M):
        plain = re.sub(r"[`*_]", "", re.sub(r"\[([^]]*)]\([^)]*\)", r"\1", heading.strip()))
        name = re.sub(r"[^\w\- ]", "", plain.lower()).replace(" ", "-")
        result.add(f"{name}-{seen[name]}" if seen[name] else name)
        seen[name] += 1
    return result


def main():
    files = {ROOT / name for name in subprocess.run(["git", "ls-files"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.splitlines()}
    known = files | {folder for file in files for folder in file.parents}
    documents = sorted(file for file in files if file.suffix == ".md" and file.exists())
    wrong = []
    for document in documents:
        for link in LINK.findall(text(document)):
            if re.match(r"[a-z]+:", link):
                continue
            path, _, anchor = link.partition("#")
            target = (document.parent / path).resolve() if path else document
            if target not in known or anchor and target.suffix == ".md" and anchor not in anchors(target):
                wrong.append(f"{document.relative_to(ROOT)}: {link}")
    print("\n".join(wrong) or f"All links of {len(documents)} documents are right")
    return bool(wrong)


if __name__ == "__main__":
    sys.exit(main())
