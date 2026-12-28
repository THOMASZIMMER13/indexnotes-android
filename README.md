# IndexNotes

[![Build IndexNotes](https://github.com/THOMASZIMMER13/indexnotes-android/actions/workflows/build.yml/badge.svg)](https://github.com/THOMASZIMMER13/indexnotes-android/actions/workflows/build.yml)

IndexNotes est une application Android de prise de notes organisées en **dossiers et sous-dossiers**, sur le modèle de l'app Notes d'iOS, pensée pour être utilisée **entièrement au lecteur d'écran** (TalkBack et autres), et synchronisée avec Google Drive ou un serveur WebDAV.

> Projet en cours de développement.

## Fonctionnalités

### Disponibles
- **Écran principal** : « Toutes les notes » avec leur nombre, l'arborescence des dossiers et sous-dossiers, la section « Dossiers partagés ».
- **Mode « Modifier »** : renommer, déplacer et supprimer les dossiers, créer des sous-dossiers. Ces actions sont aussi dans le menu d'actions de TalkBack sur chaque dossier.
- **Liste des notes** d'un dossier ou de toutes les notes, triée par date de modification, date de création ou titre ; les notes épinglées restent en tête.
- **Recherche** en direct dans les titres et le texte, sans tenir compte des accents ni des majuscules.
- **Éditeur** avec enregistrement automatique ; déplacer ou supprimer une note avec confirmation.
- **Hors ligne** : tout est enregistré sur le téléphone.
- **Synchronisation Google Drive** : connexion avec le compte Google (accès limité aux seuls fichiers d'IndexNotes), un dossier « IndexNotes » dans votre Drive avec un fichier JSON par note et par dossier. Synchronisation à l'ouverture, quelques secondes après chaque modification, au retour du réseau et à la demande ; deux modifications d'une même note sont fusionnées quand elles touchent des lignes différentes, sinon les deux versions sont gardées. Un fichier absent de Drive est renvoyé, jamais effacé du téléphone : seule une suppression faite par l'utilisateur supprime. États affichés et lus par TalkBack : non connecté, en cours, synchronisé, hors ligne, erreur.

- **Synchronisation WebDAV**, au choix à la place de Google Drive : NAS Synology, Nextcloud, pCloud ou tout serveur WebDAV en https. Mêmes règles ; le mot de passe reste chiffré sur le téléphone. Le partage de dossiers entre personnes demande Google Drive.
- **Supprimées récemment** : dossiers et notes supprimés gardés 30 jours, avec restauration ou suppression définitive (aussi sur Drive).
- **Listes à cocher** dans une note (format Markdown `- [ ]`), cochées d'un double-tap avec TalkBack.
- **Dictée vocale** en français, ajoutée à la fin de la note.
- **Partage** du texte et **export Markdown** d'une note.
- **Verrouillage** d'une note par empreinte, visage ou code du téléphone : ni son texte ni un extrait ne s'affichent avant.
- **Mise à jour depuis l'app** (version google) : une recherche par jour au plus, à l'ouverture, désactivable. Elle lit `update.json`, publié avec chaque version, sans rien envoyer sur l'utilisateur. L'APK reçu doit avoir l'empreinte annoncée, la signature de l'app installée et un numéro plus grand ; Android demande ensuite de confirmer.
- **À propos** : la version, la licence, et les autres applications de l'auteur (XFiles, Lisio, JellyAccess). La version google les installe depuis leurs releases, en vérifiant leur signature ; la version libre ouvre leur page. La liste est dans l'app : rien n'est demandé au réseau avant d'appuyer.
- **Journal lisible** dans l'app (Dossiers partagés, puis « Voir le journal ») : synchronisations et erreurs, sans jeton ni contenu de note.

### Accessibilité
- Chaque élément est lu avec un libellé clair en français : « Travail, 3 notes », « Projets, sous-dossier de niveau 2, 2 notes », « Courses, modifiée il y a 5 minutes, début du texte ».
- Actions TalkBack sur chaque note (épingler, déplacer, supprimer) et chaque dossier.
- Titres de section pour naviguer vite, annonces vocales des actions (dossier créé, note déplacée, tri changé…).
- Cibles tactiles d'au moins 48 dp, couleurs à fort contraste, thème clair et sombre.

- **Partage de dossiers entre personnes** sur Google Drive, chiffré si on le souhaite.
- **Chiffrement** des notes verrouillées avant leur envoi sur Drive, avec un code de récupération.
- **Pièces jointes et notes vocales** (écran éteint compris), texte des photos lu sur le téléphone, transcription sur le téléphone avec Whisper ou avec votre clé Gemini.
- **Sauvegardes** complètes en ZIP (notes, pièces jointes, versions), chiffrées par mot de passe, à la demande ou chaque semaine.

> Une note verrouillée n'est lisible sur Google Drive par personne, une fois le chiffrement configuré ; sinon elle reste sur le téléphone.

## Architecture

- **Kotlin**, **Jetpack Compose** (Material 3), **MVVM** avec `StateFlow`, **Hilt**.
- **Room** : la base locale est la source de vérité ; Google Drive ou le serveur WebDAV n'en est qu'une copie synchronisée.
- `domain/` : les règles métier en Kotlin pur (recherche, tri, arborescence), testées sans téléphone.
- `data/` : la base Room et le dépôt de données.
- `ui/` : un écran par dossier (principal, liste des notes, éditeur) avec son ViewModel.

## Deux versions

- **google** (`IndexNotes.apk`) : Google Drive ou WebDAV, lecture du texte des photos.
- **libre** (`IndexNotes-libre.apk`, identifiant `fr.tzimmer.indexnotes.libre`) : sans aucune bibliothèque de Google Play, donc WebDAV seulement et sans lecture des photos. Elle s'installe à côté de l'autre ; les notes passent de l'une à l'autre par une sauvegarde ZIP ou le même serveur WebDAV.

Ce qui dépend de Google est dans `app/src/google`, son remplaçant dans `app/src/libre`. La CI refuse une version libre qui contiendrait les services Google.

## Construire

```
./gradlew assembleGoogleDebug  # version de développement (ou assembleLibreDebug)
./gradlew assembleRelease      # les deux versions signées (clés dans les secrets de la CI)
./gradlew testGoogleDebugUnitTest
```

La transcription sur le téléphone (whisper.cpp, en C++) n'est compilée que sur la CI, ou avec `-Pwhisper` ; elle demande alors le NDK et CMake :

```
./gradlew assembleGoogleDebug -Pwhisper
tools/whisper-check/run.sh   # une vraie transcription sur l'ordinateur, avec le pont natif de l'app
```

Les tests de synchronisation (`app/src/androidTest/…/sync`) font vivre plusieurs téléphones simulés autour d'un faux Google Drive et d'un faux serveur WebDAV : coupures réseau à chaque requête, suppressions croisées, milliers d'actions au hasard. Ils tournent sur l'émulateur de la CI.

Chaque push lance la vérification du format Kotlin, les tests unitaires et Android Lint, puis construit l'APK.

## Publier une version

1. Écrire la partie `## <version>` de `NOUVEAUTES.md` ; la version est celle de `gradle.properties` (`indexnotes.version`).
2. Une fois `main` vérifié par la CI : `git tag v<version>` puis `git push origin v<version>`. La CI construit les deux APK et publie la release, que l'app propose ensuite comme mise à jour.
3. Dans l'onglet Actions, lancer « Update check » : sur un émulateur, la version d'avant trouve la nouvelle et l'installe vraiment.
4. Augmenter `indexnotes.version` pour la suite.

Chaque push sur `main` met aussi à jour `indexnotes-latest`, une version d'essai que l'app ne propose jamais.

## Licence

© 2026 Thomas Zimmer. IndexNotes est un logiciel libre : il peut être redistribué et modifié selon les termes de la licence publique générale GNU, version 3 ([LICENSE](LICENSE)). Il est fourni sans aucune garantie.
