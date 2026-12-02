"""Verify R03 sentence evidence with Tatoeba v1 without approving imports."""
import argparse
from collections import Counter
import csv
import hashlib
import json
from pathlib import Path
import time
import urllib.error
import urllib.request


ALLOWED_LICENSES = {"CC BY 2.0 FR", "CC0 1.0"}


def assess(row, sentence):
    russian = [item for item in sentence.get("translations", [])
               if item.get("id") == int(row["ru_id"]) and item.get("is_direct") is True]
    if len(russian) != 1:
        return "direct_link_unconfirmed"
    for data, locale, prefix, text_key in (
            (sentence, "eng", "en", "english"), (russian[0], "rus", "ru", "russian")):
        if (data.get("id") != int(row[prefix + "_id"]) or data.get("lang") != locale
                or data.get("text") != row[text_key]
                or not row[prefix + "_owner"] or data.get("owner") != row[prefix + "_owner"]):
            return prefix + "_snapshot_mismatch"
        if data.get("is_unapproved") is not False:
            return prefix + "_unapproved"
        if data.get("license") not in ALLOWED_LICENSES:
            return prefix + "_license_unconfirmed"
    return "source_checks_passed"


def evidence(cache, identifier):
    identifier = int(identifier)
    if identifier <= 0:
        raise ValueError("Invalid public Tatoeba sentence ID")
    location = cache / f"{identifier}.json"
    url = f"https://api.tatoeba.org/v1/sentences/{identifier}?showtrans=all"
    if location.exists():
        raw = location.read_bytes()
    else:
        request = urllib.request.Request(url, headers={"Accept": "application/json",
                                                       "User-Agent": "LexiFlow research audit/1.1"})
        with urllib.request.urlopen(request, timeout=15) as response:
            raw = response.read(2_000_001)
        if len(raw) > 2_000_000:
            raise ValueError("Response exceeds the evidence size limit")
        # Delay only network requests. Reviewed local snapshots can be reused without network.
        time.sleep(1.2)
        data = json.loads(raw)["data"]
        if data.get("id") != identifier or not isinstance(data.get("translations"), list):
            raise ValueError("Invalid sentence response")
        location.write_bytes(raw)
    return json.loads(raw)["data"], url, hashlib.sha256(raw).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mapping", type=Path, required=True)
    parser.add_argument("--cache", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.output.exists():
        parser.error("Choose an unused output path")
    args.cache.mkdir(parents=True, exist_ok=True)
    with args.mapping.open(encoding="utf-8-sig", newline="") as stream:
        rows = [row for row in csv.DictReader(stream)
                if row["sense_id"] and row["review_status"] == "sense_candidate_pending_license"]
    results = []
    stop = None
    for row in rows:
        identity = {key: row[key] for key in ("entry_id", "sense_id", "en_id", "ru_id")}
        try:
            data, url, sha = evidence(args.cache, row["en_id"])
            results.append(dict(identity, status=assess(row, data), url=url, sha256=sha))
        except urllib.error.HTTPError as error:
            results.append(dict(identity, status=f"http_{error.code}"))
            if error.code not in (404, 410):
                stop = str(error)
                break
            time.sleep(1.2)
        except (OSError, ValueError, KeyError) as error:
            stop = str(error)
            break
    counts = dict(Counter(row["status"] for row in results))
    payload = {"method": "Tatoeba v1 unfiltered translations, local exact direct-link and license review",
               "planned": len(rows), "reviewed": len(results), "stop": stop, "counts": counts,
               "approved_for_import": 0, "results": results}
    with args.output.open("x", encoding="utf-8") as stream:
        json.dump(payload, stream, ensure_ascii=False, indent=2)
    print(json.dumps({key: value for key, value in payload.items() if key != "results"}))


if __name__ == "__main__":
    main()
