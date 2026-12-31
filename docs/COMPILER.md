# Compiler et publier IndexNotes

Pour les développeurs. Présentation de l'app : [README](../README.md).

## Compiler

Il faut le JDK 25 et le SDK Android 37.1, comme sur la CI.

```bash
./gradlew assembleGoogleDebug          # ou assembleLibreDebug
./gradlew testGoogleDebugUnitTest      # tests unitaires
./gradlew connectedGoogleDebugAndroidTest   # tests sur un émulateur
```

Whisper (whisper.cpp, en C++) n'est compilé qu'avec `-Pwhisper`, qui demande le NDK et CMake :

```bash
./gradlew assembleGoogleDebug -Pwhisper
tools/whisper-check/run.sh             # une vraie transcription sur l'ordinateur
```

Sans clé de signature, une version release est signée avec la clé de développement.

## Architecture

Kotlin, Jetpack Compose (Material 3), MVVM, Hilt et Room. La base du téléphone fait foi ; le serveur n'en est qu'une copie synchronisée.

- `domain/` : les règles, en Kotlin pur, testées sans téléphone.
- `data/` : base, synchronisation, chiffrement, sauvegardes, transcription.
- `ui/` : les écrans.
- `app/src/google` : tout ce qui dépend de Google, et les mises à jour. Son remplaçant est dans `app/src/libre`.

## Tests

- À chaque push, la CI vérifie le format du code, les tests unitaires et Android Lint, puis lance sur émulateur les écrans avec les contrôles d'accessibilité de Google.
- La CI refuse une version libre qui contiendrait les services Google.
- Les tests de synchronisation font vivre plusieurs téléphones simulés autour d'un faux Google Drive et d'un faux serveur WebDAV : coupures, suppressions croisées, actions au hasard.

Ces essais ne remplacent pas une vérification avec TalkBack.

## Publier une version

1. Écrire la partie `## <version>` de [NOUVEAUTES.md](../NOUVEAUTES.md). La version est celle de `gradle.properties` (`indexnotes.version`).
2. Une fois `main` vérifié par la CI : `git tag v<version>`, puis `git push origin v<version>`. La CI publie les deux APK et `update.json`, que l'app lit pour proposer la mise à jour.
3. Dans l'onglet Actions, lancer « Update check » : sur un émulateur, la version d'avant trouve la nouvelle et l'installe vraiment.
4. Augmenter `indexnotes.version` pour la suite.

Chaque push sur `main` met aussi à jour `indexnotes-latest`, une version d'essai que l'app ne propose jamais.

Les secrets de la CI : `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` et `RELEASE_KEY_PASSWORD`.
