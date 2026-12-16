# FishReader Android — 1.12.0-dev

Application personnelle hors ligne, sans compte, dérivée des sources Java du
projet `app.fishreadv2`. La version debug Fish Reader Test utilise le suffixe .preview pour cohabiter avec la 1.5, avec ses propres autorisations et préférences. La branche de travail est
`codex/android-scan-sessions-ocr` ; les APK 1.2 de `public/` ne sont pas remplacés.

## Utilisation

Dans Réglages, Taille de la bulle ajuste le bouton au repos de 28 à 56 dp. La valeur par défaut est 40 dp. La zone tactile garde au moins 48 dp. La pilule de lecture reste inchangée.

- Sans document chargé, toucher la bulle lance un scan et propose les blocs.
- Pendant la lecture, toucher le logo animé pour suspendre la voix. Toucher ▶
  pour reprendre. Les voix intégrées gardent la position audio si la voix,
  la vitesse et la phrase restent inchangées. Les trois points ouvrent les commandes.
  Sans piste chargée, le bouton du haut ouvre également les commandes. Le panneau
  propose lecture/pause, arrêt, sauts de phrase, sélection d'un autre bloc,
  voix, vitesse, nouveau scan et texte copié. Toucher à l'extérieur le replie.
- Pause suspend la lecture. Terminer la session efface la position, la file audio et le document. Nouveau scan remplace le document.
- Le panneau se place dans les limites de l'écran sans modifier l'ancrage
  mémorisé de la petite bulle. Ses boutons ont une hauteur minimale de 44 dp.
- Un geste vertical dans la sélection tente un défilement du contenu via
  l'accessibilité, puis actualise les blocs. Si l'application ne propose pas
  cette action, fermer la sélection, défiler puis relancer le scan.

- Dans la version de test, ouvrir les commandes puis Comparer le texte pour consulter la phrase captée et sa préparation vocale. Le panneau efface cet aperçu à la fermeture.
- Les voix intégrées utilisent une piste en continu et préparent jusqu’à trois phrases supplémentaires. Les grilles courtes et alignées se lisent par ligne avec les en-têtes identifiés.

## Suivi du défilement

Réglages → Défilement conserve le choix précédent par défaut.

- Écran visible lit le scan sans défilement.
- Suivi manuel analyse la page pendant la fin de la phrase. En cas de correspondance ambiguë, toucher la suite dans la sélection.
- Lecture continue prépare la suite à la dernière phrase. Si un bloc
  accessible contient la suite, le lecteur la lit directement. Sinon, il
  demande un défilement vertical à Android et recherche au moins trois mots
  communs non ambigus à la jonction. Le suivi reste lié à la fenêtre choisie.

La lecture automatique s’arrête si la suite est incertaine, si la page se
répète, après 100 transitions ou si la zone ne défile pas. Les repères de fin
de réponse et d’article sont heuristiques. Tester sur Edge, ChatGPT et Claude
une réponse longue, deux réponses consécutives et la pause en cours de
transition. Vérifier aussi le changement de fenêtre et le volet système.
Une phrase très courte peut finir avant la préparation du prochain écran.

Pause et Stop désarment le suivi. Un changement d'application ou de fenêtre ferme
la session ; revenir n'entraîne pas de reprise automatique. Les fenêtres de menu
propres à FishReader sont distinguées de son écran principal.

**Limite à tester :** Android n'expose pas d'identifiant de document universel.
Deux documents ouverts dans une même fenêtre avec un titre identique peuvent
être indiscernables. Dans ce cas, utiliser Nouveau scan. Si aucune métadonnée de
fenêtre n'est accessible, le scan OCR manuel reste possible mais le suivi n'est
pas armé. Le rapprochement OCR est conservateur et peut relire une phrase dont
la segmentation a changé ; il ne doit pas supprimer un passage incertain.

## Interface et traitement local

Accueil, Voix et Réglages sont accessibles séparément. Les thèmes Papier, Sépia
et Nuit reprennent les jetons du design original et s'appliquent à l'application
et aux commandes flottantes. Aucun compte ni service de synchronisation n'est
ajouté. La permission INTERNET est explicitement retirée de l'APK, y compris
lorsqu'une dépendance la déclare.

L'extraction combine accessibilité et OCR ML Kit latin embarqué. Les champs de
message et les petits contrôles identifiables sont exclus des candidats et des
zones OCR. Les grands éditeurs de document ne sont pas exclus par leur seul
caractère éditable. L'OCR nécessite Android 11+, et un écran protégé peut refuser
la capture.

La liste des voix affiche les voix françaises signalées comme locales et installées
par le moteur Android. Les noms de région numérotés sont accompagnés des identifiants
du moteur. À qualité déclarée égale, le français canadien passe en premier.
Les anciens profils sont remplacés par la première voix disponible. Comparer les voix
avec le même extrait en mode avion. Le bouton de gestion ouvre les paramètres Android.
Siwis et Tom (Piper français medium int8) sont intégrés. La préférence Android existante reste prioritaire si disponible. Sinon Siwis est proposée. La première lecture décompresse les modèles en stockage privé. La reprise Piper repart du début du segment courant (320 caractères au maximum).

La phrase suivante est préparée pendant la lecture. La reprise utilise le dernier
segment indiqué par le moteur, ou le début de la phrase sans indication de position.
Un défilement sans suivi supprime le surlignage périmé et laisse jouer le texte chargé.
Une sélection partagée par Android est indépendante du défilement.

## Compilation et vérification

Prérequis : JDK 17, Android SDK Platform 34 et Build Tools 34.0.0.
Configurer `ANDROID_HOME` ou `android/local.properties`.

```sh
sh android/tests/run.sh
bash android/voices.sh
cd android
sh gradlew assembleDebug lintDebug --no-daemon
```

APK : `android/app/build/outputs/apk/debug/app-debug.apk`.
Le premier build télécharge Gradle, le plugin Android et les dépendances ML Kit.
Le workflow `.github/workflows/android-debug.yml` exécute les tests, compile,
lance lint et vérifie l'absence de permission INTERNET avant de conserver l'APK
comme artefact pendant trente jours. Il réutilise une clé de développement via le
cache GitHub Actions ; une première installation signée autrement peut refuser
la mise à jour. Ce mécanisme ne remplace pas une clé de signature de production.

Les tests Java couvrent les résultats de scan obsolètes et le périmètre d'une
session : aucun suivi au repos, pause respectée, changement de fenêtre/document,
texte copié, chevauchement déjà lu et relecture intentionnelle. Ils ne remplacent
pas les essais sur Galaxy S25 Ultra / Android 16.

## Essais sur téléphone

1. Activer l'option de suivi, rester au repos puis défiler dans l'accueil et les
   réglages : aucun scan spontané. Ouvrir FishReader : aucun autoscan de lui-même.
2. Scanner un texte dans Meta AI, choisir un bloc et lire. Tester une pause de 60 secondes au milieu de la phrase, reprendre puis toucher ⋯ pour vérifier les
   commandes compactes, position de la bulle conservée, menus voix/vitesse utilisables.
3. Toucher hors du panneau, puis rouvrir. Tester Pause et Stop : pas de scan ni
   de reprise audio au défilement. Le document conserve ses commandes.
4. Reprendre la lecture et défiler dans le même document : actualisation après
   stabilisation, sans lecture du champ de saisie et avec réduction des répétitions.
5. Changer d'application, ouvrir un autre PDF ou tourner le téléphone : vérifier
   la fermeture de la session, y compris le cas de deux documents dans la même
   fenêtre. Ne pas considérer ce dernier cas garanti sans ces essais.
6. Tester le défilement dans les cadres de sélection, Word, les écrans protégés,
   la capture annulée, les thèmes et le fonctionnement en mode avion.

## Synthèse intégrée

La commande de préparation utilise Bash, curl, sha256sum, tar, bzip2 et Python 3.
Les binaires proviennent des [versions de sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.12.26)
et des [modèles Piper convertis](https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models).
Les empreintes sont fixées dans voices.sh. Ce prototype personnel cible uniquement arm64-v8a.
Avant redistribution, examiner les licences des voix
[Siwis](https://huggingface.co/rhasspy/piper-voices/tree/main/fr/fr_FR/siwis/medium)
et [Tom](https://huggingface.co/rhasspy/piper-voices/tree/main/fr/fr_FR/tom/medium),
du moteur et des données eSpeak NG.

Tester chaque voix en mode avion, les changements de vitesse, les sauts rapides
et l’arrêt pendant le chargement. Le test de synthèse Linux vérifie les modèles.
Il ne mesure pas le temps de démarrage ni le fonctionnement audio du téléphone.

## Lecture et sélection 1.7

- Les voix intégrées utilisent des pauses minimales modulées par le débit et
  réduites du silence déjà présent en fin d’extrait. Un changement de paragraphe
  laisse au moins 440 ms à vitesse normale. Les virgules des courtes énumérations
  restent gérées par le modèle. Les questions fermées reçoivent une légère
  montée finale et les affirmations une retombée. Les voix Android conservent
  leur propre interprétation de la ponctuation.
- En sélection, la bulle et les numéros disparaissent. Toucher un passage
  commence la lecture. Toucher le titre de la barre la déplace en bas ou en haut
  pour dégager le texte. Les cadres utilisent des reflets translucides, sans flou.
- Vérifier sur téléphone les listes serrées, la lecture à débit élevé, le thème
  sombre et la sélection près de la barre. Les extraits comparatifs de la CI
  utilisent les modèles Linux et le même traitement Java que le téléphone.

## Lecture par phrase 1.8

Les virgules, deux-points et points-virgules restent dans la phrase transmise à
Piper. Les phrases de plus de 320 caractères sont coupées de préférence après
une ponctuation intermédiaire. Les lignes proches et alignées qui paraissent
continuer la même phrase sont regroupées avant la sélection. Les espacements et
les listes restent des indices, une page complexe peut nécessiter une vérification.

Tom conserve sa hauteur native et utilise une variation de durée réduite et un
débit de base légèrement ralenti. Siwis garde ses inflexions de la 1.7.
Comparer à vitesse égale avec le bouton de démonstration. Les quatre extraits
de validation reproduisent la synthèse Linux des versions 1.7 et 1.8, sans
simuler la latence de lecture du téléphone.

## Édition personnelle 1.9

- Miro complète Siwis et Tom. Modèle français de TigreGotico Lda,
  [OpenVoiceOS](https://huggingface.co/OpenVoiceOS/pipertts_fr-FR_miro),
  [CC BY-NC-ND 4.0](https://creativecommons.org/licenses/by-nc-nd/4.0/).
  Conversion Piper High INT8 distribuée via sherpa-onnx. Vérifier les droits
  sur la conversion et les données avant toute diffusion à des tiers.
  Débit de base de Miro augmenté de 16 % pour compenser sa lenteur.
- L’APK de test cible les téléphones ARM64. La version précédente de Tom et
  les réglages de Siwis restent disponibles. Les modèles sont extraits
  au premier usage après la mise à jour.
- Les flèches, pictogrammes décoratifs, glyphes privés et certains libellés
  de liens sont filtrés avant la synthèse. Une flèche porteuse de sens peut
  également disparaître. Les erreurs OCR transformées en lettres peuvent rester.
- Le suivi optionnel attend la fin de la phrase en cours et 420 ms sans
  mouvement avant la nouvelle capture. La reprise compare les derniers passages
  dans l'ordre et recherche les chevauchements d'au moins cinq mots en cas de
  phrase tronquée. Si les lignes changent ou si le défilement dépasse le texte
  non lu, vérifier le passage et utiliser la sélection manuelle.

## Navigation 1.10.0

Toucher la phrase directement dans le scan. Le surlignage suit la voix.
Pendant la lecture, les gestes restent disponibles pour l’application dessous.
Pour changer de point de départ, ouvrir les commandes puis toucher ▤.
Après un défilement, relancer le scan si nécessaire.

Reprendre propose la dernière phrase interrompue sur le même écran pendant
30 minutes, si la phrase et son contexte sont identifiables sans ambiguïté.
Les empreintes restent en mémoire dans le service. Tout lire et le toucher
direct restent prioritaires. Vérifier deux phrases sur une même ligne, un
retour à la ligne, une interruption en troisième phrase et un autre document.
Les positions sont estimées si les mots de l’OCR ne correspondent pas au texte.
Sur Android 11 ou ultérieur, les paragraphes de plusieurs phrases peuvent
déclencher une reconnaissance locale complémentaire lors du scan.

L’ouverture du volet système doit préserver le texte déjà chargé et sa lecture.
Les captures en attente sont annulées. Vérifier sur One UI que le volet de
notifications et les réglages rapides n’interrompent pas une lecture dans Word,
que leurs notifications ne sont pas lues et que le passage à une autre application
ferme toujours la session. Tester le choix de la phrase 3 après un nouveau scan.
