# Règles R8 d'IndexNotes.
#
# Room, Hilt, Moshi (adaptateurs générés par @JsonClass), les services Google Play, Compose et la
# biométrie apportent leurs propres règles. Rien d'autre n'est lu par réflexion : ce fichier reste
# volontairement presque vide. Les numéros de ligne sont gardés pour lire une trace de plantage.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Bouncy Castle (Argon2id): JDK classes absent on Android, never reached by the app
-dontwarn javax.naming.**

# Whisper: the native functions are found by their class and method names
-keep class fr.tzimmer.indexnotes.data.whisper.WhisperNative { native <methods>; }
