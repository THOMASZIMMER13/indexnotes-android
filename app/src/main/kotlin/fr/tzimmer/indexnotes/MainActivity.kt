package fr.tzimmer.indexnotes

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import fr.tzimmer.indexnotes.ui.navigation.AppNavHost
import fr.tzimmer.indexnotes.ui.theme.IndexNotesTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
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
