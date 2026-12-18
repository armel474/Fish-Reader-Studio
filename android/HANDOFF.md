# Passation Vespr Vox

Fichier d'échange entre Claude et Codex. Le lire avant toute session, le mettre à jour avant de pousser.

## Règles

- Un seul agent travaille à la fois. Armel passe la main (« Codex a fini, à toi » et inversement).
- Branche unique : `codex/android-scan-sessions-ocr`. Seuls les builds CI de la PR #1 sont signés avec la clé de l'APK installé. Un build d'une autre branche ne s'installe pas par-dessus.
- Incrémenter `versionCode` dans `android/app/build.gradle` à chaque APK livré.
- Dépôt public : aucune capture d'écran, clé, mot de passe ni donnée personnelle. Décrire les observations en texte.
- Lancer `sh android/tests/run.sh` avant de pousser.

## État

- Livré, à installer : 1.19.1-dev (versionCode 42), package `app.fishreadv2.preview`.
- Prochain versionCode libre : 43.
- À qui la main : Codex (tests terrain 1.18.3 et 1.19.0). Armel teste sur plusieurs jours avant retour.

## Observations terrain (dernier test)

Format : `[date] [app testée] Attendu : … / Obtenu : … / Gravité : bloquant | gênant | mineur`

### 1.18.2 — capture vidéo du 18 décembre, durée 04:38

Version indiquée par le testeur. Comparaison image et audio, sans accès à la file interne. La capture montre plusieurs applications. Seuls les libellés génériques utiles à la reproduction sont repris ici.

- [2026-12-18] [Manus, 03:54–04:02] Attendu — ignorer le champ de saisie fixe au bas de la fenêtre. Obtenu — après les en-têtes du tableau, la voix prononce « Envoyer un message à Manus », texte indicatif du champ visible. Gravité — gênant. Vérifier les deux chemins, arbre Android et OCR. Exclure la zone du compositeur et ses enfants, tout en conservant cette phrase si elle appartient au corps d’un article.
- [2026-12-18] [Manus, 03:54–04:02] Attendu — tableau de deux colonnes lu de gauche à droite puis ligne par ligne. Obtenu — « Entreprise » puis « Priorité » alors que la colonne Priorité est à gauche. La première tentative de « Priorité » est interrompue pendant un changement de vitesse. Les deux lignes visibles ne sont pas entendues avant le champ de saisie et l’arrêt. Gravité — gênant. Refaire à vitesse fixe avec deux lignes factices dont la seconde colonne est un lien, puis répéter avec un changement de vitesse. Comparer les blocs du rapport et la file audio avant de conclure à une perte de données.
- [2026-12-18] [Article, 00:01–00:53] Le paragraphe après le premier intertitre est lu jusqu’au bout malgré le déplacement. La source arrive avant la liste, les trois critères sont énoncés dans l’ordre. Résultat encourageant, le cas Grok précis de 1.18.1 reste à rejouer.
- [2026-12-18] [Edge, 01:18–01:48] La voix passe du titre au texte puis à l’étape suivante. Aucun libellé d’onglet ni paragraphe entier répété entendu dans cet extrait. Le lien court est lu à sa place. Le test ne couvre pas toutes les pages ni les images décrites.
- [2026-12-18] [Affichage] Sur fond clair, voile turquoise assez marqué en début de clip (00:13), puis traits fins lisibles dans Edge (01:38). Sur fond sombre dans Manus (03:14 et 04:31), texte clair lisible et soulignement visible. La pilule de droite recouvre parfois des fins de lignes, notamment le titre dans Edge vers 01:20. Gravité — mineur. Tester un ancrage dans la marge.

Le bouton « Comparer le texte » apparaît, mais aucun rapport de scan exploitable n’est visible. Les sources N/O/M/G ne peuvent pas être déduites de la vidéo. Le glissement en mode sélection reste à mesurer.

### Historique 1.18.1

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

Nouveau en 1.19.0 — contrôles média de la lecture d’écran (bulle), à vérifier avec des écouteurs Bluetooth :
1. Pendant une lecture : bouton lecture/pause des écouteurs, puis suivant et précédent (une phrase).
2. Éteindre l’écran pendant la lecture : la voix continue jusqu’à la fin du texte chargé, sans coupure entre les phrases.
3. Commandes sur l’écran de verrouillage : pause, reprise, phrase suivante.
4. Déconnecter les écouteurs pendant la lecture : pause immédiate, pas de bascule sur le haut-parleur.
5. Recevoir un appel ou lancer une autre lecture audio : pause. Après la fin de la lecture, les boutons des écouteurs doivent revenir à Spotify ou YouTube.
6. Bouton lecture des écouteurs sans lecture chargée : rien ne se passe (pas de scan).

Retour d’Armel sur 1.19.0 : tests 1 à 3 OK (écouteurs, écran verrouillé). Seul défaut : le lecteur restait dans le volet sans moyen de le fermer. Corrigé en 1.19.1, à vérifier :
7. Bouton « Fermer » du lecteur (volet ou écran verrouillé) : la lecture s’arrête, le lecteur disparaît, la bulle revient au cercle.
8. Fin naturelle de la lecture (sans page suivante) : le lecteur disparaît seul.
9. Pause de plus de 15 min : le lecteur quitte le volet ; la bulle reprend la lecture et le lecteur revient.

Rapport de scan (build debug) : dans les commandes, toucher « Comparer le texte ». Le rapport du scan s’affiche maintenant **en premier** (16 lignes). **Appui long sur le même bouton : rapport complet copié.** Le coller tel quel ici, anonymisé si besoin. Sans lui, les cas d’ordre de lecture restent des hypothèses.

1. Codex : Manus, tableau à deux colonnes. Attendu en 1.18.3 : « Priorité » puis « Entreprise », puis chaque ligne de gauche à droite. Vitesse fixe pendant l’essai. Coller le rapport de scan.
2. Codex : Manus, champ de saisie. Attendu : « Envoyer un message à Manus » n’est plus lu.
3. Codex : cas Grok 1.18.1 précis (paragraphe après « Le site ») à rejouer, avec rapport de scan.
4. Codex : glissement vertical en mode sélection (distance du doigt, sans saut) ; page avec images (descriptions non lues).
5. Ouvert, non traité : la pilule de droite recouvre parfois des fins de lignes (mineur). Proposition à évaluer : l’ancrer dans la marge.

## Journal

- 2026-12-18 Claude 1.19.1 (42) : lecteur média refermable. Bouton « Fermer » (action personnalisée, et commande stop) = fin de session comme la bulle. Pause de 15 min : lecteur retiré du volet, lecture gardée. Compilation, lint et tests OK. Vérifié sur téléphone : non.
- 2026-12-18 Claude 1.19.0 (41) : contrôles média pour la lecture d’écran (nouvelle classe ScreenMedia) : session média (écouteurs, écran verrouillé, volet), focus audio (pause sur appel ou autre lecture), pause au débranchement des écouteurs, verrou de veille partiel pendant la lecture pour continuer écran éteint. La bibliothèque (BookService) avait déjà ces fonctions. Compilation, lint et tests OK. Vérifié sur téléphone : non.
- 2026-12-18 Claude 1.18.3 (40) : ordre de lecture par rangées visuelles (cellules de hauteur proche qui se recouvrent lues de gauche à droite, même décalées de quelques pixels) dans les trois chemins (natif, OCR, fusion). Champ de saisie : un champ court qui affiche son texte indicatif est exclu (isShowingHintText), et les invites courtes de type « Envoyer un message à … » sont ignorées, OCR compris. Rapport de scan affiché en premier et sur 16 lignes. Lignes de tableau non entendues avant l’arrêt : pas de correctif sans rapport de scan (peut venir de l’ordre corrigé ici). Tests, compilation et lint OK. Vérifié sur téléphone : non.
- 2026-12-18 Codex — capture 1.18.2 analysée, 448 contrôles Java réussis sur la révision 29dd4343. Documentation seule, aucun APK livré.

- 2026-12-18 Claude 1.18.2 (39) : correction d’une régression de la 1.18.1, cause probable du défaut bloquant Grok de 03:20. La règle « conteneur » écartait un paragraphe natif dont l’OCR avait déjà retiré les lignes (lignes « possédées ») : il ne restait que des fragments. Le bloc natif n’est maintenant écarté que si l’OCR n’a gardé aucune de ses lignes. Surlignage en lecture : voile 16 % + barre sous les mots, texte à plein contraste. Rapport de scan copiable (build debug). Liens et listes : pas de correctif à l’aveugle, en attente du rapport de scan. Tests, compilation et lint OK. Vérifié sur téléphone : non.
- 2026-12-18 Codex — analyse vidéo Grok 1.18.1, 445 contrôles Java réussis sur la branche de travail. Les cas terrain ci-dessus restent à couvrir. Documentation seule, aucun APK livré.

- 2026-12-18 Claude 1.18.1 (38) : fusion OCR/natif par recouvrement de mots (une seule copie par paragraphe) ; dans un navigateur, lecture de la seule surface web, OCR compris ; texte des images et libellés de boutons-icônes ignorés ; en mode sélection, le glissement est rejoué sur la page sans élan (le saut de 60 % reste en secours). Tests unitaires, lint et test émulateur CI verts. Vérifié sur téléphone : partiellement (retour global positif d'Armel).

## Points ouverts hors code

- `lib/fishreader-v12.keystore` est publié dans ce dépôt public : à retirer et à considérer comme compromis.
- `main` est restée à Fish Reader v1.2 : fusionner la PR #1 quand la version sera stable.
