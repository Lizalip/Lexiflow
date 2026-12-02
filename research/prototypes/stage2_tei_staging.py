"""Rebuild review-only multilingual candidates from checksummed FreeDict TEI."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import tarfile
import unicodedata
import xml.etree.ElementTree as ET


VERSION = "2025.11.23"
LANGUAGES = {"de": "deu", "it": "ita", "fr": "fra", "es": "spa"}
REVIEW_SPELLINGS = {"de": {"Schal", "schal", "Zittern", "zittern"}}
TEI = "{http://www.tei-c.org/ns/1.0}"
XML_LANG = "{http://www.w3.org/XML/1998/namespace}lang"
LICENSE_URL = "https://creativecommons.org/licenses/by-sa/3.0/legalcode"


def nodes(element, path):
    return element.findall("/".join(TEI + part for part in path.split("/")))


def wording(element):
    value = unicodedata.normalize("NFC", " ".join("".join(element.itertext()).split()))
    if not value or any(token in value for token in ("[[", "]]", "{{", "}}", "\ufffd")):
        return None
    if any(unicodedata.category(char) in {"Cc", "Cs"} for char in value):
        return None
    return value


def values(elements):
    return list(dict.fromkeys(value for element in elements if (value := wording(element))))


def read_source(folder, output, pair, source, target):
    archive = folder / f"freedict-{pair}-{VERSION}.src.tar.xz"
    expected, filename = archive.with_name(archive.name + ".sha512").read_text(
        encoding="ascii").strip().split(maxsplit=1)
    with archive.open("rb") as stream:
        actual = hashlib.file_digest(stream, "sha512").hexdigest()
    if filename.strip().lstrip("*") != archive.name or expected.lower() != actual:
        raise ValueError(f"{archive.name}: SHA-512 does not match local sidecar")

    with tarfile.open(archive, "r:xz") as bundle:
        with bundle.extractfile(f"{pair}/{pair}.tei") as stream:
            root = ET.parse(stream).getroot()
        with bundle.extractfile(f"{pair}/COPYING") as stream:
            license_text = stream.read()
    header = nodes(root, "teiHeader/fileDesc")[0]
    publication = nodes(header, "publicationStmt/availability")[0]
    source_desc = nodes(header, "sourceDesc")[0]
    body = nodes(root, "text/body")[0]
    if (body.get(XML_LANG) != source
            or values(nodes(header, "editionStmt/edition")) != [VERSION]
            or LICENSE_URL not in [ref.get("target") for ref in publication.iter(TEI + "ref")]
            or not license_text.strip()):
        raise ValueError(f"{pair}: source language, edition or license mismatch")
    (output / f"{pair}-COPYING.txt").write_bytes(license_text)
    metadata = {
        "pair": pair, "version": VERSION, "archive": archive.name, "archive_sha512": actual,
        "tei_member": f"{pair}/{pair}.tei", "license_url": LICENSE_URL,
        "license_text": f"{pair}-COPYING.txt",
        "license_sha256": hashlib.sha256(license_text).hexdigest(),
        "title": values(nodes(header, "titleStmt/title")),
        "credits": values(nodes(header, "titleStmt/respStmt")),
        "source_description": values(nodes(source_desc, "p")),
        "source_urls": [ref.get("target") for ref in source_desc.iter(TEI + "ref")],
        "release_url": f"https://download.freedict.org/dictionaries/{pair}/{VERSION}/{archive.name}",
        "modifications": "NFC, whitespace cleanup, technical markup rejection, exact "
                         "deduplication inside a sense, and frequency-based headword selection",
    }

    records = []
    rejected = Counter()
    for ordinal, entry in enumerate(nodes(body, "entry"), 1):
        forms = nodes(entry, "form")
        # Typed inflections and variants must not become headwords.
        headforms = [form for form in forms if form.get("type") in (None, "lemma")]
        spellings = values(orth for form in headforms for orth in nodes(form, "orth"))
        if not spellings:
            rejected["entries_without_headword"] += 1
            continue
        entry_id = f"{pair}:{VERSION}:{ordinal}"
        senses = []
        source_senses = list(entry.iter(TEI + "sense"))
        sense_ids = {sense: f"{entry_id}:{i}" for i, sense in enumerate(source_senses, 1)}
        parents = {child: sense_ids[sense] for sense in source_senses for child in nodes(sense, "sense")}
        for sense in source_senses:
            quotes = [quote for cit in nodes(sense, "cit")
                      if cit.get("type") == "trans" and cit.get(XML_LANG) == target
                      for quote in nodes(cit, "quote")]
            translations = values(quotes)
            rejected["invalid_translations"] += sum(wording(quote) is None for quote in quotes)
            if not translations:
                # Preserve source notes and definitions for review with no inferred linkage.
                rejected["senses_without_direct_translation"] += 1
            senses.append({
                "id": sense_ids[sense],
                "parent_id": parents.get(sense),
                "translations": translations,
                "definitions_unreviewed": values(nodes(sense, "def")),
                "pos": values(nodes(sense, "gramGrp/pos")),
            })
        if not any(sense["translations"] for sense in senses):
            rejected["entries_without_direct_translation"] += 1
            continue
        records.append({
            "id": entry_id, "spellings": spellings, "pos": values(nodes(entry, "gramGrp/pos")),
            "forms": [{"type": form.get("type"), "orth": values(nodes(form, "orth")),
                       "pron_unreviewed": values(nodes(form, "pron"))} for form in forms],
            "senses": senses,
        })
    return metadata, records, dict(rejected)


def write_jsonl(path, records):
    with path.open("w", encoding="utf-8", newline="\n") as stream:
        for record in records:
            stream.write(json.dumps(record, ensure_ascii=False, sort_keys=True) + "\n")


def stage(archives, frequencies, output, languages):
    output.mkdir(parents=True, exist_ok=False)
    results = {}
    for language in languages:
        code = LANGUAGES[language]
        forward = f"{code}-rus"
        reverse = f"rus-{code}"
        src, entries, rejected = read_source(archives, output, forward, language, "ru")
        rev_src, rev_entries, rev_rejected = read_source(archives, output, reverse, "ru", language)
        shortlist = frequencies / f"{language}_candidates.jsonl"
        present = {spelling for entry in entries for spelling in entry["spellings"]}
        selected = {}
        required = REVIEW_SPELLINGS.get(language, set()) & present
        with shortlist.open(encoding="utf-8") as stream:
            for line in stream:
                candidate = json.loads(line)
                if candidate["source_pair"] != forward:
                    raise ValueError(f"{shortlist}: unexpected source pair")
                spellings = [s for s in candidate["spellings"] if s in present]
                reserved = required - selected.keys() - set(spellings)
                if len(selected.keys() | set(spellings)) + len(reserved) <= 5000:
                    for spelling in spellings:
                        selected.setdefault(spelling, candidate["rank"])
        if not required <= selected.keys():
            raise ValueError(f"{shortlist}: missing designated case-sensitive review spellings")
        entries = [dict(entry, selected_spellings=[s for s in entry["spellings"] if s in selected])
                   for entry in entries if any(s in selected for s in entry["spellings"])]
        senses = [sense for entry in entries for sense in entry["senses"]]
        direct = {(spelling, ru) for entry in entries for spelling in entry["selected_spellings"]
                  for sense in entry["senses"] for ru in sense["translations"]}
        independent_reverse = {(translation, ru) for entry in rev_entries for ru in entry["spellings"]
                               for sense in entry["senses"] for translation in sense["translations"]
                               if translation in selected}
        write_jsonl(output / f"{language}-entries.jsonl", entries)
        write_jsonl(output / f"{language}-rank.jsonl",
                    ({"spelling": spelling, "rank": rank} for spelling, rank in selected.items()))
        results[language] = {
            "sources": [src, rev_src],
            "shortlist_sha256": hashlib.sha256(shortlist.read_bytes()).hexdigest(),
            "unique_spellings": len(selected), "entries": len(entries),
            "senses": sum(bool(sense["translations"]) for sense in senses),
            "translations": sum(len(sense["translations"]) for sense in senses),
            "forms": sum(len(form["orth"]) for entry in entries
                         for form in entry["forms"] if form["type"] not in (None, "lemma")),
            "pron_unreviewed": sum(len(form["pron_unreviewed"]) for entry in entries for form in entry["forms"]),
            "definitions_unreviewed": sum(len(sense["definitions_unreviewed"]) for sense in senses),
            "ipa": 0, "definitions": 0, "cefr": 0, "examples": 0,
            "rejected_source_records": {forward: rejected, reverse: rev_rejected},
            "reverse_exact_spelling_pairs_diagnostic": len(direct & independent_reverse),
        }
    manifest = {"status": "research_only", "app_package": False, "languages": results}
    (output / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
                                          encoding="utf-8", newline="\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--archives", type=Path, required=True)
    parser.add_argument("--frequencies", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--languages", nargs="+", choices=LANGUAGES, default=list(LANGUAGES))
    args = parser.parse_args()
    stage(args.archives, args.frequencies, args.output, dict.fromkeys(args.languages))


if __name__ == "__main__":
    main()
