#!/usr/bin/env python3
"""What the parts of a full run of the apps' tests did together (`gradle=all` of branch-tests.yml).

  scripts/test-parts.py <folder with the reports>            fails when a test in the source ran nowhere
  scripts/test-parts.py <folder with the reports> --times    writes mobile/shared/test-times.txt again

The first reads the source by itself, so it also finds a mistake in how build.gradle.kts divides them.
"""
import collections
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

SHARED = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "mobile", "shared")
TEST = re.compile(r"@Test\b(?:\s+@\w+(?:\([^)]*\))?)*\s+(?:\w+ )*fun `?([^`(]+)`?\(")
# A class that takes longer is divided by its tests. In seconds.
LONG = 60


def in_source():
    """Every test that is written down, with those a class has from the one it extends."""
    own, above, abstract = collections.defaultdict(set), {}, set()
    for folder in ("commonTest", "jvmTest"):
        for path in glob.glob(f"{SHARED}/src/{folder}/kotlin/**/*.kt", recursive=True):
            text = open(path, encoding="utf-8").read()
            starts = [m for m in re.finditer(r"(?m)^(?:\w+ )*class \w+.*$", text)]
            for at, start in enumerate(starts):
                line = start.group()
                name = re.search(r"class (\w+)", line).group(1)
                end = starts[at + 1].start() if at + 1 < len(starts) else len(text)
                own[name] |= set(TEST.findall(text[start.start():end]))
                if "abstract " in line.split("class")[0]:
                    abstract.add(name)
                extends = re.search(r":\s*(\w+)\(", line)
                if extends:
                    above[name] = extends.group(1)
    found = set()
    for name in own:
        tests, up = set(own[name]), above.get(name)
        while up in own:
            tests |= own[up]
            up = above.get(up)
        if name not in abstract:
            found |= {(name, test) for test in tests}
    return found


def that_ran(folder):
    seconds = collections.defaultdict(float)
    for path in glob.glob(f"{folder}/**/TEST-*.xml", recursive=True):
        for case in ET.parse(path).getroot().iter("testcase"):
            name = re.sub(r"\[\w+\]$", "", case.get("classname")).rsplit(".", 1)[-1]
            test = re.sub(r"\[\w+\]$", "", case.get("name"))
            seconds[name, test] = max(seconds[name, test], float(case.get("time")))
    return seconds


def main():
    ran, wanted = that_ran(sys.argv[1]), in_source()
    if "--times" in sys.argv:
        whole = collections.Counter()
        for (name, _), took in ran.items():
            whole[name] += took
        lines = [f"{n}.{t} {round(took)}" for (n, t), took in ran.items() if whole[n] >= LONG and took >= 1]
        lines += [f"{n} {round(took)}" for n, took in whole.items() if 1 <= took < LONG]
        lines.sort(key=lambda line: (-int(line.split()[1]), line))
        with open(f"{SHARED}/test-times.txt", "w", encoding="utf-8") as out:
            out.write("# Seconds on GitHub's machine, for dividing a full run (scripts/test-parts.py <reports> --times).\n")
            out.write("\n".join(lines) + "\n")
    left_out = sorted(wanted - set(ran))
    print(f"{len(ran)} tests of {len({n for n, _ in ran})} classes ran, {len(wanted)} are in the source.")
    for name, test in left_out:
        print(f"ran nowhere: {name}.{test}")
    sys.exit(1 if left_out or not ran else 0)


main()
