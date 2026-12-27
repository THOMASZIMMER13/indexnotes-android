package fr.tzimmer.indexnotes.ui.common

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** A button of a list read with what it acts on ("Ouvrir, contrat.pdf"), so that two never sound the same. */
fun Modifier.named(
  action: String,
  target: String,
) = semantics { contentDescription = "$action, $target" }
