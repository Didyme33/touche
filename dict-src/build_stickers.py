# Paquet de stickers de départ (app/src/main/assets/stickers), à partir des emoji Noto.
#   P=dossier de travail ; P/noto/<cp>.png : images 512 px de
#     https://raw.githubusercontent.com/googlefonts/noto-emoji/main/2D/png/512/emoji_u<cp>.png
#   python3 build_stickers.py P      → P/html/*.html et P/out/pack.tsv
#   pour chaque page : chromium --headless --no-sandbox --disable-gpu --hide-scrollbars
#     --default-background-color=00000000 --virtual-time-budget=4000 --window-size=512,512
#     --screenshot=P/out/<nom>.png file://P/html/<nom>.html
import sys, os, base64
P = sys.argv[1]
# (point de code, légende, couleur du texte, mots clés)
S = [
 ("1f44f","Bravo !","#E8364F","bravo|félicitations|gg|applaudir"),
 ("1f64f","Merci !","#2C55E0","merci|stp|s'il te plaît"),
 ("1f44b","Coucou !","#E08A00","coucou|salut|hello|bonjour"),
 ("1f634","Bonne nuit","#5B3FD0","bonne nuit|dodo|dormir"),
 ("1f3c3","J'arrive !","#1D8F5A","j'arrive|en route|arrive"),
 ("1f929","Trop bien !","#E8364F","trop bien|génial|top|super"),
 ("1f605","Oups…","#E08A00","oups|pardon|désolé"),
 ("1f602","Mdr","#2C55E0","mdr|lol|ptdr|rire"),
 ("1f618","Bisous","#D6337A","bisous|bisou|bises"),
 ("2615","Un café ?","#8A4B1F","café|pause|caf"),
 ("1f4aa","Courage !","#E8364F","courage|force|motivation"),
 ("1f914","Hmm…","#5B3FD0","hmm|réfléchir|euh"),
 ("1f44d","Ok !","#1D8F5A","ok|d'accord|ça marche|oui"),
 ("1f382","Joyeux\nanniversaire","#D6337A","anniversaire|joyeux anniversaire|anniv"),
 ("23f0","En retard !","#E8364F","retard|en retard|vite"),
 ("2764","Je t'aime","#E8364F","je t'aime|amour|love"),
 ("1f973","Youpi !","#5B3FD0","youpi|fête|yes|trop content"),
 ("1f62d","Snif","#2C55E0","snif|triste|pleurer"),
 ("1f917","Câlin","#E08A00","câlin|calin|hug"),
 ("1f355","À table !","#E8364F","à table|manger|faim|pizza"),
 ("1f631","Quoi ?!","#5B3FD0","quoi|choc|sérieux|omg"),
 ("1f644","Bof","#6A7180","bof|mouais|pfff"),
 ("1f970","Trop mignon","#D6337A","mignon|trop mignon|chou"),
 ("1f389","Félicitations !","#1D8F5A","félicitations|bravo|fête"),
]
tsv = []
for i,(cp,cap,col,kw) in enumerate(S):
    img = base64.b64encode(open(f"{P}/noto/{cp}.png","rb").read()).decode()
    lines = cap.split("\n"); longest = max(len(l) for l in lines)
    fs = 96 if longest <= 7 else 84 if longest <= 11 else 74 if longest <= 13 else 64
    emo = 330 if len(lines) == 1 else 290
    o = 7  # épaisseur du contour blanc
    sh = ",".join(f"drop-shadow({dx}px {dy}px 0 #fff)" for dx,dy in [(o,0),(-o,0),(0,o),(0,-o),(5,5),(-5,5),(5,-5),(-5,-5)])
    html = f"""<!DOCTYPE html><html><head><meta charset="utf-8">
<link href="https://fonts.googleapis.com/css2?family=Baloo+2:wght@800&display=block" rel="stylesheet">
<style>html,body{{margin:0;background:transparent}}
.s{{width:512px;height:512px;display:flex;flex-direction:column;align-items:center;justify-content:center;
filter:{sh} drop-shadow(0 4px 6px rgba(0,0,0,.28))}}
img{{width:{emo}px;height:{emo}px;display:block}}
.t{{font-family:'Baloo 2';font-weight:800;font-size:{fs}px;line-height:.95;color:{col};text-align:center;margin-top:-18px;
-webkit-text-stroke:0;letter-spacing:-.01em;white-space:pre}}</style></head>
<body><div class="s"><img src="data:image/png;base64,{img}"><div class="t">{cap}</div></div></body></html>"""
    name = f"{i+1:02d}_{cp}"
    open(f"{P}/html/{name}.html","w").write(html)
    tsv.append(f"{name}.png\t{kw}")
open(f"{P}/out/pack.tsv","w").write("\n".join(tsv)+"\n")
