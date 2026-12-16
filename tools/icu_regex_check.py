#!/usr/bin/env python3
# Checks that every Regex in the app compiles with ICU, the engine Android uses (needs python3-icu).
# usage: python3 tools/icu_regex_check.py app/src/main/java/com/iptv/tv
import re, sys, glob, icu
# Pull every Regex("...") / Regex("""...""") from the Kotlin sources and compile it with ICU, as Android does.
bad = 0
for f in sorted(glob.glob(sys.argv[1] + "/*.kt")):
    src = open(f, encoding="utf-8").read()
    for m in re.finditer(r'Regex\(\s*("""(.*?)"""|"((?:[^"\\]|\\.)*)")', src, re.S):
        pat = m.group(2) if m.group(2) is not None else m.group(3).encode().decode("unicode_escape").encode("latin-1").decode("utf-8")
        line = src[:m.start()].count("\n") + 1
        try:
            icu.RegexPattern.compile(pat, 0)
            print("ok  ", f.split("/")[-1], line)
        except Exception as e:
            bad += 1
            print("FAIL", f.split("/")[-1], line, pat, "->", e)
print("failures:", bad)
sys.exit(1 if bad else 0)
