#!/usr/bin/env python3
"""Contrôle d'un .dict : mots les plus fréquents, suites de mots. inspect_dict.py fr.dict je bonjour"""
import struct, sys, math

def load(path):
    b = open(path, "rb").read()
    assert b[:4] == b"TDIC"
    ver, n, nn, nl, nb = struct.unpack_from("<5I", b, 4)
    o = 24
    starts = struct.unpack_from(f"<{n+1}I", b, o); o += 4 * (n + 1)
    blob = b[o:o + starts[-1]]; o += (starts[-1] + 3) // 4 * 4
    words = [blob[starts[i]:starts[i+1]].decode() for i in range(n)]
    q = b[o:o + n]; o += (n + 3) // 4 * 4
    flags = b[o:o + n]; o += (n + 3) // 4 * 4
    o += (2 * nn + 3) // 4 * 4 + 4 * nn + (2 * nn + 3) // 4 * 4 + 4 * nn + (nn + 3) // 4 * 4 + (nn + 3) // 4 * 4 + 4 * nl
    bs = struct.unpack_from(f"<{n+2}I", b, o); o += 4 * (n + 2)
    bn = struct.unpack_from(f"<{nb}I", b, o); o += 4 * nb
    bq = b[o:o + nb]
    return words, q, flags, bs, bn, bq

words, q, flags, bs, bn, bq = load(sys.argv[1])
print(len(words), "mots ; 30 premiers :", " ".join(words[:30]))
print("grossiers :", sum(flags))
index = {w.lower(): i for i, w in enumerate(words)}
def show(i, label):
    lst = sorted(range(bs[i], bs[i+1]), key=lambda j: bq[j])[:10]
    print(f"{label} →", ", ".join(f"{words[bn[j]]} ({math.exp(-bq[j]/12):.0%})" for j in lst))
show(len(words), "<début de phrase>")
for w in sys.argv[2:]:
    if w.lower() in index: show(index[w.lower()], w)
    else: print(w, ": absent")
