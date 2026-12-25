# Touche

<p align="center">
  <img src="docs/captures/clavier.png" width="270" alt="Le clavier AZERTY, avec trois suggestions au-dessus des touches">
  <img src="docs/captures/outils.png" width="270" alt="La barre d'outils ouverte : Aide IA, Copies, GIF, Traduire, Dictée, Scanner, Réglages">
  <img src="docs/captures/emoji.png" width="270" alt="Le panneau des emoji">
  <br><sub>Captures prises sur l'émulateur Android avec Touche 0.8.2.</sub>
</p>

[English](#english) · [Français](#français)

## English

An **offline** Android keyboard for GrapheneOS (Pixel): as smooth as Gboard, without a single
typed character leaving the phone.

The interface is in English or French, following the phone (it can be forced in Settings ›
Appearance). Typing is French AZERTY, with French and English prediction.

### Install and get updates

Touche comes in two versions; pick one once and for all:

| | **Standalone** | **With Réserve** |
|---|---|---|
| For whom | Touche on its own | Touche alongside Verbatim or Glyphe |
| Models (dictation, translation, Gemma) | Downloaded by Touche on first use | Lent by [Réserve](https://github.com/Didyme33/reserve), shared between the apps |
| Network permission | Yes, for models only (Hugging Face) | None |
| File | `touche-standalone-X.Y.Z.apk` | `touche-X.Y.Z.apk` |

You switch from one to the other by installing the other APK on top, without losing anything. The
standalone version also uses Réserve if it is installed.

1. Install [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest) (`app-arm64-v8a-release.apk` on almost every recent phone). It follows GitHub releases and offers each new version.
2. On the phone, open one of these links, then tap *Import* and *Install*:
   - **[Touche standalone](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522com.didyme.touche%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252FDidyme33%252Ftouche%2522%252C%2522author%2522%253A%2522Didyme33%2522%252C%2522name%2522%253A%2522Touche%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522standalone%257Cautonome%255C%2522%252C%255C%2522invertAPKFilter%255C%2522%253Afalse%257D%2522%257D)**
   - **[Touche with Réserve](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522com.didyme.touche%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252FDidyme33%252Ftouche%2522%252C%2522author%2522%253A%2522Didyme33%2522%252C%2522name%2522%253A%2522Touche%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522standalone%257Cautonome%255C%2522%252C%255C%2522invertAPKFilter%255C%2522%253Atrue%257D%2522%257D)**, then [add Réserve as well](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Didyme33/reserve): it downloads and lends the models Touche needs for translation, dictation and *Ask Gemma*.

Without Obtainium: the APK from the [latest release](https://github.com/Didyme33/touche/releases/latest), installed by hand (again for every version).
The APK is built for arm64 processors: almost every Android phone since 2017.

SHA-256 fingerprint of the signing certificate, shown by Obtainium on the app's page:
`B7:40:FE:EE:D7:AD:22:89:50:0B:9E:36:4A:0F:8E:DF:F1:C4:1A:1C:B6:E6:61:DB:0C:7F:3B:91:9E:ED:E8:B5`.
Versions older than 20 December 2026 were signed with another key: uninstall such a version before installing the new one.

### What it does

- **Typing**: French AZERTY, two symbol pages, auto-capitalization, long press for accents and
  digits, cursor moved by sliding on the space bar, word deletion by sliding on ⌫.
- **Prediction**: three suggestions, careful autocorrection (it knows where your finger landed),
  next-word suggestions, and the words you type are learned (encrypted on the phone).
- **Gesture typing**: slide from letter to letter without lifting your finger.
- **Emoji, clipboard, GIFs and stickers**: 1,906 emoji with search in French or English, recent
  copies, your own GIFs and stickers (imported with *Share → Add to Touche*), and Klipy GIFs
  through the separate **Touche GIF** app.
- **Dictation**: Kroko writes live in French, English, German and Spanish; at each pause,
  Parakeet v3 rereads the sentence (punctuation, capitals). 11 languages in all. In French, you can
  also say the punctuation: *virgule*, *point*, *point d'interrogation*, *point à la ligne*…
- **Translation while typing**: type in your language in a strip above the keys, the field
  receives the translation: by Gemma when you press ↵ if it is installed, otherwise live by Bergamot,
  which also takes over when Gemma fails and keeps Czech and anything into Ukrainian, where it does
  better. A copied text in a foreign language is translated too.
- **AI help** (Gemma 4 E2B, all on the phone): it starts from the text it finds. Your message or your
  selection: fix mistakes, more formal, shorter, warmer, translate, summarize. A text you just copied:
  translate, summarize, explain simply, draft a reply. No text: write a message, find ideas, explain a
  word. Or say what you want in your own words, typed or dictated. Your message only changes when you tap
  *Replace my message*, and *Undo* brings it back. On a phone with a Tensor G6, a Gemma made for this
  chip (3.5 GB) answers almost twice as fast.
- **Scanner**: reads the text of a photo or a gallery image (PaddleOCR, the engine of
  [Glyphe](https://github.com/Didyme33/glyphe)); tap the words to keep, then insert, translate
  and insert, or copy them.

### Privacy

- **No network permission** in the version with Réserve. The standalone version uses the network
  for one thing only: downloading its models from Hugging Face (any other host is refused, every
  file is checked against its SHA-256). What you type or dictate never goes through it.
- No Google service, no usage statistics, no network library.
- **Microphone**: read only while dictating (permission asked on first use); the audio never
  leaves the phone.
- **Camera**: only in the scanner (permission asked on first use). The photo stays in memory and
  is never saved; the gallery goes through Android's picker, without permission.
- Learned words are encrypted (AES-GCM, key in the Android Keystore) and never learned in a
  password field or when the app asks for incognito mode. A button erases them.
- Klipy GIFs go through **Touche GIF** (module `gif/` of this repository), a separate app, the
  only one of the Touche family with network access.

The detailed documentation below (each feature, architecture, build, roadmap) is in French.

---

## Français

Clavier Android **hors ligne** pour GrapheneOS (Pixel 9 Pro XL) : aussi fluide que Gboard, sans
qu'un seul caractère tapé ne quitte le téléphone.

> État : **v0.9.7 (72 stickers sans légende ; phase 9 : le carnet des ratés et ses corrections)**. Ensuite : les retours du Pixel, puis les
> 11 langues de Verbatim.

## Installer et recevoir les mises à jour

Touche existe en deux versions, à choisir une fois pour toutes :

| | **Autonome** | **Avec Réserve** |
|---|---|---|
| Pour qui | Touche seule | Touche avec Verbatim ou Glyphe |
| Modèles (dictée, traduction, Gemma) | Téléchargés par Touche au premier usage | Prêtés par [Réserve](https://github.com/Didyme33/reserve), partagés entre les applis |
| Permission Réseau | Oui, pour les modèles seulement (Hugging Face) | Aucune |
| Fichier | `touche-standalone-X.Y.Z.apk` | `touche-X.Y.Z.apk` |

On passe de l'une à l'autre en installant l'autre APK par-dessus, sans rien perdre. La version
autonome se sert aussi de Réserve si elle est installée.

1. Installer [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest) (`app-arm64-v8a-release.apk` sur presque tous les téléphones récents). Il suit les releases GitHub et propose chaque nouvelle version.
2. Sur le téléphone, ouvrir l'un de ces liens, puis toucher *Importer* et *Installer* :
   - **[Touche autonome](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522com.didyme.touche%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252FDidyme33%252Ftouche%2522%252C%2522author%2522%253A%2522Didyme33%2522%252C%2522name%2522%253A%2522Touche%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522standalone%257Cautonome%255C%2522%252C%255C%2522invertAPKFilter%255C%2522%253Afalse%257D%2522%257D)**
   - **[Touche avec Réserve](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522com.didyme.touche%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252FDidyme33%252Ftouche%2522%252C%2522author%2522%253A%2522Didyme33%2522%252C%2522name%2522%253A%2522Touche%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522standalone%257Cautonome%255C%2522%252C%255C%2522invertAPKFilter%255C%2522%253Atrue%257D%2522%257D)**, puis [ajouter aussi Réserve](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Didyme33/reserve) : c'est elle qui télécharge et prête les modèles dont Touche a besoin pour la traduction, la dictée et *Demander à Gemma*.

Sans Obtainium : l'APK de la [dernière release](https://github.com/Didyme33/touche/releases/latest), à installer à la main (et à refaire à chaque version).
L'APK est compilé pour les processeurs arm64 : c'est le cas de presque tous les téléphones Android depuis 2017.

Empreinte SHA-256 du certificat de signature, affichée par Obtainium sur la fiche de l'appli :
`B7:40:FE:EE:D7:AD:22:89:50:0B:9E:36:4A:0F:8E:DF:F1:C4:1A:1C:B6:E6:61:DB:0C:7F:3B:91:9E:ED:E8:B5`.
Les versions antérieures au 20/12/2026 étaient signées avec une autre clé : désinstaller une telle version avant d'installer la nouvelle.

## Réglages en rubriques (v0.13)

L'app s'ouvre sur un accueil court : l'état du clavier, un champ pour l'essayer, puis les rubriques
Apparence, Frappe et gestes, Prédiction, Emoji GIF et copies, Dictée et traduction, Aide IA,
Confidentialité, Aide et version, chacune avec son état en une ligne. Dans Apparence, l'aperçu du
clavier reste collé en haut pendant qu'on règle. Le Labo (banc de fluidité, carnet des ratés,
diagnostic de la dictée) s'ouvre par un appui long sur la version, dans Aide et version.

## Français ou anglais (v0.12)

L'interface (réglages, panneaux du clavier, scanner, messages) est en français sur un téléphone en
français, en anglais sinon ; l'un ou l'autre peut être imposé dans Réglages › Apparence › Langue de
l'interface. La frappe ne change pas : AZERTY, prédiction français + anglais. Les consignes données
à Gemma restent en français (il répond dans la langue du texte). Les textes des écrans XML sont dans
`res/values` (anglais) et `res/values-fr` ; ceux du code passent par `L(fr, en)` (`Lang.kt`).
Touche GIF et le rapport du banc restent en français.

## Confidentialité

- **Aucune permission Réseau** dans la version avec Réserve. `INTERNET` est retirée du manifeste
  fusionné (`tools:node="remove"`, dans `src/reserve`), vérifiée à l'exécution et affichée dans l'app.
  La version autonome a le réseau pour une seule chose : télécharger ses modèles depuis Hugging Face
  (tout autre hôte est refusé, chaque fichier est vérifié par SHA-256). Ce qui est tapé ou dicté ne
  le traverse jamais.
- **Trois moteurs pour seules dépendances** : sherpa-onnx (fichier local, le même que Verbatim) pour
  la dictée, LiteRT-LM (celui des résumés de Verbatim) pour l'Aide IA, LiteRT (celui de
  Glyphe) pour le scanner ; CameraX pour le viseur. Ni service Google, ni statistiques d'usage, ni
  bibliothèque réseau.
- **Micro** : lu seulement pendant la dictée (permission demandée au premier usage) ; le son ne
  quitte jamais le téléphone.
- **Caméra** : seulement dans le scanner (permission demandée au premier usage). La photo reste en
  mémoire, jamais enregistrée ; la galerie passe par le sélecteur d'Android, sans permission.
- Les mesures du banc de fluidité restent en mémoire sur le téléphone ; on les copie à la main.
- Les mots appris sont chiffrés (AES-GCM, clé dans le Keystore Android) et jamais appris dans un
  champ mot de passe ni quand l'app demande la navigation privée
  (`IME_FLAG_NO_PERSONALIZED_LEARNING`). Un bouton les efface.
- Le **carnet des ratés** est éteint par défaut. Allumé, il garde seulement le mot en cause, les
  2 mots d'avant et la barre affichée. Il est chiffré de la même façon, avec les mêmes exclusions,
  et limité à 300 ratés et 30 jours. Il ne quitte le téléphone que par « Exporter ».

Les modèles (dictée, traduction, puis IA) viennent de [**Réserve**](https://github.com/Didyme33/reserve),
l'app commune à Touche et Verbatim, la seule à avoir le réseau : chaque modèle n'existe qu'une fois
sur le téléphone. La version autonome les télécharge elle-même quand Réserve n'est pas là. Les GIF de Klipy passent par **Touche GIF** (module `gif/` de ce dépôt), une
autre app à part, la seule de la famille Touche à avoir le réseau.

## Saisie gestuelle (v0.7)

- On glisse d'une lettre à l'autre sans lever le doigt ; le mot s'écrit au lever. Le geste ne
  commence que sur les lettres, avec un seul doigt, après **une largeur de touche** parcourue : en
  dessous, le glissé reste un rattrapage (la lettre sous le doigt au lever), et l'appui long, les
  glissés sur l'espace et sur ⌫, la frappe roulée ne changent pas. Pas de geste dans un mot de passe.
- Pendant le geste : un **tracé** cobalt qui pâlit vers le départ et s'efface en 0,3 s au lever, le
  **mot deviné** dans une pastille au-dessus du doigt, et les autres choix dans la barre (un aperçu
  toutes les 50 ms au plus, interrompu au lever).
- Au lever : le mot est écrit avec ses accents et apostrophes (« deja » → « déjà », « jai » → « j'ai »,
  « aujourdhui » → « aujourd'hui »), avec une majuscule si ⇧ (ou le début de phrase) la demande,
  ⇧⇧ en capitales. **L'espace vient devant le mot tracé suivant** (ou devant un mot tapé ensuite) :
  une ponctuation tapée reste collée. La barre montre les autres choix : un toucher remplace le mot.
  **⌫** juste après enlève tout le mot tracé (et l'espace mise devant) ; la barre garde les choix.
- **Élisions** : « d'appoint » se trace d'un geste, **en passant par la touche '** ou non
  (d-'-a-p-o-i-n-t ou d-a-p-o-i-n-t) ; ou bien on tape « d' » puis on trace « appoint », qui s'y colle
  sans espace (de même après « qu' », « jusqu' », « est- »). Le détour par ' n'est essayé qu'après
  les débuts de mot suivis d'une apostrophe dans le dictionnaire (« d », « qu », « aujourd », « don »
  pour *don't* : repérés au chargement, 20 à 30 ms par langue) : +1,5 ms au p95 du calcul. Mesuré sur
  les 430 mots à apostrophe des 5 000 plus courants : par la touche ', **97,2 %** du premier coup et
  100 % parmi les trois choix (visée large : 85,3 % et 94,4 %) ; sans la touche, 94,7 % et 99,8 %.
- **Décodeur** (`predict/Gesture.kt`, code maison : la bibliothèque de geste de HeliBoard est celle,
  fermée, de Google) : le tracé est rééchantillonné tous les 0,25 touche ; on parcourt l'arbre des
  dictionnaires en alignant chaque lettre sur un point du tracé (programmation dynamique façon DTW).
  Coût d'une lettre : sa distance au point (au-delà de 1,25 touche, exclue) + l'écart des points
  intermédiaires au segment qui relie les deux lettres (un virage inexpliqué coûte, une touche
  survolée en ligne droite non), puis l'écart de longueur entre le tracé et le tracé idéal, et le
  contexte (mot d'avant, fréquence, mots appris, favoris). Élagage : un coût qui ne peut plus entrer
  dans le classement arrête le calcul ; les lettres loin du tracé coupent la branche.
- **Mesuré** (`GestureTest`, gestes artificiels : visée à ±0,22 touche, virages coupés, tremblement),
  sur les 5 000 mots les plus courants : français **89,2 %** trouvés du premier coup, **97,9 %** parmi
  les trois choix ; anglais 86,0 % et 97,0 % ; visée plus large (±0,35) : 71,9 % et 85,8 %. Dans des
  phrases, avec le mot d'avant : 96 mots exacts sur 100. Calcul sur PC : médiane 2,4 ms, p95 15 ms.
  Ratés typiques : les allers-retours courts (« être » / « été »), qu'aucun tracé ne distingue.
- **Vrais gestes (v0.7.9)** : les tracés du Pixel montrent qu'un doigt fait demi-tour *avant* la
  touche visée — jusqu'à 1,4 touche au bord du clavier (« clavier » : le a, pris à 1,4 touche, était
  exclu ; le mot sortait « fléchie »). Le décodeur prolonge donc chaque vrai virage (et le lever du
  doigt) d'au plus une touche dans l'axe du mouvement, et tolère un tracé jusqu'à 30 % plus court que
  l'idéal. Gestes artificiels qui tournent jusqu'à 0,8 touche trop tôt : 72 % → **86,5 %** ; jusqu'à
  1,4 touche : 35 % → **69 %** ; au prix de 1,5 point sur les gestes nets (chiffres ci-dessus). Le
  point du lever du doigt est aussi ajouté au tracé. Le vrai tracé de « clavier » est un test.
- Émulateur (release) : du lever au mot écrit 7 à 24 ms, dont 6 à 18 ms de calcul. Le banc du Pixel
  ajoute « Geste → mot écrit » (cible : 95 % < 30 ms), le calcul seul, et la part des mots tracés
  changés ensuite. Réglages → Saisie gestuelle : geste, tracé, mot deviné, ⌫ qui enlève le mot.

## Carnet des ratés (v0.9.3)

Les ratés de la prédiction arrivent au hasard : difficile de les noter à la main. Le clavier
les note à votre place, le temps de trouver ce qui cloche.

- **Réglages → Carnet des ratés → Noter les ratés.** Éteint par défaut.
- Noté automatiquement :
  - **correction annulée** : ⌫ juste après une correction automatique ;
  - **mot retapé** : un mot validé, effacé (même en partie) dans les 10 secondes, puis remplacé
    par un autre ;
  - **espace effacée** : ⌫ sur une espace parasite, puis le mot continué (« cade␣au »).
- **Signalé** : un appui long sur la barre de suggestions propose « ⚑ Signaler un raté »,
  « Oublier « mot » » et « Retour ». Carnet éteint, l'appui long oublie la suggestion, comme avant.
- Gardé pour chaque raté : ce qui a été tapé, ce que le clavier a mis, ce qui est resté, les
  2 mots d'avant, la barre affichée. En option (activée par défaut), **où le doigt a touché
  chaque lettre** : écart au centre de la touche, et « ≈x » si le doigt était plus près d'une
  autre touche. Pour une espace, la lettre la plus proche du doigt.
- **Ouvrir** liste les ratés ; toucher l'un d'eux permet d'écrire ce que vous vouliez, ou de le
  supprimer. **Exporter** partage le carnet en texte avec l'app de votre choix. **Effacer** le
  vide ; éteindre le carnet propose aussi de l'effacer.
- 300 ratés au plus, effacés au bout de 30 jours. Chiffré. Jamais dans un mot de passe ni en
  navigation privée.

## Mes stickers (v0.9)

- Vos stickers à vous, importés comme vos GIF : **Partager → Ajouter à Touche** depuis n'importe
  quelle app (une image ou plusieurs d'un coup), ou **Réglages → Gérer mes stickers**. PNG ou WebP.
- À l'import, les **bords transparents sont rognés** et l'image est centrée sur **512 × 512 px**
  (la taille des stickers dans les messageries), transparence gardée, en WebP. Un WebP animé est
  gardé tel quel : Android ne sait pas en écrire.
- Un PNG ou un WebP peut aussi aller dans Mes GIF : l'écran d'ajout demande « Ranger dans Stickers |
  Mes GIF » (stickers par défaut pour une image fixe).
- Dans le clavier : touche **Stickers** en bas du panneau des emoji. Les mots clés en pastilles,
  quatre stickers par ligne ; toucher envoie. Taper un mot clé propose le sticker à gauche des
  suggestions (après « : » seulement si vous avez choisi ce réglage pour vos GIF).
- **Envoi** : le WebP si l'app le prend, sinon une copie PNG (faite une fois, puis gardée).
  L'app décide ensuite de l'afficher comme un sticker ou comme une photo.
- **Paquet de départ (v0.9.1, 72 stickers depuis la v0.9.6)** : les emoji Noto en grand, détourés
  de blanc, sans légende depuis la v0.9.7 (la mise à jour refait les images en gardant vos mots
  clés), avec leurs mots clés (« bravo », « jsp », « nickel », « osef »…). Chacun est ajouté une fois ; une mise à
  jour qui agrandit le paquet n'ajoute que les nouveaux, sans faire revenir ceux qu'on a
  supprimés. Ensuite ce sont des stickers comme les autres. **Gérer mes stickers →
  Remettre le paquet de départ** rend ceux qu'on a supprimés. Générés par
  `dict-src/build_stickers.py`.

## GIF de Klipy et Touche GIF (v0.6.1)

- L'outil **GIF** (ex-« Mes GIF ») a deux onglets, **Mes GIF** et **Klipy**, jamais mêlés. L'onglet
  Klipy montre les tendances ; « **Search KLIPY** » (texte imposé par Klipy) ouvre le bandeau pour
  taper la recherche, ↵ la lance. Les résultats gardent l'ordre de Klipy ; la suite se charge en
  descendant. Un toucher envoie le GIF (« md » en GIF, sinon webp si le champ ne prend que ça).
- **Touche GIF** (`gif/`, `com.didyme.touchegif`) : la clé Klipy, **collée par vous** (créée sur
  partner.klipy.com ; mode test : 100 recherches par heure) et vérifiée ; le filtre de contenu
  (Moyen par défaut) ; ce qui part sur le réseau ; un compteur du jour. Ni historique, ni cache.
- **Ce qui part** vers api.klipy.com : le mot cherché, `locale=fr`, le filtre, la clé, l'adresse IP.
  Jamais de `customer_id` (et donc pas de publicité, que Klipy n'envoie qu'avec lui).
- **Comment** : un fournisseur de Touche GIF réservé aux apps signées avec la même clé (permission
  `signature`, vérifiée aussi dans `call`). `call("page")` renvoie une page de résultats ;
  `openFile(media?u=…)` passe un média par un tuyau, lu à l'instant depuis Klipy, et seulement si
  Klipy vient de renvoyer cette adresse. Le clavier garde le GIF choisi le temps de l'envoi
  (`cache/klipy`, effacé au bout de 10 minutes), comme l'exigent les conditions de Klipy.

## Scanner (v0.6)

- **Scanner**, dans la barre d'outils après Dictée : un viseur plein écran (CameraX), ou une image de la
  galerie. **PaddleOCR PP-OCRv5** (détection DBNet + reconnaissance latine, 32 langues), le moteur
  de [Glyphe](https://github.com/Didyme33/glyphe), lit le texte sur le CPU (LiteRT, XNNPack, 4
  cœurs). Les modèles (12 Mo) sont dans l'APK : Réserve ne télécharge que depuis Hugging Face, où
  ces conversions ne sont pas publiées.
- Les mots reconnus sont encadrés : un **toucher** prend ou rend un mot, un **glissé** prend tous
  ceux d'entre deux mots, **deux doigts** zooment. « Tout » et « Aucun » ; jusqu'à 12 mots, tout est
  pris d'office.
- **Insérer** écrit le texte au curseur du champ, au retour dans l'app ; **« ↶ Annuler »** le
  retire. **Traduire et insérer** passe par Gemma, ou par Bergamot sans lui : un texte français part dans la langue retenue
  pour l'app, une autre langue revient en français (le modèle manquant se demande à Réserve).
  **Copier** le met dans le presse-papiers.
- Code : `scan/` (Paddle, ScanActivity, ScanView ; Geometry, TextLayout, Blocks, DbPostprocess, Ctc
  repris tels quels de Glyphe). Mesuré sur l'émulateur (CPU de PC, sans accélération) : 31 mots en
  2,4 s sur une image de 900 × 1200.

## Aide IA (v0.16)

<p align="center">
  <img src="docs/captures/aide-message.png" width="270" alt="Aide IA : que faire du message écrit dans le champ">
  <img src="docs/captures/aide-reponse.png" width="270" alt="Le message corrigé, avec Remplacer mon message, Copier et les retouches">
  <img src="docs/captures/aide-copie.png" width="270" alt="Aide IA : que faire du texte que l'on vient de copier">
</p>

- **Un seul panneau, qui part du texte trouvé** (`ime/Aid.kt`, `ime/AidPanel.kt`), à la place des deux
  onglets Reformuler et Demander. L'outil « Aide IA » est dans la barre d'outils, sous la grille en haut à
  gauche (pas dans un mot de passe ni un champ de chiffres). Dans l'ordre :
  - la **sélection**, sinon **le message en cours** : Corriger les fautes, Plus professionnel, Plus court,
    Plus chaleureux, Traduire, Résumer ;
  - sinon **le texte copié depuis moins de 10 minutes** : Traduire, Résumer, Expliquer simplement,
    Préparer une réponse ;
  - sinon, trois débuts de demande : Écrire un message, Trouver des idées, Expliquer un mot.
- **Changer** permet de prendre un autre de ces textes, une copie d'il y a moins d'une heure, ou aucun.
- **Le champ libre** (« Ou dites ce que vous voulez… ») s'écrit dans le bandeau, avec suggestions et
  correction, ou se dicte. Sur son propre texte, une question (« est-ce poli ? ») reçoit une réponse, le
  reste (« en anglais ») réécrit le texte (`Aid.isQuestion`). Les 5 dernières consignes de réécriture sont
  proposées ; la croix de « Sur votre message » fait une demande sans texte.
- **La réponse** s'écrit au fil de l'eau. **Remplacer mon message** ou **Insérer dans mon message** : le
  champ de l'app ne change qu'à ce toucher, et « ↶ Annuler » remet l'original. **Pas tout à fait ça ?**
  propose une autre version, plus court, plus simple, ou un changement à dire. La flèche revient au choix.
- 2 400 caractères au plus (contexte de 2 048 jetons). Les réponses à une question sont **brèves** par
  défaut (« Réponses détaillées » dans les Réglages) ; la conversation LiteRT-LM reste dans `:moteurs` tant
  que le panneau est ouvert, puis elle est oubliée.
- **Rien n'est gardé**, sauf les 5 consignes de réécriture (un bouton des Réglages les efface) : ni les
  questions, ni les réponses ; le journal ne note que des durées. La date du jour est donnée à Gemma
  (réglage), rien d'autre. Le gras et les titres Markdown que Gemma ajoute malgré la consigne sont retirés.
- **La langue du texte est nommée à Gemma** quand ce n'est pas le français (`predict/TextLanguage.kt`, repris de
  Glyphe) : les consignes sont en français, et « Plus professionnel » rendait du français pour 8 textes
  étrangers sur 8. En la nommant : aucune réponse sur 45 dans la mauvaise langue (anglais, espagnol, allemand,
  italien ; moteur et modèle de l'appli, sur PC). « En anglais » passe par la consigne de traduction.
- **Traduire** : un texte déjà en français part vers l'autre langue retenue pour l'app (l'anglais sinon),
  le reste vers le français ; l'inverse quand l'interface est en anglais.
- Un extrait de phrase garde la casse de son premier mot et sa fin : Gemma y met une majuscule et
  un point même quand on lui demande de ne pas le faire, c'est donc corrigé après coup. De même,
  il changeait une question en affirmation, et « Autre version » redonnait la même phrase malgré
  un autre tirage : la consigne le dit désormais explicitement (question à garder, proposition
  précédente à éviter).
- **CPU par défaut**, GPU au choix (Réglages) : sur le Pixel, aussi rapides pour un message (1,8 s
  contre 1,9 s pour une phrase, mesuré avec l'Essai de prêt) ; la première préparation du GPU
  prend ≈ 30 s et le pilote Mali y a planté une fois (un témoin le détecte et le dit).
- **Tensor G6** (v0.14, `Gemma.kt`) : si le Gemma fait pour elle est là (3,45 Go, téléchargé
  ou prêté par Réserve), il traduit, réécrit et répond, presque deux fois plus vite que le Gemma
  ordinaire sur le CPU (mesuré dans Glyphe : 16,1 s contre 28,6 s pour cinq textes). « Autre version »
  reste au Gemma ordinaire s'il est installé : la puce n'accepte pas de tirage au sort, et redonnait
  presque la même phrase. Si elle refuse le modèle, l'ordinaire prend la suite ; après deux arrêts
  brutaux, elle est mise de côté une journée (`ChipGuard`).
- Gemma tourne dans `:moteurs`, sur **son propre fil** (`Rewriter`, LiteRT-LM) : son chargement
  ne bloque ni la dictée ni la traduction. Il se charge à l'ouverture du panneau et part 5 min
  après le dernier usage. Le modèle (2,59 Go) est dans Réserve ; LiteRT-LM écrit sa préparation
  chez Touche (`no_backup/litertlm-cache`, 788 Mo mesurés en CPU), qu'un bouton des Réglages vide.
- Émulateur (CPU x86) : Gemma prêt en 8,5 s ; « Plus pro » sur 18 mots en 10 s, « Corriger » sur
  5 mots en 4,5 s. APK ≈ 32 Mo (moteur LiteRT-LM) : servi sur le réseau local.

## Dictée et traduction (v0.4)

<p align="center">
  <img src="docs/captures/traduire.png" width="270" alt="Traduire : le français tapé dans le bandeau s'écrit en anglais dans le champ">
</p>

- **Barre d'outils** en pictogrammes : Copies, Mes GIF, **Traduire**, **Dictée**, Réglages. Le **micro**
  est aussi à droite de la barre de suggestions (désactivable ; jamais dans un mot de passe).
- **Dictée** : Kroko écrit en direct (souligné) en français, anglais, allemand et espagnol ; à
  chaque pause, Parakeet v3 relit toute la phrase (ponctuation, majuscules) et la remplace. Si sa
  relecture a nettement moins de mots que le direct, le direct est gardé. Les 7 autres langues
  s'écrivent à chaque pause. Silero repère les pauses ; « ⌫ Mot » efface le dernier mot.
- **Ponctuation dictée**, en français : « virgule », « point », « point d'interrogation »,
  « point d'exclamation », « point-virgule », « points de suspension », « point à la ligne »,
  « ouvrez / fermez la parenthèse » et « les guillemets » deviennent des signes. Le mot reste écrit
  quand la phrase en parle (« il manque une virgule », « faire le point ») : `moteurs/Spoken.kt`.
  La relecture tourne sur son propre fil : le direct de la phrase suivante continue pendant ce
  temps. Chaque phrase repart d'un flux Kroko neuf (avec `reset`, Kroko réécrivait la fin de la
  phrase précédente : « un plan un plan »), et Kroko finit ses derniers mots dès la pause.
- **Démarrage** : le micro s'ouvre au toucher et le son attend les moteurs (rien n'est perdu) ;
  Kroko se charge d'abord, Parakeet ensuite en arrière-plan. Si l'on a dicté dans les 48 h,
  Kroko se prépare dès l'ouverture du clavier (émulateur : 6,5 s → 0,15 s jusqu'à « prête »).
  Les modèles restent 10 min en mémoire après le dernier usage.
- **Dictée toujours prête** (réglage, activé par défaut) : Kroko reste chargé tant que le clavier
  est actif, préparé dès son démarrage (donc au démarrage du téléphone) ; seul Parakeet se libère
  après 10 min. Coût mesuré : ≈ 120 Mo (`:moteurs` 223 Mo avec Kroko, 108 Mo sans). Kroko est
  lent à ouvrir malgré ses 70 Mo : 10 355 nœuds ONNX, 2,4 s rien que pour créer la session, même
  sur PC (pré-optimiser le graphe ne gagnerait que 40 %).
- **Diagnostic** (réglage, désactivé par défaut, v0.7.10–11) : à la place de l'onde, quatre lignes en
  direct — *moteurs* (depuis quand le processus `:moteurs` tourne, Kroko déjà en mémoire ou chargé
  en X s, et l'attente de la demande dans la file : sur l'émulateur, juste après un redémarrage des
  moteurs, la dictée attendait 4,7 s la fin de la préparation de Kroko) —
  *direct* (Kroko FR · mots en cours, ou « aucun » sans Kroko pour la langue), *parole* (Silero VAD ·
  parole / silence), *relecture* (Parakeet v3 · durée relue et temps de calcul, « attend son
  chargement », ou « Kroko gardé » quand Parakeet a rendu nettement moins de mots que le direct).
- **Réserve arrêtée par Android** : un fichier ouvert chez Réserve par `openFileDescriptor` gardait
  un lien *stable* avec elle ; Android tuait alors `:moteurs` (et Kroko) chaque fois qu'il
  arrêtait Réserve en arrière-plan. `ReserveFs.open` passe désormais par un client *instable* :
  `:moteurs` survit (émulateur : dictée suivante prête en 110 ms au lieu de 6 s). Une préparation
  de plus d'1 s s'affiche sous le micro (« préparée en 2,9 s »).
- **Écrire dans une autre langue** : on tape en français dans un bandeau (suggestions et correction
  comme d'habitude : c'est un petit éditeur interne, `BandEditor`) ; le champ de l'app montre la
  traduction Bergamot au fil de la frappe, ↵ ou ✕ la valide. Les 11 langues de Verbatim, choisies
  et retenues par app. Un texte copié dans une autre langue est traduit en français dans le
  bandeau, pour soi seul.
- **Gemma d'abord** (v0.15, réglage « Traduire avec Gemma ») : ↵ lui donne tout le message ; il reprend
  aussi la carte du texte copié et le texte scanné. Trop long pour lui ou en échec, le message passe à
  Bergamot, et le bandeau le dit. Bergamot garde le tchèque et ce qui part vers l'ukrainien
  (`Rewriter.suits`) : Gemma y perd de 11 à 13 points de chrF en tchèque, de 1 à 6 vers l'ukrainien (12 phrases FLEURS
  par sens, sur PC).
- **Texte déjà en français ?** (`predict/LooksFrench.kt`, pour le texte copié et le texte scanné) : ses mots
  doivent être connus, courants, et plus courants en français qu'en anglais. Sur 285 phrases FLEURS par
  langue : aucune erreur dans neuf langues ; avant la v0.15, 229 phrases anglaises passaient pour du français.
- **⇄ (v0.5.1)** inverse le sens : on écrit dans l'autre langue, le champ reçoit du français. Le
  texte déjà tapé est retraduit ; le sens est retenu par app, avec la langue. Le modèle du sens
  inverse se demande à Réserve s'il manque.
- **Modèles** : manquants, ils se demandent à Réserve (sa feuille s'ouvre) ; Touche rouvre le
  bandeau ou la dictée au retour. Lus par descripteurs prêtés (couche `cpp/reserve_fs.c`).
- **Processus `:moteurs`** : Bergamot, Kroko, Parakeet et Silero tournent à part
  (`EngineService`, messages) ; la frappe ne ralentit jamais, la mémoire se libère après 10 min.

## Emoji, presse-papiers, Mes GIF (v0.3)

- **Emoji** : touche 🙂 de la rangée du bas. Catégories, récents, et **recherche en français**
  (ou en anglais) : « Rechercher », puis les lettres du clavier écrivent la recherche et les
  résultats s'affichent dans la barre (« merci » → 🙏, « mdr » → 😂). 1 906 emoji (Unicode 16,
  noms et mots clés CLDR), seulement ceux que la police du téléphone sait dessiner.
  **Couleur de peau** : un petit coin signale les emoji qui en ont ; appui long pour choisir,
  le choix est retenu pour cet emoji (grille, récents et recherche).
- **Barre d'outils** : Presse-papiers, Mes GIF, Réglages.
- **Presse-papiers** : les textes copiés restent une heure (épinglés : toujours), chiffrés
  (AES-GCM, Keystore). Jamais les mots de passe copiés depuis un gestionnaire (Android 13+ :
  `EXTRA_IS_SENSITIVE`). Une copie de moins de 2 minutes est proposée au centre de la barre.
- **Mes GIF** : GIF, WebP animés et vidéos MP4 de moins de 15 Mo, ajoutés par « Partager → Touche »
  depuis n'importe quelle app ou depuis l'écran Mes GIF, rangés par mots clés. Taper un mot clé
  fait apparaître la vignette dans la barre (option : seulement après « : »). Envoi par
  `commitContent` : l'app reçoit le droit de lire ce seul fichier (fournisseur non exporté).
  Fichiers dans l'espace privé de l'app, aucun réseau.
- **Toujours animé** : Signal, Molly… ne gardent l'animation que des vrais GIF (les WebP sont
  recompressés en image fixe, les vidéos refusées). Touche convertit donc WebP et MP4 en GIF
  (320 px au plus, 150 images, palette commune, encodeur maison sans dépendance) dès l'ajout, et
  envoie le GIF quand l'app l'accepte. Le type réel du fichier est lu dans ses premiers octets.
  Le champ d'essai accepte les images comme Signal et affiche ce qu'il reçoit (« animé ✓ »).

## Prédiction (v0.2)

- **Barre de suggestions** : trois mots ; au centre en gras, celui que l'espace validera. Entre deux
  mots, les mots suivants les plus probables (« Merci » → de, beaucoup, pour).
- **Correction automatique** à l'espace et à la ponctuation, prudente : touches voisines (le modèle
  sait où le doigt est tombé), lettre en trop, oubliée ou inversée, accents et apostrophes oubliés
  (« jai » → « j'ai », « ete » → « été », « peutetre » → « peut-être »). Pas de trait d'union imposé
  à un mot que la langue écrit aussi sans (« offline », « email », « weekend » restent ; « rendezvous »,
  anglais seulement, devient « rendez-vous »). Jamais de correction d'un mot à majuscule intérieure
  (« ZapStore », « iPhone », « WhatsApp »). **⌫ juste après** revient à
  ce qui avait été tapé, qui reste tel quel à l'espace (sans être appris d'office : ⌫ visait
  peut-être l'espace). Jamais de correction vers un gros mot.
- **Espace en trop au milieu d'un mot** (« cade au ») : ⌫ sur l'espace reprend le mot d'avant
  comme mot en cours. La suite s'y rattache (« cadeau ») et le mot est corrigé en entier (v0.9.2).
  Sans ⌫, l'espace suivante recolle les deux morceaux quand le second n'est pas un mot et que
  l'ensemble en est un courant : « a vec » → « avec », « cont roler » → « contrôler »,
  « pharmacien nne » → « pharmacienne » ; ⌫ juste après défait le recollage (v0.9.5).
- **Espace manquée** : le b (ou une autre lettre du bas) touché par son bord inférieur, entre deux
  mots connus, était l'espace : « quebpense » → « que pense » (v0.9.5).
- **Ce qui n'est jamais corrigé** (v0.9.5, d'après le carnet des ratés) : un mot allongé exprès
  (« Yesss »), un sigle en capitales de 4 lettres au plus (« MTE »), une apostrophe tapée
  (« table' », « m'e »), un mot de 3 lettres ou un nom en milieu de phrase au-delà d'une touche
  voisine ou d'un accent (« tdj » n'est pas « tu », « Pix » n'est pas « Prix »), un mot trop rare à
  la place de la frappe (« Galton », « Quebec's »), deux accents également possibles (« Achete » :
  acheté ou achète ?). Pas d'élision devant une consonne (« l'faire »). Pas de majuscule
  automatique au milieu d'un mot (« Est-Ce » au retour des symboles).
- **Français et anglais en même temps** (l'espace l'affiche : « Français · English »), sans changer de clavier ; le clavier suit la langue des
  derniers mots, et celle du mot d'avant : après « un », très courant en français et rare en anglais,
  les mots anglais passent derrière (« un tesr » → « test », plus « Ted ») (v0.9.4).
- **Apprentissage**, chiffré sur le téléphone :
  - un mot inconnu est proposé dès la 2ᵉ fois ; les enchaînements habituels aussi ;
  - les mots que vous employez souvent montent dans les suggestions ;
  - le clavier apprend où tombe votre doigt sur chaque touche et recentre son modèle des touches
    voisines (après une vingtaine de frappes par lettre, écart borné) ;
  - appui long sur une suggestion : ne plus la proposer (carnet des ratés allumé : au choix,
    signaler un raté ou oublier).
- Deux espaces = un point ; une virgule après un mot choisi se colle au mot.
- Pas de suggestions dans les champs mot de passe ; pas de correction dans les adresses (mail, web).

### Dictionnaires

Construits par `dict-src/build_dict.py` (script `dict-src/build_all.sh`) et embarqués dans l'APK :

| | mots | enchaînements | taille |
| --- | --- | --- | --- |
| français | 147 436 | 717 500 | 11,8 Mo |
| anglais | 94 427 | 562 452 | 8,0 Mo |

Au moins 32 mots suivants par mot (vus au moins 3 fois), et davantage après les mots très courants,
jusqu'à 256 (nombre gardé ∝ √occurrences) : « un test » n'est que le 135ᵉ après « un » (v0.9.4).

Mesure ponctuelle sur 3 000 mots des sous-titres (avec le mot d'avant), chacun tapé une fois
juste et une fois avec une touche voisine :

| | fautes corrigées | mot voulu dans la barre | bons mots abîmés |
| --- | --- | --- | --- |
| v0.9.3 | 2 270 | 2 775 | 17 |
| v0.9.4 | 2 349 | 2 796 | 16 |
| v0.9.5 | 2 470 | 2 795 | 17 |

Les « bons mots abîmés » de la v0.9.5 sont surtout des graphies anciennes ou sans accent du corpus
(« connaitre » → « connaître », « plait » → « plaît ») et quelques prénoms tapés en minuscules. Les
ratés du carnet sont rejoués, avec l'endroit où le doigt est tombé, dans `CarnetTest`.

Trois sources : la **langue parlée** (25 millions de répliques de sous-titres par langue,
OpenSubtitles 2018 via OPUS : fréquences et mots qui se suivent), les **listes de mots valides**
AOSP / HeliBoard (qui filtrent les fautes et les erreurs d'OCR des sous-titres : « Ie » → « le »),
et des listes maison : abréviations de messagerie et mots vus dans le carnet des ratés (`extra_*.txt` : mdr, tkt, jsp, apps, dispo, chevillère… avec un rang de fréquence au besoin) et mots
grossiers jamais proposés d'office (`offensive_*.txt`).

Format : un arbre de préfixes sur des clés sans accents ni apostrophes, lu par projection mémoire
(`predict/Dictionary.kt`) : rien n'est chargé dans le tas. Recherche (`predict/Suggest.kt`) :
parcours de l'arbre avec un coût par touche voisine (gaussienne centrée sur l'endroit touché),
lettres en trop, oubliées, inversées ; score = coût de frappe + −ln p(mot | mot précédent).
Distances en largeurs de touche à l'horizontale et en hauteurs de rangée à la verticale (la touche
du dessus est aussi voisine que celle d'à côté). Lettre doublée oubliée ou en trop : faute peu
coûteuse (« fonctione » → « fonctionne ») ; lettre oubliée moins coûteuse qu'une touche voisine
touchée en plein centre, la dernière encore moins (« bie » → « bien »). Sans accent tapé, la forme accentuée l'emporte plus
facilement (« ca » → « ça »). Recherche en deux passes : sans faute puis complétions, ce qui fixe
le seuil, puis avec lettres oubliées, en trop ou inversées, fortement élaguée. L'arbre et les mots
suivants sont recopiés dans des tableaux (sur Android, lire un fichier projeté passe par un appel
natif). Les candidats ne sont décodés qu'une fois classés : 95 % des lettres sous 0,5 ms sur PC,
sous 4 ms sur l'émulateur. Le calcul
tourne sur un fil dédié à la priorité de l'affichage ; à l'espace, le clavier reprend le calcul
déjà lancé au lieu de le refaire.

## Ce que fait la v0.1

- AZERTY français, chiffres et ponctuation sur deux pages de symboles.
- Majuscule en début de phrase, ⇧ une fois / double toucher = verrouillage / ⇧ tenu = majuscules
  le temps de l'appui.
- Appui long : accents (é è ê ë…), chiffres de la première rangée, guillemets « », points de
  suspension ; appui long sur la virgule = réglages ; sur l'espace = changer de clavier.
- Aperçu de la touche au-dessus du doigt, vibration, son (désactivé par défaut).
- Glisser sur l'espace = déplacer le curseur ; glisser depuis ⌫ vers la gauche = effacer mot par mot.
- Frappe roulée à plusieurs doigts ; une lettre compte là où le doigt se lève.
- Touche Entrée adaptée au champ (envoyer, chercher, suivant, OK).
- Thème clair, sombre ou celui du système ; hauteur des touches de 44 à 64 dp.
- **Banc de fluidité** dans l'app (le champ d'essai tourne dans un processus à part, comme une
  vraie app ; le rapport cite les 20 dernières corrections pour comprendre une correction gênante) : toucher → dessin, temps de traitement, durée des images et
  images en retard (FrameMetrics), ouverture du clavier, démarrage à froid. Rapport à copier.
  Depuis la v0.7.4, un **journal des incidents** (les 20 derniers) : pour chaque image en retard et
  chaque toucher dessiné plus de 20 ms après sa réception, l'instant (secondes depuis l'ouverture du
  clavier), les étapes de l'image qui ont pris 1 ms ou plus, et les tâches de 8 ms ou plus du fil
  principal à ce moment-là (journal du Looper). Le fichier de correspondance R8 de chaque version
  est gardé dans `dist/` pour relire les noms. v0.7.5 : chaque incident dit aussi ce que montrait
  le clavier (geste en cours, tracé qui s'efface, pastille, aperçu, menu d'accents, panneau, bande ;
  « pas de dessin du clavier » : une autre vue), et un toucher qui ne redemande aucun dessin n'est
  plus mesuré (il faussait « toucher → dessin » : le dessin suivant venait d'autre chose).
  v0.7.6 : « réception → dessin » est aussi donné selon la fréquence de l'écran au moment du
  toucher (120 Hz : cible 10,33 ms ; 60 Hz ou moins : 18,67 ms, l'attente de l'image double).
  Mesuré sur le Pixel (0.7.6) : à 120 Hz, 95 % ≤ 9,1 ms ✓ ; à 60 Hz, 17,4 ms ✓ — mais Android
  avait baissé l'écran à 60 Hz pour 30 % des touchers. D'où, en v0.7.7, **l'écran à 120 Hz pendant
  la frappe** (Réglages, activé par défaut) : le premier toucher demande le mode d'écran le plus
  rapide (`preferredDisplayModeId` de la fenêtre du clavier), rendu 2 s après le dernier toucher ou à
  la fermeture du clavier. Le rapport liste aussi les 20 derniers mots tracés changés ensuite
  (« tracé → choisi », « → effacé » par ⌫), pour régler le décodeur sur de vrais gestes.
  v0.7.8 : le rapport donne aussi le **tracé** des 8 derniers mots changés (pixels de la zone des
  touches, un point par quart de touche), la taille des touches et les décalages appris par touche ;
  le test `GestureTest.replay` les rejoue (lignes collées dans `app/build/gesture-replay.txt`).

## Architecture

```
app/src/main/
├── assets/
│   ├── layouts/   agencements en texte (azerty, symbols, symbols2)
│   └── popups/    indices et variantes d'appui long (fr, symbols)
└── java/com/didyme/touche/
    ├── keyboard/  Kotlin pur, testé sur la JVM
    │   ├── Layout.kt     lecture des agencements
    │   ├── Geometry.kt   position des touches, zones de toucher étendues aux espaces
    │   ├── Shift.kt      majuscules (une fois, verrouillées, tenues, automatiques)
    │   └── Words.kt      découpage en mots pour l'effacement glissé
    ├── ime/
    │   ├── ToucheService.kt   InputMethodService : relie les touches au champ de l'app
    │   ├── KeyboardView.kt    grille peinte sur Canvas, gestes, aperçus, appui long
    │   ├── KeyboardTheme.kt   couleurs (accent cobalt), Icons.kt, Prefs.kt
    ├── emoji/     Emojis (données et recherche FR/EN, Kotlin pur)
    ├── clip/      Clips (historique, expiration, épingles) + SecureFile (chiffrement)
    ├── gif/       MyGifs (fichiers et mots clés), Media (vignettes, partage), GifProvider
    ├── moteurs/   processus :moteurs : EngineService, Translator (Bergamot), Dictation
    │              (Kroko + Parakeet + Silero), Rewriter (Gemma : Aide IA), Lend (emprunt à
    │              Réserve), Engines (côté clavier)
    ├── scan/      Scanner : Paddle (PaddleOCR, LiteRT), ScanActivity (CameraX, galerie),
    │              ScanView (choix des mots), mise en page du texte reprise de Glyphe
    ├── predict/   Dictionary (lecture du .dict), Suggest (recherche), UserWords + UserStore
    │              (mots appris, chiffrés), Engine (chargement en arrière-plan)
    ├── bench/Bench.kt   mesures du banc (anneaux de taille fixe, sans allocation)
    └── ui/SettingsActivity.kt   activer, régler, banc
```

Les touches sont dessinées par une seule View sur un Canvas : pas de vue par touche, pas de
recomposition, aucune allocation pendant la frappe. La View est plus haute que le clavier : la
réserve transparente du haut accueille les aperçus de la première rangée, et le service la déclare
hors de la zone de toucher (`onComputeInsets`) pour que l'app en dessous reste utilisable.

### Ajouter un agencement

Un fichier dans `assets/layouts/`, une rangée par ligne :

```
name = Français
popups = fr

a z e r t y u i o p
q s d f g h j k l m
SHIFT:1.5 w x c v b n ' DELETE:1.5
SYMBOLS:1.5 , SPACE:5 . ENTER:1.5
```

`NOM:1.5` donne une largeur relative. Mots réservés : `SHIFT DELETE ENTER SPACE SYMBOLS SYMBOLS2
LETTERS` (et `SETTINGS` dans les listes d'appui long).

## Compiler

```sh
./gradlew testReserveDebugUnitTest   # tests JVM du moteur
./gradlew assembleRelease            # clavier (app-reserve-release.apk, app-autonome-release.apk) et Touche GIF (gif-release.apk)
./gradlew -Ppixel assembleRelease    # arm64 seul, pour le Pixel
```

Deux versions du clavier (`productFlavors`, même identifiant) : `reserve` et `autonome`. Tout le
code réseau est dans `app/src/autonome` ; le catalogue `assets/catalog.json` est une copie exacte de
celui de Réserve (adresses épinglées sur une version : ne jamais pointer sur `main`).

minSdk 29, cible 35, Kotlin 2.4, AGP 8.13. Le release est signé avec la clé de publication de Didyme33 (hors du dépôt ; `didyme.signing=<chemin de signing.properties>` dans `~/.gradle/gradle.properties`, sans quoi la release ne se construit pas), la même que
Réserve, Verbatim et Glyphe : indispensable pour la permission « signature » de Réserve.

## Feuille de route

0. v0.1 un clavier qui tape
1. v0.2 prédiction et correction (FR + EN, puis les 11 langues de Verbatim)
2. v0.3 emoji, presse-papiers chiffré, Mes GIF
3. v0.4 Réserve (modèles partagés avec Verbatim), puis traduction et dictée
4. v0.5 reformulation (Gemma 4 E2B, LiteRT-LM), puis ⇄ pour traduire dans l'autre sens (v0.5.1)
5. v0.6 scanner (v0.6.0), puis onglet Klipy et app Touche GIF (v0.6.1)
6. v0.7 saisie gestuelle
7. v0.8 demander à Gemma, hors reformulation (question libre, avec ou sans texte joint) ; v0.16 les deux réunis dans l'Aide IA
8. v0.9 vos stickers (import, rognage, 512 px, envoi depuis le clavier, paquet de départ)
9. v0.9.3 carnet des ratés, pour mesurer avant de toucher au dictionnaire ; **v0.9.4** dictionnaire
   plus juste (langue du mot d'avant, plus de mots suivants) ; **v0.9.5** les corrections du
   premier carnet (espace en trop ou manquée, ce qu'on ne corrige plus) ← *ici*.
   Ensuite : QWERTY, taille des caractères et du clavier, nouveaux thèmes

## Licences et sources

- Code de Touche : GNU GPL v3 (`LICENSE`). Les données et polices ci-dessous gardent leur propre licence.
- Emoji : liste Unicode 16 (`emoji-test.txt`) et annotations CLDR fr/en (Unicode License v3),
  via `dict-src/build_emoji.py`.
- Stickers de départ : images Noto Emoji de Google (Apache 2.0,
  https://github.com/googlefonts/noto-emoji), légendes en Baloo 2 (SIL Open Font License 1.1).
- Police : Atkinson Hyperlegible Next, SIL Open Font License 1.1 (`OFL-atkinson.txt`).
- Polices au choix (Réglages › Apparence) : Inter (`OFL-inter.txt`), Nunito (`OFL-nunito.txt`), JetBrains Mono (`OFL-jetbrainsmono.txt`), SIL Open Font License 1.1 ; Roboto = police du système.
- Reconnaissance de la langue (`assets/langid.txt`) : fréquences de lettres comptées sur le corpus FLEURS de Google
  (CC BY 4.0, https://huggingface.co/datasets/google/fleurs).
- Listes de mots : AOSP / OpenBoard (Apache 2.0) et listes « experimental » de HeliBoard tirées
  des corpus de Leipzig (CC BY 4.0, https://wortschatz.uni-leipzig.de) :
  https://codeberg.org/Helium314/aosp-dictionaries
- Fréquences parlées : OpenSubtitles 2018 (http://www.opensubtitles.org), via OPUS —
  P. Lison et J. Tiedemann, « OpenSubtitles2016: Extracting Large Parallel Corpora from Movie and
  TV Subtitles », LREC 2016. Seules des statistiques de mots en sont tirées.
