#!/usr/bin/env python3
"""
Construit `assets/emoji/emoji.tsv` : les emoji dans l'ordre Unicode, par catégorie, avec leur nom
et leurs mots clés en français et en anglais (CLDR), pour la recherche dans le clavier.

Sources (Unicode License v3) :
  https://unicode.org/Public/emoji/16.0/emoji-test.txt
  https://github.com/unicode-org/cldr-json (annotations et annotationsDerived, fr et en)

Une ligne par emoji de base : catégorie, emoji, nom FR, mots clés FR (|), mots clés EN (|),
variantes de couleur de peau (séparées par des espaces).
"""
import json
import re
import sys

SRC = sys.argv[1] if len(sys.argv) > 1 else "/data/touche-dict/emoji"
OUT = sys.argv[2] if len(sys.argv) > 2 else "../app/src/main/assets/emoji/emoji.tsv"

GROUPS = {
    "Smileys & Emotion": 1, "People & Body": 2, "Animals & Nature": 3, "Food & Drink": 4,
    "Travel & Places": 5, "Activities": 6, "Objects": 7, "Symbols": 8, "Flags": 9,
}
TONES = set("\U0001F3FB\U0001F3FC\U0001F3FD\U0001F3FE\U0001F3FF")


def annotations(lang):
    out = {}
    for name, root in (("ann", "annotations"), ("der", "annotationsDerived")):
        d = json.load(open(f"{SRC}/{name}_{lang}.json"))[root]["annotations"]
        for k, v in d.items():
            out.setdefault(k, v)
    return out


def lookup(ann, e):
    return ann.get(e) or ann.get(e.replace("\ufe0f", "")) or {}


def main():
    fr, en = annotations("fr"), annotations("en")
    group = None
    sub = None
    base = []          # (groupe, emoji)
    hearts = []        # sous-groupe « heart » des smileys, affiché en tête des symboles (onglet ❤)
    variants = {}      # emoji de base → variantes de peau
    for line in open(f"{SRC}/emoji-test.txt", encoding="utf-8"):
        m = re.match(r"# group: (.*)", line)
        if m:
            group = GROUPS.get(m.group(1).strip())
            continue
        m = re.match(r"# subgroup: (.*)", line)
        if m:
            sub = m.group(1).strip()
            continue
        if group is None or "; fully-qualified" not in line:
            continue
        e = line.split("#", 1)[1].split()[0]
        if any(c in TONES for c in e):
            key = "".join(c for c in e if c not in TONES)
            variants.setdefault(key, []).append(e)
        elif sub == "heart":
            hearts.append((8, e))
        else:
            base.append((group, e))
    # Les cœurs de couleur d'abord (à partir de ❤️), puis les autres, avant les symboles.
    red = next(i for i, (_, e) in enumerate(hearts) if e == "\u2764\ufe0f")
    hearts = hearts[red:] + hearts[:red]
    at = next(i for i, (g, _) in enumerate(base) if g == 8)
    base[at:at] = hearts
    with open(OUT, "w", encoding="utf-8") as f:
        for g, e in base:
            a, b = lookup(fr, e), lookup(en, e)
            name = (a.get("tts") or b.get("tts") or [""])[0].replace("\t", " ")
            kf = "|".join(k.replace("’", "'") for k in a.get("default", []))
            ke = "|".join(b.get("default", []))
            f.write(f"{g}\t{e}\t{name}\t{kf}\t{ke}\t{' '.join(variants.get(e, []))}\n")
    print(f"{OUT} : {len(base)} emoji, {sum(len(v) for v in variants.values())} variantes", file=sys.stderr)


if __name__ == "__main__":
    main()
