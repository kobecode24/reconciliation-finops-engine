"""Writes the sample files that the tests of the worker read: python -m tests.write_samples"""
import json

from src.formats import FORMATS
from src.jobs import build

from tests.test_files import DAY, SAMPLES, SEED

for name in FORMATS:
    directory = SAMPLES / name
    directory.mkdir(parents=True, exist_ok=True)
    story, files = build(name, 40, SEED, False, DAY)
    for _, file_name, content in files:
        (directory / file_name).write_bytes(content)
    (directory / "expected.json").write_text(json.dumps({
        "matched": story.expected.matched, "discrepancies": story.expected.discrepancies,
        "open": story.expected.open, "currency": story.currency}) + "\n")
