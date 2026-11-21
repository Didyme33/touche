#!/usr/bin/env python3
"""
Construit un dictionnaire Touche (`assets/dict/<langue>.dict`) à partir de trois sources :

- **la fréquence parlée** : des sous-titres de films (OpenSubtitles 2018, via OPUS), proches de
  la langue des messages. On y compte les mots et les couples de mots qui se suivent ;
- **la liste des mots valides** : listes AOSP / HeliBoard (`main_<langue>.combined`, Apache 2.0,
  et `main_<langue>__experimental.combined`, corpus de Leipzig sous CC BY 4.0). Elles filtrent les
  fautes des sous-titres et apportent le vocabulaire écrit absent des films ;
- **les mots grossiers** : marqués `possibly_offensive` dans ces listes. Touche ne les propose
  jamais d'office (ni correction vers eux, ni prédiction), seulement si on les tape.

Usage :
    build_dict.py --lang fr --subs subs_fr.txt --lex main_fr.combined main_fr__experimental.combined \
                  --out ../app/src/main/assets/dict/fr.dict --words 150000

Format du fichier produit : voir `Dictionary.kt` (lecteur) et `write()` plus bas.
"""
import argparse
import math
import re
import struct
import sys
import unicodedata
from collections import Counter, defaultdict
from multiprocessing import Pool

LETTERS = r"[^\W\d_]"
TOKEN = re.compile(rf"{LETTERS}+(?:['-]{LETTERS}+)*|[.!?…]+|[,;:]|\d+")
TAGS = re.compile(r"<[^>]*>|\{[^}]*\}|\[[^\]]*\]")
END = set(".!?…")
BOS = "<s>"

# Lettres seules admises comme mots.
SINGLE = {"fr": {"a", "à", "y", "ô"}, "en": {"a", "i"}}

Q_SCALE = 12.0  # coût stocké = round(-ln(p) * 12), sur un octet


def key_of(word: str) -> str:
    """Clé de recherche : minuscules, sans accents, sans apostrophes ni traits d'union."""
    w = word.lower().replace("œ", "oe").replace("æ", "ae").replace("ß", "ss")
    w = unicodedata.normalize("NFD", w)
    return "".join(c for c in w if unicodedata.category(c) != "Mn" and c not in "'-")


def clean(line: str) -> str:
    line = TAGS.sub(" ", line.replace("’", "'").replace("`", "'"))
    return line.strip().lstrip("-–— ").strip()


SENTENCE, BREAK = 0, 1


STRICT = set()   # liste AOSP d'origine, sans le bruit des corpus : sert à réparer l'OCR
LANG = ""


def init_worker(strict, lang, vocab=None):
    global STRICT, LANG, VOCAB
    STRICT, LANG = strict, lang
    if vocab is not None:
        VOCAB = vocab


def ocr_fix(t: str) -> str:
    """Les sous-titres reconnus par OCR confondent I et l : « Ie » → « le », « I'ai » → « l'ai »."""
    if "I" in t and not t.isupper():
        tl = t.lower()
        if tl not in STRICT:
            t2 = t.replace("I", "l")
            if t2.lower() in STRICT:
                return t2
    if LANG == "en" and (t == "l" or t.startswith("l'") and t[2:] in ("m", "ll", "ve", "d")):
        return "I" + t[1:]
    return t


def tokens(line: str):
    """(mot, en_début_de_phrase), ou SENTENCE (fin de phrase) / BREAK (virgule, nombre)."""
    start = True
    for m in TOKEN.finditer(clean(line)):
        t = ocr_fix(m.group(0))
        if t[0] in END:
            yield SENTENCE
            start = True
        elif t[0] in ",;:" or t[0].isdigit():
            yield BREAK
        else:
            yield (t, start)
            start = False


# --- Passe 1 : mots ---------------------------------------------------------------------------

def count_words(lines):
    lower = Counter()
    forms = defaultdict(Counter)
    for line in lines:
        for tok in tokens(line):
            if not isinstance(tok, tuple):
                continue
            t, start = tok
            lw = t.lower()
            lower[lw] += 1
            # La casse ne compte qu'en milieu de phrase, et pas dans les lignes en capitales.
            if not start and not (t.isupper() and len(t) > 1):
                forms[lw][t] += 1
    return lower, forms


def chunks(path, n):
    buf = []
    with open(path, encoding="utf-8", errors="replace") as f:
        for line in f:
            buf.append(line)
            if len(buf) >= n:
                yield buf
                buf = []
    if buf:
        yield buf


# --- Passe 2 : couples de mots ---------------------------------------------------------------

VOCAB = {}


def count_pairs(lines):
    pairs = Counter()
    # prev : index du mot précédent, -1 en tête de phrase, -2 après une coupure ou un mot inconnu.
    for line in lines:
        prev = -1
        for tok in tokens(line):
            if tok == SENTENCE:
                prev = -1
                continue
            if tok == BREAK:
                prev = -2
                continue
            i = VOCAB.get(tok[0].lower(), -2)
            if i >= 0 and prev != -2:
                pairs[(prev, i)] += 1
            prev = i
    return pairs


def read_lexicon(paths):
    words, offensive = {}, set()  # (les drapeaux des listes sont trop larges : voir --offensive)
    for p in paths:
        with open(p, encoding="utf-8") as f:
            for line in f:
                if not line.startswith(" word="):
                    continue
                fields = dict(kv.split("=", 1) for kv in line.strip().split(",") if "=" in kv)
                w = fields.get("word")
                if not w:
                    continue
                try:
                    fv = int(fields.get("f", "0"))
                except ValueError:
                    fv = 0
                w = w.replace("’", "'")
                if fv > words.get(w, -1):
                    words[w] = fv
                if fields.get("possibly_offensive") == "true" or "offensive" in fields.get("flags", ""):
                    offensive.add(w.lower())
    return words, offensive


def read_list(path):
    with open(path, encoding="utf-8") as f:
        return [l.strip() for l in f if l.strip() and not l.startswith("#")]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--lang", required=True)
    ap.add_argument("--subs", required=True)
    ap.add_argument("--lex", nargs="+", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--words", type=int, default=150000)
    ap.add_argument("--next", type=int, default=12, help="mots suivants gardés par mot")
    ap.add_argument("--next-max", type=int, default=256, help="mots suivants gardés après les mots les plus courants")
    ap.add_argument("--jobs", type=int, default=12)
    ap.add_argument("--extra", help="mots de messagerie à ajouter (un par ligne)")
    ap.add_argument("--offensive", help="mots grossiers, jamais proposés d'office (un par ligne)")
    a = ap.parse_args()

    lex, _ = read_lexicon(a.lex)
    strict = {w.lower() for w in read_lexicon(a.lex[:1])[0]}
    offensive = set(read_list(a.offensive)) if a.offensive else set()
    lex_lower = defaultdict(list)
    for w, fv in lex.items():
        lex_lower[w.lower()].append((fv, w))
    print(f"lexique : {len(lex)} formes, {len(offensive)} grossières", file=sys.stderr)

    lower, forms = Counter(), defaultdict(Counter)
    with Pool(a.jobs, initializer=init_worker, initargs=(strict, a.lang)) as pool:
        for lw, fm in pool.imap_unordered(count_words, chunks(a.subs, 200_000)):
            lower.update(lw)
            for k, c in fm.items():
                forms[k].update(c)
    total = sum(lower.values())
    print(f"sous-titres : {total} mots, {len(lower)} distincts", file=sys.stderr)

    # Correspondance log(fréquence sous-titres) ≈ α·f + β sur les mots communs, pour placer les
    # mots présents seulement dans les listes écrites.
    xs, ys = [], []
    for lw, c in lower.items():
        if c >= 20 and lw in lex_lower:
            xs.append(max(fv for fv, _ in lex_lower[lw]))
            ys.append(math.log(c))
    n = len(xs)
    mx, my = sum(xs) / n, sum(ys) / n
    alpha = sum((x - mx) * (y - my) for x, y in zip(xs, ys)) / sum((x - mx) ** 2 for x in xs)
    beta = my - alpha * mx
    print(f"log(n) ≈ {alpha:.4f}·f + {beta:.2f} ({n} mots communs)", file=sys.stderr)

    single = SINGLE.get(a.lang, set())

    def acceptable(lw):
        if len(lw) == 1 and lw not in single:
            return False
        return not lw.startswith("'") and not lw.endswith("-")

    # Score de chaque mot : moyenne pondérée des deux sources en log.
    cand = {}
    for lw, c in lower.items():
        if not acceptable(lw):
            continue
        in_lex = lw in lex_lower
        if not in_lex and c < 300:   # inconnu des listes : seulement s'il est très fréquent (« ouais »)
            continue
        if c < 3:
            continue
        s = math.log(c)
        if in_lex:
            s = 0.7 * s + 0.3 * (alpha * max(fv for fv, _ in lex_lower[lw]) + beta)
        cand[lw] = s
    for lw, lst in lex_lower.items():
        if lw in cand or not acceptable(lw):
            continue
        fv = max(f for f, _ in lst)
        if fv >= 60:
            cand[lw] = alpha * fv + beta - 1.0  # absent du parlé : un peu moins probable
    if a.extra:
        # Abréviations de messagerie, absentes des films : au niveau d'un mot familier courant
        # (3000ᵉ), ou au rang donné après le mot (« chevillère 40000 »).
        ranked = sorted(cand.values(), reverse=True)
        for line in read_list(a.extra):
            w, *rank = line.split()
            ref = ranked[min(int(rank[0]) if rank else 3000, len(ranked) - 1)]
            cand[w.lower()] = max(cand.get(w.lower(), ref), ref)
    chosen = sorted(cand, key=lambda w: -cand[w])[: a.words]

    # Forme affichée : la casse la plus courante en milieu de phrase, sinon celle des listes.
    display = []
    for lw in chosen:
        fm = forms.get(lw)
        if fm and sum(fm.values()) >= 5:
            low = fm.get(lw, 0)
            best = fm.most_common(1)[0][0]
            disp = lw if low >= 0.3 * sum(fm.values()) else best
        elif lw in lex_lower:
            disp = max(lex_lower[lw])[1]
        else:
            disp = lw
        display.append(disp)

    # Probabilités unigrammes normalisées sur le vocabulaire retenu.
    z = sum(math.exp(cand[w]) for w in chosen)
    uni_q = [min(255, round(-(cand[w] - math.log(z)) * Q_SCALE)) for w in chosen]

    vocab = {lw: i for i, lw in enumerate(chosen)}
    pairs = Counter()
    with Pool(a.jobs, initializer=init_worker, initargs=(strict, a.lang, vocab)) as pool:
        for p in pool.imap_unordered(count_pairs, chunks(a.subs, 200_000)):
            pairs.update(p)
    print(f"couples : {len(pairs)}", file=sys.stderr)

    first = Counter()
    nexts = defaultdict(list)
    for (p, i), c in pairs.items():
        if c >= 3:
            nexts[p].append((c, i))
        first[p] += c
    big = {}
    for p, lst in nexts.items():
        lst.sort(reverse=True)
        # Après un mot très courant (« un », « le », « je »), bien plus de suites comptent :
        # « un test » n'est que le 135ᵉ après « un ». Le nombre gardé suit √(occurrences).
        n = max(a.next, min(a.next_max, round(math.sqrt(first[p]) / 2)))
        keep = lst[: max(n, a.next * 2) if p == -1 else n]
        big[p] = sorted((i, min(255, round(-math.log(c / first[p]) * Q_SCALE))) for c, i in keep)

    flags = [1 if lw in offensive else 0 for lw in chosen]
    write(a.out, display, uni_q, flags, big)


def write(path, words, uni_q, flags, big):
    """
    Fichier petit-boutiste, lu par projection mémoire :

        en-tête   "TDIC", version u32, nMots u32, nNœuds u32, nListe u32, nSuivants u32
        mots      début u32[nMots+1] dans le bloc UTF-8, puis le bloc (aligné sur 4)
        coût      u8[nMots]  (−ln p × 12)
        drapeaux  u8[nMots]  (1 = grossier)
        nœuds     lettre u16, enfants début u32, nb enfants u16, mots début u32, nb mots u8,
                  meilleur coût dessous u8 — une table par champ (alignées)
        liste     u32[nListe] : mots de chaque nœud
        suivants  début u32[nMots+2] (index nMots = début de phrase), suivant u32[], coût u8[]
    """
    n = len(words)
    # Trie sur les clés, construit en largeur pour des enfants contigus.
    root = {}
    for i, w in enumerate(words):
        node = root
        for ch in key_of(w):
            node = node.setdefault(ch, {})
        node.setdefault("", []).append(i)

    order = [root]
    meta = []
    head = 0
    while head < len(order):
        node = order[head]
        head += 1
        kids = sorted(k for k in node if k)
        meta.append(kids)
        order.extend(node[k] for k in kids)
    # Index des nœuds : les enfants de order[j] sont contigus, dans l'ordre d'ajout.
    child_start, idx = [], 1
    for kids in meta:
        child_start.append(idx)
        idx += len(kids)
    letters = [0] * len(order)
    for j, kids in enumerate(meta):
        for t, k in enumerate(kids):
            letters[child_start[j] + t] = ord(k)

    word_lists, list_start, list_count = [], [], []
    for node in order:
        ids = sorted(node.get("", []), key=lambda i: uni_q[i])
        list_start.append(len(word_lists))
        list_count.append(len(ids))
        word_lists.extend(ids)

    best = [255] * len(order)
    for j in range(len(order) - 1, -1, -1):
        b = min((uni_q[i] for i in order[j].get("", []) if not flags[i]), default=255)
        for t in range(len(meta[j])):
            b = min(b, best[child_start[j] + t])
        best[j] = b

    blob = bytearray()
    starts = []
    for w in words:
        starts.append(len(blob))
        blob += w.encode("utf-8")
    starts.append(len(blob))
    while len(blob) % 4:
        blob.append(0)

    big_start, big_next, big_q = [], [], []
    for p in list(range(n)) + [-1]:
        big_start.append(len(big_next))
        for i, q in big.get(p, []):
            big_next.append(i)
            big_q.append(q)
    big_start.append(len(big_next))

    def pad(b):
        while len(b) % 4:
            b.append(0)
        return b

    nn = len(order)
    with open(path, "wb") as f:
        f.write(b"TDIC" + struct.pack("<5I", 1, n, nn, len(word_lists), len(big_next)))
        f.write(struct.pack(f"<{n + 1}I", *starts))
        f.write(blob)
        f.write(pad(bytearray(uni_q)))
        f.write(pad(bytearray(flags)))
        f.write(pad(bytearray(struct.pack(f"<{nn}H", *letters))))
        f.write(struct.pack(f"<{nn}I", *child_start))
        f.write(pad(bytearray(struct.pack(f"<{nn}H", *[len(k) for k in meta]))))
        f.write(struct.pack(f"<{nn}I", *list_start))
        f.write(pad(bytearray(list_count)))
        f.write(pad(bytearray(best)))
        f.write(struct.pack(f"<{len(word_lists)}I", *word_lists))
        f.write(struct.pack(f"<{n + 2}I", *big_start))
        f.write(struct.pack(f"<{len(big_next)}I", *big_next))
        f.write(pad(bytearray(big_q)))
    print(f"{path} : {n} mots, {nn} nœuds, {len(big_next)} suivants", file=sys.stderr)


if __name__ == "__main__":
    main()
