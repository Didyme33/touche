# Paquets de stickers de départ (app/src/main/assets/stickers), à partir des emoji Noto.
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
 # Paquet 2 (0.9.6)
 ("1f60e","La classe","#2C55E0","la classe|classe|stylé|cool"),
 ("1f971","Crevé…","#5B3FD0","crevé|fatigué|épuisé|ko"),
 ("1f912","Malade","#1D8F5A","malade|pas bien|fièvre|patraque"),
 ("1f91e","Croise\nles doigts","#E08A00","croise les doigts|bonne chance|chance"),
 ("1f37b","Santé !","#E08A00","santé|apéro|tchin|bière"),
 ("1f3e0","Je rentre","#1D8F5A","je rentre|maison|à la maison"),
 ("1f64c","Enfin !","#E08A00","enfin|ouf|alléluia"),
 ("1f621","Grrr","#E8364F","grrr|grr|énervé|colère"),
 ("1f92b","Chut !","#5B3FD0","chut|secret|silence"),
 ("1f525","Le feu !","#E8364F","le feu|feu|incroyable|chaud"),
 ("1f4af","Carrément","#E8364F","carrément|grave|exactement|clairement"),
 ("1f937","Aucune idée","#6A7180","aucune idée|sais pas|jsp|osef"),
 ("1f926","La honte","#5B3FD0","la honte|honte|non mais|pfff"),
 ("1f381","Surprise !","#D6337A","surprise|cadeau"),
 ("1f31e","Bonne\njournée","#E08A00","bonne journée|bon matin|soleil"),
 ("1f60b","Miam !","#E8364F","miam|délicieux|bon appétit|trop bon"),
 ("1f4f2","Appelle-moi","#2C55E0","appelle-moi|appelle|rappelle-moi|tel"),
 ("1f630","Au secours","#2C55E0","au secours|stress|panique|help"),
 ("1f44c","Parfait !","#1D8F5A","parfait|nickel|impeccable"),
 ("1f91d","Marché\nconclu","#2C55E0","marché conclu|deal|tope là"),
 ("1f62c","Gênant…","#6A7180","gênant|malaise|aïe"),
 ("1f976","Brrr","#2C55E0","brrr|froid|caille|gelé"),
 ("1f975","Trop chaud","#E8364F","trop chaud|chaud|canicule"),
 ("1f3c6","Champion !","#E08A00","champion|gagné|victoire|bravo"),
 ("1f923","Ptdr","#E08A00","ptdr|mort de rire|xptdr|jpp"),
 ("1f97a","Steuplé…","#D6337A","steuplé|stp|pitié|please"),
 ("1f60d","Trop beau !","#E8364F","trop beau|magnifique|sublime|canon"),
 ("1f62e","Waouh","#2C55E0","waouh|wow|ouah|whaou"),
 ("1f37e","On fête ça !","#1D8F5A","on fête ça|champagne|champ"),
 ("1f697","Je pars","#2C55E0","je pars|en voiture|départ|go"),
 ("1f3d6","Vacances !","#E08A00","vacances|plage|congés|vacs"),
 ("1f4bc","Au boulot","#8A4B1F","au boulot|boulot|taf|travail"),
 ("1f495","Je pense\nà toi","#D6337A","je pense à toi|tu me manques|pensées"),
 ("1f918","Ça déchire","#5B3FD0","ça déchire|rock|trop fort"),
 ("1f44a","Check !","#E08A00","check|tope|bro"),
 ("1f64b","Moi !","#E08A00","moi|moi moi|je veux|présent"),
 ("1f645","Non !","#E8364F","non|pas question|hors de question"),
 ("1f9d0","Intéressant","#8A4B1F","intéressant|tiens tiens|voyons"),
 ("1f92f","Choqué","#E8364F","choqué|dingue|wtf|ouf"),
 ("1f922","Beurk","#1D8F5A","beurk|berk|dégoûtant|dégueu"),
 ("1f92a","N'importe\nquoi","#5B3FD0","n'importe quoi|nimp|fou|lol"),
 ("1f607","C'est pas moi","#2C55E0","c'est pas moi|innocent|ange"),
 ("1f608","Niark","#5B3FD0","niark|coquin|hihi"),
 ("1f384","Joyeux Noël","#1D8F5A","joyeux noël|noël"),
 ("1f386","Bonne année !","#5B3FD0","bonne année|nouvel an"),
 ("1f490","Pour toi","#D6337A","pour toi|fleurs|bouquet"),
 ("2614","Il pleut","#2C55E0","il pleut|pluie|parapluie"),
 ("1f60c","Tranquille","#1D8F5A","tranquille|zen|détente|relax"),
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
