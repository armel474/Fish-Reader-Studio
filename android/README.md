# Vespr Vox Android — 1.19.1-dev

Application personnelle hors ligne, sans compte, dérivée des sources Java du
projet `app.fishreadv2`. La version debug Vespr Vox utilise le suffixe .preview pour cohabiter avec la 1.5, avec ses propres autorisations et préférences. La branche de travail est
`codex/android-scan-sessions-ocr` ; les APK 1.2 de `public/` ne sont pas remplacés.

## Bibliothèque et partage

Ouvrir Mes lectures, puis choisir un PDF, un DOCX ou un TXT UTF-8. Le partage Android accepte aussi un fichier unique ou un lien HTTPS public. Le chargement d’un lien nécessite un appui explicite. Les articles nécessitant un compte, JavaScript ou une redirection vers un autre domaine nécessitent le partage du texte. L’import est limité à 100 Mo, 1 000 pages PDF et deux millions de caractères. Les PDF protégés ne sont pas pris en charge.

L’application garde le texte extrait dans son stockage privé hors sauvegarde. Une croix permet de supprimer une lecture et sa position. La bibliothèque fonctionne sans le service d’accessibilité. La lecture en arrière-plan garde le processeur éveillé pendant la synthèse et propose des commandes multimédias. La reprise se fait au début de la phrase en cours.

## Utilisation

Dans Réglages, Taille de la bulle ajuste le bouton au repos de 28 à 56 dp. La valeur par défaut est 40 dp. La zone tactile garde au moins 48 dp. La pilule affiche les ondes pendant la lecture et le bouton de reprise en pause.

- Sans document chargé, sélectionner du texte dans l’application puis toucher la bulle. Si Android fournit une sélection visible et unique, seule cette sélection est lue. Sinon le sélecteur de mots s’ouvre.
- Pendant la lecture, toucher le logo animé pour suspendre la voix. Toucher ▶
  pour reprendre. Les voix installées gardent la position audio si la voix,
  la vitesse et la phrase restent inchangées. Le chevron ouvre les commandes.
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
- Les voix installées utilisent une piste en continu et préparent jusqu’à trois phrases supplémentaires. Les grilles courtes et alignées se lisent par ligne avec les en-têtes identifiés.

## Suivi du défilement

Le défilement assisté est proposé aux nouvelles installations. Les anciens réglages sont conservés. Deux flèches apparaissent par défaut dès la sélection d’un texte à l’écran, pendant la lecture et en pause, quel que soit le mode. On peut les déplacer et régler leur taille ou les masquer dans Réglages → Défilement. Elles ne concernent ni la bibliothèque ni le texte copié.

Pendant la lecture, ↑ remonte sans ouvrir la sélection et repasse en mode assisté. ↓ cherche la suite. Les phrases déjà chargées restent dans la file. Les deux flèches restent visibles pendant le contrôle du déplacement, avec une courte désactivation pour éviter un double appui. En sélection, les cadres sont recalculés après le déplacement. En pause, les commandes conservent la position audio. Pour redémarrer ailleurs, choisir une phrase via les commandes.

- Écran visible conserve la lecture chargée. Un appui explicite sur ↓ pendant la lecture active le suivi pour la session.
- Suivi manuel et défilement assisté recherchent la suite après le déplacement.
- Lecture automatique cherche la suite à trois phrases de la fin, dans le texte accessible puis par défilement Android. Maintenir ↓ pendant la lecture pour activer ou désactiver ce mode.
- Dès Android 15, Vespr Vox demande un déplacement de 60 % aux applications compatibles. La distance réelle dépend de l’application. Avec le glissement de secours activé, un refus ou une immobilité confirmée permet un seul geste de 60 % de la zone utilisable. Aucun second geste en cas de déplacement incertain.
- Un raccord ambigu coupe les avances automatiques et laisse finir le texte chargé. Une phrase visible peut retrouver sa surbrillance sans être ajoutée une seconde fois. Une fenêtre sans identifiant permet un scan ponctuel, sans déplacement piloté.
- Réglages → Diagnostic de lecture active un historique local de 64 événements en mémoire. Les mesures distinguent scan, déplacement, raccord, synthèse, attente de page et tampon vide. Aucune image, phrase ou identité d’application ne figure dans ce diagnostic.

Un changement d'application ou de fenêtre ferme la session. Les volets système temporaires suspendent les captures. Android ne distingue pas toujours deux documents de même titre dans une même fenêtre. Utiliser Nouveau scan en cas de doute.

Le test Android de `tests/device` utilise un émulateur jetable et une autre application qui affiche un article synthétique. Il remplace uniquement la génération des échantillons de parole par du silence dans une copie distincte de l’application. Les commandes, l’accessibilité, la capture et la file audio utilisent le code Android. Cette copie ne doit jamais être distribuée.

## Interface et traitement local

Accueil, Voix et Réglages sont accessibles séparément. Les thèmes Papier, Sépia
et Nuit reprennent les jetons du design original et s'appliquent à l'application
et aux commandes flottantes. Aucun compte ni service de synchronisation n'est
ajouté. La connexion sert à télécharger les voix et, après confirmation, à charger les liens partagés. L’analyse de l’écran et la synthèse se font localement.

Sur Android 11 et plus, chaque scan complète le texte accessible avec les lignes reconnues localement par ML Kit dans les zones non couvertes. Cela permet de lire un PDF même si Android ne fournit que le texte de la barre d’outils. Si les caractères sont très petits, agrandir la page ou ouvrir le PDF dans la bibliothèque. Les champs de
message et les petits contrôles identifiables sont exclus des candidats et des
zones OCR. Les grands éditeurs de document ne sont pas exclus par leur seul
caractère éditable. L'OCR nécessite Android 11+, et un écran protégé peut refuser
la capture.

Dans Voix, télécharger un ou deux packs en Wi-Fi, puis sélectionner un profil et toucher Écouter un exemple. Supertonic 3 (129 Mo depuis GitHub) propose quatre profils dans l’ordre du comparatif (0, 5, 2, 7). Pocket TTS (234 Mo depuis Hugging Face) propose Estelle et Paul sans clonage. Laisser l’application ouverte pendant le téléchargement. En cas de coupure, relancer le téléchargement pour reprendre si le serveur le permet.

Les fichiers sont vérifiés par SHA-256 avant installation dans le dossier privé voices-113. Les deux packs installés occupent environ 379 Mo. Mettre à jour sans désinstaller pour les conserver. Effacer les données de l’application supprime les voix.

Les dates ISO, heures, montants, nombres et pourcentages sont développés pour la synthèse uniquement. Les sigles sont préparés selon le moteur. Les formats ambigus restent à contrôler, notamment les nombres avec séparateurs anglophones. Une erreur OCR peut toujours modifier un chiffre. Utiliser Comparer le texte dans les commandes avant de signaler un problème de prononciation.

La phrase suivante est préparée pendant la lecture. La reprise utilise le dernier
segment indiqué par le moteur, ou le début de la phrase sans indication de position.
Un défilement sans suivi supprime le surlignage périmé et laisse jouer le texte chargé.
Une sélection partagée par Android est indépendante du défilement.

## Compilation et vérification

Prérequis : JDK 17, Android SDK Platform 34 et Build Tools 34.0.0.
Sur Linux x86_64, installer Rust stable avec rustup et le NDK Android. Définir `ANDROID_NDK_HOME`. Configurer `ANDROID_HOME` ou `android/local.properties`.

```sh
sh android/tests/run.sh
bash android/pocket/build.sh
bash android/voices.sh
cd android
sh gradlew assembleDebug lintDebug --no-daemon
```

APK : `android/app/build/outputs/apk/debug/app-debug.apk`.
Le premier build télécharge Gradle, le plugin Android et les dépendances ML Kit.
Le workflow `.github/workflows/android-debug.yml` exécute les tests, compile,
lance lint et vérifie la permission INTERNET, la taille inférieure à 100 Mo et l’absence des modèles vocaux dans l’APK avant de le conserver
comme artefact pendant trente jours. Il réutilise une clé de développement via le
cache GitHub Actions ; une première installation signée autrement peut refuser
la mise à jour. Ce mécanisme ne remplace pas une clé de signature de production.

Pour tester les téléchargements après compilation, depuis android, utiliser JDK 17 et les dépendances déjà résolues par Gradle. Le test télécharge les deux packs dans un dossier temporaire, vérifie le rejet d’un fichier corrompu, la reprise d’écriture et la réutilisation locale. Pour le lancer sans réseau, passer à la classe de test le chemin de l’archive Supertonic puis celui du dossier des quatre fichiers Pocket.

```sh
deps=$(find ~/.gradle/caches/modules-2/files-2.1 -name 'commons-compress-1.27.1.jar' -o -name 'commons-io-2.16.1.jar' -o -name 'commons-lang3-3.16.0.jar' | paste -sd: -)
mkdir -p build/voice-tests
javac -cp "$deps" -d build/voice-tests app/src/main/java/app/fishreadv2/VoiceFiles.java tests/VoiceFilesTest.java
java -cp "build/voice-tests:$deps" app.fishreadv2.VoiceFilesTest
```

Les tests Java couvrent les résultats de scan obsolètes et le périmètre d'une
session : aucun suivi au repos, pause respectée, changement de fenêtre/document,
texte copié, chevauchement déjà lu et relecture intentionnelle. Ils ne remplacent
pas les essais sur Galaxy S25 Ultra / Android 16.

## Essais sur téléphone

1. Activer l'option de suivi, rester au repos puis défiler dans l'accueil et les
   réglages : aucun scan spontané. Ouvrir Vespr Vox : aucun autoscan de lui-même.
2. Scanner un texte dans Meta AI, choisir un bloc et lire. Tester une pause de 60 secondes au milieu de la phrase, reprendre puis toucher le chevron pour vérifier les
   commandes compactes, position de la bulle conservée, menus voix/vitesse utilisables.
3. Toucher hors du panneau, puis rouvrir. Tester Pause puis Terminer la session. Seule la pause conserve la position.
4. Reprendre la lecture et défiler dans le même document : actualisation après
   stabilisation, sans lecture du champ de saisie et avec réduction des répétitions.
5. Changer d'application, ouvrir un autre PDF ou tourner le téléphone : vérifier
   la fermeture de la session, y compris le cas de deux documents dans la même
   fenêtre. Ne pas considérer ce dernier cas garanti sans ces essais.
6. Tester le défilement dans les cadres de sélection, Word, les écrans protégés,
   la capture annulée, les thèmes et le fonctionnement en mode avion.

## Synthèse intégrée

La compilation récupère les sources de Kyutai épinglées dans pocket/build.sh et construit libfishpocket.so pour arm64-v8a. Le code Rust lit des fichiers locaux uniquement. Supertonic 3 utilise sherpa-onnx 2.0.4. Les empreintes des modèles sont dans VoiceFiles.java. Les notices et restrictions d’usage sont accessibles dans Voix → Licences et conditions. Version de test privée. Vérifier les obligations de redistribution avant toute publication.

Vérifier sur téléphone le basculement entre les moteurs à 1× et 1,25×, la première lecture après installation en mode avion, les montants et les sigles, la pause en cours de chargement et les gestes de défilement. Les tests de bureau ne mesurent ni la consommation ni la latence sur Android.

## Correctifs 1.19.1

- Le lecteur du volet et de l’écran de verrouillage a un bouton « Fermer » : il termine la session comme le bouton d’arrêt de la bulle, et le lecteur disparaît.
- Une lecture laissée en pause 15 minutes retire son lecteur du volet. Elle reste chargée : la bulle la reprend, et le lecteur revient.

## Nouveautés 1.19.0 — écouteurs et écran éteint en lecture d’écran

- Boutons des écouteurs : lecture/pause ; suivant et précédent passent d’une phrase. Écouteur filaire : un appui = pause/lecture, deux = phrase suivante.
- Pause automatique quand les écouteurs sont débranchés ou déconnectés, et pendant un appel ou une autre lecture audio. La reprise se fait à la main.
- Écran éteint : la lecture continue jusqu’à la fin du texte déjà chargé. Android ne permet ni de lire ni de faire défiler un écran verrouillé : pour un long article écran éteint, partager le lien vers Vespr Vox (bibliothèque).
- Commandes sur l’écran de verrouillage et dans le volet des notifications pendant une lecture.
- Les commandes des écouteurs n’agissent que sur une lecture chargée et ne lancent jamais de scan.

## Correctifs 1.18.3

- Tableaux : les cellules d’une même rangée sont lues de gauche à droite, même si l’une est quelques pixels plus haute.
- Le texte indicatif d’un champ de saisie (« Envoyer un message à … ») n’est plus lu.
- Build debug : le rapport de scan s’affiche en premier dans « Comparer le texte ».

## Correctifs 1.18.2

- Un paragraphe natif n’est plus écarté quand l’OCR a déjà retiré ses lignes visibles (régression 1.18.1 : paragraphe sauté).
- Surlignage en lecture : voile léger et barre sous les mots, sans pâlir le texte.
- Build debug : « Comparer le texte » affiche le rapport du dernier scan ; appui long pour le copier.

## Correctifs 1.18.1

- Un paragraphe n’est plus lu deux fois quand l’OCR coupe une ligne au bord de l’écran et qu’Android fournit le paragraphe entier : une seule copie est gardée.
- Dans un navigateur (Edge, Chrome, Samsung Internet), seule la page est lue : ni onglets, ni barre d’adresse, ni menus, y compris par l’OCR.
- Le texte de remplacement des images et les libellés des boutons-icônes ne sont plus lus.
- En mode sélection, glisser verticalement fait défiler la page de la distance du doigt, sans élan, puis l’écran est relu. L’ancien saut de 60 % reste en secours.

À vérifier sur téléphone : Edge et Chrome sur une page longue, une page avec images, l’application Grok, et un glissement court puis long en mode sélection.

## Navigation 1.18.0

Toucher un mot pour lire à partir de celui-ci. Maintenir un mot, glisser ou déplacer les deux poignées pour délimiter un passage. Lire la sélection s’arrête à sa fin. La croix annule le passage. Une zone vide permet de déplacer les commandes de haut en bas.
Pendant la lecture, les gestes restent disponibles pour l’application dessous.
Pour changer de point de départ, ouvrir les commandes puis toucher les lignes de texte.
Après un défilement, relancer le scan si nécessaire.

Reprendre propose la dernière phrase interrompue sur le même écran pendant
30 minutes, si la phrase et son contexte sont identifiables sans ambiguïté.
Les empreintes restent en mémoire dans le service. Tout lire et le toucher
direct restent prioritaires. Vérifier deux phrases sur une même ligne, un
retour à la ligne, une interruption en troisième phrase et un autre document.
Android fournit les positions des caractères quand elles sont disponibles. Sur Android 11 et plus, la reconnaissance locale complète les écrans incomplets. Une zone sans positions fiables ne déclenche aucune lecture au toucher. Utiliser Tout lire, le menu Android de sélection ou le partage.

L’ouverture du volet système doit préserver le texte déjà chargé et sa lecture.
Les captures en attente sont annulées. Vérifier sur One UI que le volet de
notifications et les réglages rapides n’interrompent pas une lecture dans Word,
que leurs notifications ne sont pas lues et que le passage à une autre application
ferme toujours la session. Tester le choix de la phrase 3 après un nouveau scan.
