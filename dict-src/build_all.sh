#!/bin/sh
# Reconstruit les dictionnaires embarqués. Données brutes (non versionnées) dans $DATA :
#   subs_<langue>.txt : 25 M premières lignes d'OpenSubtitles 2018 (OPUS, mono/<langue>.txt.gz)
#   main_*.combined   : listes AOSP / HeliBoard (codeberg.org/Helium314/aosp-dictionaries)
set -e
DATA=${DATA:-/data/touche-dict}
OUT=$(dirname "$0")/../app/src/main/assets/dict
cd "$(dirname "$0")"
python3 build_dict.py --lang fr --subs $DATA/subs_fr.txt \
  --lex $DATA/main_fr.combined $DATA/main_fr__experimental.combined \
  --extra extra_fr.txt --offensive offensive_fr.txt --out $OUT/fr.dict --words 150000 --next 32
python3 build_dict.py --lang en --subs $DATA/subs_en.txt \
  --lex $DATA/main_en_US.combined $DATA/main_en_US__experimental.combined \
  --extra extra_en.txt --offensive offensive_en.txt --out $OUT/en.dict --words 120000 --next 32
