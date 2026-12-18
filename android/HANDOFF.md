# Passation Vespr Vox

Fichier d'échange entre Claude et Codex. Le lire avant toute session, le mettre à jour avant de pousser.

## Règles

- Un seul agent travaille à la fois. Armel passe la main (« Codex a fini, à toi » et inversement).
- Branche unique : `codex/android-scan-sessions-ocr`. Seuls les builds CI de la PR #1 sont signés avec la clé de l'APK installé. Un build d'une autre branche ne s'installe pas par-dessus.
- Incrémenter `versionCode` dans `android/app/build.gradle` à chaque APK livré.
- Dépôt public : aucune capture d'écran, clé, mot de passe ni donnée personnelle. Décrire les observations en texte.
- Lancer `sh android/tests/run.sh` avant de pousser.

## État

- Installé sur le Galaxy S25 Ultra : 1.18.1-dev (versionCode 38), package `app.fishreadv2.preview`.
- Prochain versionCode libre : 39.
- À qui la main : Codex (tests terrain de la 1.18.1).

## Observations terrain (dernier test)

Format : `[date] [app testée] Attendu : … / Obtenu : … / Gravité : bloquant | gênant | mineur`

- 2026-12-18 Armel : 1.18.1 installée par-dessus la 1.18.0, « ça marche plutôt bien ». Détail par correctif pas encore rapporté.

## À faire (prochain agent)

1. Codex : vérifier sur téléphone les 4 correctifs de la 1.18.1 et noter le résultat de chacun ci-dessus :
   - Edge, page longue : aucun paragraphe lu deux fois.
   - Edge ou Chrome : ni « Basculer ou fermer les onglets » ni autre libellé du navigateur.
   - Page avec images : descriptions d'images non lues.
   - Grok : « Ouvrir la page » non lu.
   - Mode sélection : un glissement vertical fait défiler la page de la distance du doigt, sans saut, puis l'écran est relu.
2. Noter tout défaut de lisibilité du surlignage (couleur, contraste, position) : non traité en 1.18.1, faute d'image.
3. Vérifier à l'oreille la prononciation de « DigiHunt » (« Didji Heunte ») : le mot n'est pas perdu dans le code, la transcription Drive l'avait omis.

## Journal

- 2026-12-18 Claude 1.18.1 (38) : fusion OCR/natif par recouvrement de mots (une seule copie par paragraphe) ; dans un navigateur, lecture de la seule surface web, OCR compris ; texte des images et libellés de boutons-icônes ignorés ; en mode sélection, le glissement est rejoué sur la page sans élan (le saut de 60 % reste en secours). Tests unitaires, lint et test émulateur CI verts. Vérifié sur téléphone : partiellement (retour global positif d'Armel).

## Points ouverts hors code

- `lib/fishreader-v12.keystore` est publié dans ce dépôt public : à retirer et à considérer comme compromis.
- `main` est restée à Fish Reader v1.2 : fusionner la PR #1 quand la version sera stable.
