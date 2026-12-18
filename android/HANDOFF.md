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
- À qui la main : Claude (analyse des défauts sur Grok, version 1.18.1).

## Observations terrain (dernier test)

Format : `[date] [app testée] Attendu : … / Obtenu : … / Gravité : bloquant | gênant | mineur`

- 2026-12-18 Armel : 1.18.1 installée par-dessus la 1.18.0, « ça marche plutôt bien ». Détail par correctif pas encore rapporté.

### Grok Bot — vidéo de 5 min 11 s, 1.18.1 selon le testeur

Comparaison de l’écran et de l’audio. Repères en minutes et secondes depuis le début du clip. La vidéo ne montre ni la file de synthèse ni les données brutes du scan.

- [2026-12-18] [Grok, 03:20–03:28] Attendu — après « Le site », lire tout le paragraphe visible avant « Les textes ». Obtenu — passage direct à la fin du paragraphe, puis au titre suivant. À 04:02–04:21, après un nouveau départ, le même paragraphe est lu en entier. Gravité — bloquant. Comparer les deux parcours avant d’attribuer la perte à une voix.
- [2026-12-18] [Grok, 00:44–00:54 et 04:52–04:58] Attendu — lire les liens à leur place. Obtenu — le nom de la source arrive après le début de la phrase suivante, dont les premiers mots sont répétés. Plus tard, dans « notre article sur [lien] explique… », le lien est prononcé après la fin de la phrase. Gravité — gênant.
- [2026-12-18] [Grok, 01:07–01:19 et 01:28–01:36] Attendu — enchaîner les points de la liste une seule fois. Obtenu — des fragments du milieu des points 2 et 3 reviennent après leur fin. Gravité — gênant. Ne pas compter les reprises volontaires lors des essais de voix.
- [2026-12-18] [Grok, 00:14 et 04:15] Attendu — conserver le contraste du texte noir sur fond clair. Obtenu — le surlignage turquoise couvre plusieurs lignes et éclaircit fortement les lettres. À 04:15, la fin du paragraphe est partiellement hors de la zone colorée. Gravité — gênant. Le surlignage se recale sur plusieurs passages après déplacement.

### Bilan des vérifications demandées en 1.18.1

- Grok — aucun « Ouvrir la page » identifié dans cet essai. À reconfirmer avec le bouton réellement présent.
- Défilement — des déplacements pendant la lecture aboutissent. La distance du glissement en mode sélection reste à mesurer avec les touches visibles. Les flèches en lecture ne testent pas ce geste.
- Edge, doublons et libellés du navigateur — non vérifiés sur cette version. Les vidéos Edge précédentes sont antérieures à cette mise à jour. Grok présente encore des répétitions de fragments.
- Descriptions d’images — aucun cas discriminant dans cet extrait. Prononciation de « DigiHunt » — aucune occurrence audio assez claire pour conclure.

## À faire (prochain agent)

1. Claude — reproduire avec un article fictif comprenant un titre, trois phrases dont la dernière contient un lien et un second titre. Comparer un démarrage direct et une arrivée par défilement. Vérifier la suite exacte des mots remis à la synthèse, y compris le début du paragraphe. Contrôler le résultat avant et après la fusion dans FishAccessibilityService, puis la coupe dans matchPage et sliceBlocks de FishOverlayService. Ce sont des hypothèses à isoler.
2. Tester un lien isolé comme nœud Android au milieu d’une ligne OCR, puis une liste coupée au bord inférieur. Vérifier l’ordre et l’absence de répétition. Ajouter un cas où le nœud Android contient aussi du texte masqué. La règle de recouvrement peut garder le bloc entier même lorsque seule son amorce est visible.
3. Diminuer l’opacité de la surbrillance en lecture et contrôler sa position après déplacement sur fonds clair et sombre. Refaire les vérifications terrain encore ouvertes ci-dessus.

## Journal

- 2026-12-18 Codex — analyse vidéo Grok 1.18.1, 445 contrôles Java réussis sur la branche de travail. Les cas terrain ci-dessus restent à couvrir. Documentation seule, aucun APK livré.

- 2026-12-18 Claude 1.18.1 (38) : fusion OCR/natif par recouvrement de mots (une seule copie par paragraphe) ; dans un navigateur, lecture de la seule surface web, OCR compris ; texte des images et libellés de boutons-icônes ignorés ; en mode sélection, le glissement est rejoué sur la page sans élan (le saut de 60 % reste en secours). Tests unitaires, lint et test émulateur CI verts. Vérifié sur téléphone : partiellement (retour global positif d'Armel).

## Points ouverts hors code

- `lib/fishreader-v12.keystore` est publié dans ce dépôt public : à retirer et à considérer comme compromis.
- `main` est restée à Fish Reader v1.2 : fusionner la PR #1 quand la version sera stable.
