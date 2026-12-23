"""Replaces ${NAME} in a file with the variables of the GitHub environment (or of the shell).

envsubst would silently write an empty text for a missing variable.
"""
import json
import os
import re
import sys

values = {**os.environ, **json.loads(os.environ.get("VARIABLES", "{}"))}
path = sys.argv[1]
with open(path) as file:
    text = file.read()

missing = sorted({name for name in re.findall(r"\$\{(\w+)}", text) if not values.get(name)})
if missing:
    sys.exit("No value for: " + ", ".join(missing))

with open(path, "w") as file:
    file.write(re.sub(r"\$\{(\w+)}", lambda match: values[match.group(1)], text))
