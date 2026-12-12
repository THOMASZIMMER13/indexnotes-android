package fr.tzimmer.indexnotes

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

/** Le point d'entrée de l'app : Hilt y prépare les dépendances (base, dépôt). */
@HiltAndroidApp
class IndexNotesApp : Application()
