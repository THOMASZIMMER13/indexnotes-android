package fr.tzimmer.indexnotes

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import dagger.hilt.android.AndroidEntryPoint
import fr.tzimmer.indexnotes.ui.navigation.AppNavHost
import fr.tzimmer.indexnotes.ui.theme.IndexNotesTheme

/** L'unique activité. FragmentActivity : la fenêtre d'empreinte (notes verrouillées) en a besoin. */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      IndexNotesTheme {
        AppNavHost()
      }
    }
  }
}
