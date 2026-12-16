#!/usr/bin/env python3
"""
Builds imdb.json.gz for OR from IMDb's public datasets (https://datasets.imdbws.com,
free for personal, non-commercial use): every well-known movie and series with its
rating, number of votes, genres, and its Arabic and original titles so the app can
match it against the names a provider uses.

usage: imdb_top.py title.basics.tsv.gz title.ratings.tsv.gz [title.akas.tsv.gz] out.json.gz
"""
import gzip, json, re, sys, datetime

MOVIE_VOTES = 3000     # a movie needs this many votes to count
SERIES_VOTES = 1500
ARAB_REGIONS = {"AE", "SA", "EG", "KW", "QA", "BH", "OM", "JO", "LB", "SY", "IQ", "MA", "DZ", "TN", "LY", "SD", "YE", "PS", "XAR"}
ARABIC = re.compile("[؀-ۿ]")


def rows(path):
    with gzip.open(path, "rt", encoding="utf-8", newline="\n") as f:
        next(f)
        for line in f:
            yield line.rstrip("\n").split("\t")


def main(basics, ratings, akas, out):
    rated = {}
    for tid, avg, votes in rows(ratings):
        rated[tid] = (float(avg), int(votes))

    picked = {}
    for r in rows(basics):
        tid, ttype, primary, original, adult, start = r[0], r[1], r[2], r[3], r[4], r[5]
        genres = r[8] if len(r) > 8 else ""
        if adult == "1" or tid not in rated:
            continue
        kind = "m" if ttype in ("movie", "tvMovie") else "s" if ttype in ("tvSeries", "tvMiniSeries") else None
        if not kind:
            continue
        avg, votes = rated[tid]
        if votes < (MOVIE_VOTES if kind == "m" else SERIES_VOTES):
            continue
        alts = [original] if original != primary and original != "\\N" else []
        picked[tid] = [kind, int(tid[2:]), primary, int(start) if start.isdigit() else 0, avg, votes,
                       "" if genres == "\\N" else genres, alts]

    if akas:
        for r in rows(akas):
            tid, title, region, lang = r[0], r[2], r[3], r[4]
            p = picked.get(tid)
            if p and (region in ARAB_REGIONS or lang == "ar") and ARABIC.search(title) and title not in p[7] and len(p[7]) < 4:
                p[7].append(title)

    data = {"v": 1, "updated": datetime.date.today().isoformat(), "m": [], "s": []}
    for p in sorted(picked.values(), key=lambda p: -p[5]):
        row = p[1:7] + ([p[7]] if p[7] else [])
        data[p[0]].append(row)
    with gzip.open(out, "wt", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, separators=(",", ":"))
    print(f"movies {len(data['m'])}, series {len(data['s'])}")


if __name__ == "__main__":
    a = sys.argv[1:]
    if len(a) == 3:
        main(a[0], a[1], None, a[2])
    elif len(a) == 4:
        main(*a)
    else:
        sys.exit(__doc__)
