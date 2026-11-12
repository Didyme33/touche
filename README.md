# Touche

Clavier Android **hors ligne** pour GrapheneOS (Pixel 9 Pro XL) : aussi fluide que Gboard, sans
qu'un seul caractère tapé ne quitte le téléphone.

> État : **v0.1.0 (phase 0, « un clavier qui tape »)**. Prédiction, correction, emoji, traduction,
> dictée, reformulation, OCR et GIF arrivent dans les phases suivantes.

## Confidentialité

- **Aucune permission Réseau.** `INTERNET` est retirée du manifeste fusionné (`tools:node="remove"`),
  vérifiée à l'exécution et affichée dans l'app.
- **Aucune dépendance.** L'APK n'embarque que la bibliothèque standard Kotlin : ni service Google,
  ni statistiques d'usage, ni SDK tiers à auditer.
- Les mesures du banc de fluidité restent en mémoire sur le téléphone ; on les copie à la main.

Les modèles des phases suivantes (traduction, dictée, IA) viendront de **Réserve**, une app à part
partagée avec Verbatim, la seule à avoir le réseau. Les GIF de Klipy passeront par **Touche GIF**,
une autre app à part.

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
- **Banc de fluidité** dans l'app : toucher → dessin, temps de traitement, durée des images et
  images en retard (FrameMetrics), ouverture du clavier, démarrage à froid. Rapport à copier.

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
./gradlew testDebugUnitTest      # tests JVM du moteur
./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk
```

minSdk 29, cible 35, Kotlin 2.4, AGP 8.13. Le release est signé avec la clé de debug, la même que
Verbatim et Glyphe : indispensable pour la permission « signature » de Réserve.

## Feuille de route

Plan et maquettes : https://claude.ai/artifact/QCF4mens2UvfkwM53Cto9U

0. **v0.1** un clavier qui tape ← *ici*
1. v0.2 prédiction et correction (FR + EN, puis les 11 langues de Verbatim)
2. v0.3 emoji, presse-papiers chiffré, Mes GIF
3. Réserve (modèles partagés avec Verbatim), puis traduction et dictée
4. v0.5 reformulation (Gemma 4 E2B, LiteRT-LM GPU)
5. v0.6 OCR, Touche GIF (Klipy)
6. v0.7 saisie gestuelle

## Licences

Police : Atkinson Hyperlegible Next, SIL Open Font License 1.1 (`OFL-atkinson.txt`).
