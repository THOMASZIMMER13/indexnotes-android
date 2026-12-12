package fr.tzimmer.indexnotes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Couleurs à fort contraste (texte au moins 7:1 sur le fond), pour une lecture confortable
// même avec une basse vision ; l'app ne dépend jamais de la couleur seule pour informer.
private val Light =
  lightColorScheme(
    primary = Color(0xFF1A237E),
    onPrimary = Color.White,
    secondary = Color(0xFF8C5A00),
    onSecondary = Color.White,
    background = Color.White,
    onBackground = Color(0xFF111111),
    surface = Color.White,
    onSurface = Color(0xFF111111),
    onSurfaceVariant = Color(0xFF3A3A3A),
    error = Color(0xFFB00020),
  )

private val Dark =
  darkColorScheme(
    primary = Color(0xFFC5CAE9),
    onPrimary = Color(0xFF0D1240),
    secondary = Color(0xFFFFD54F),
    onSecondary = Color(0xFF2B1D00),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF2F2F2),
    onSurfaceVariant = Color(0xFFD0D0D0),
    error = Color(0xFFFF8A80),
  )

@Composable
fun IndexNotesTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = if (isSystemInDarkTheme()) Dark else Light,
    content = content,
  )
}
