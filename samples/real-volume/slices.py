#!/usr/bin/env python3
"""Cuts real rows into files of the same size, for the load and failure tests.

    python3 samples/real-volume/slices.py --files 7 --rows 20000 --out samples/real-volume/out/slices
    python3 samples/real-volume/slices.py --rows 20000 --count      # how many files are there?

From another script:

    from slices import Slices
    content = Slices(20_000).file(3)        # the bytes of file number 3, from 0

File number i has the rows i * n to (i + 1) * n - 1 of the prepared files. So the same parameters always
give the same bytes, and no row is in two files. The column "row" is the number of the row in the prepared
files. Real rows can look the same, this number cannot. The rows come from prepare.py, run it first.
"""
import argparse
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent


class Slices:
    def __init__(self, rows, folder=None):
        """rows: per file. folder: with the rows-*.csv of prepare.py, one line for each row."""
        if rows < 1:
            raise ValueError("A file needs at least one row")
        self.rows = rows
        self.parts = sorted(pathlib.Path(folder or default_folder()).glob("rows-*.csv"))
        if not self.parts:
            raise FileNotFoundError("No prepared rows, run prepare.py first")
        self.header, self.lines = None, []
        for part in self.parts:
            header, *lines = part.read_bytes().splitlines(keepends=True)
            if self.header not in (None, header):
                raise ValueError(f"{part} has other columns than {self.parts[0]}")
            self.header = header
            self.lines += lines

    def __len__(self):
        """How many full files there are."""
        return len(self.lines) // self.rows

    def file(self, number):
        """The bytes of one file. Never starts again from the beginning, a row would be there twice."""
        if not 0 <= number < len(self):
            raise IndexError(f"File {number} does not exist: {len(self.lines):,} rows are enough for {len(self)} files with {self.rows:,}")
        return self.header + b"".join(self.lines[number * self.rows:(number + 1) * self.rows])


def default_folder():
    found = sorted({path.parent for path in HERE.glob("*/out/rows-*.csv")})
    if len(found) > 1:
        raise ValueError("Several data sets are prepared, name the folder: " + ", ".join(map(str, found)))
    return found[0] if found else HERE


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--files", type=int, default=7)
    parser.add_argument("--rows", type=int, default=20_000, help="rows in each file")
    parser.add_argument("--out", type=pathlib.Path, default=HERE / "out" / "slices")
    parser.add_argument("--source", type=pathlib.Path, help="folder of prepare.py, if there are several")
    parser.add_argument("--count", action="store_true", help="only say how many files there are")
    options = parser.parse_args()
    try:
        slices = Slices(options.rows, options.source)
        if options.count:
            print(f"{len(slices.lines):,} rows, {len(slices)} files with {options.rows:,}")
            return
        if not 1 <= options.files <= len(slices):
            raise ValueError(f"There are {len(slices)} files with {options.rows:,} rows, not {options.files}")
    except (ValueError, FileNotFoundError) as error:
        sys.exit(str(error))
    options.out.mkdir(parents=True, exist_ok=True)
    for number in range(options.files):
        (options.out / f"slice-{number:03}.csv").write_bytes(slices.file(number))
    print(f"{options.files} files with {options.rows:,} rows in {options.out}")


if __name__ == "__main__":
    main()
