package fr.tzimmer.indexnotes.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.domain.Period
import fr.tzimmer.indexnotes.domain.SearchFilters
import fr.tzimmer.indexnotes.domain.TagCount

/** "3 notes trouvées" or "Aucune note trouvée". */
@Composable
fun resultCountText(count: Int): String =
  if (count == 0) stringResource(R.string.search_none) else pluralStringResource(R.plurals.search_results, count, count)

private fun Period.labelRes(): Int =
  when (this) {
    Period.ALL -> R.string.period_all
    Period.TODAY -> R.string.period_today
    Period.WEEK -> R.string.period_week
    Period.MONTH -> R.string.period_month
  }

/**
 * "Filtres de recherche": scope (inside a folder), pinned notes only, period and tag. Each
 * change applies at once; the number of notes found, at the top, is read by TalkBack each time.
 */
@Composable
fun SearchFiltersDialog(
  filters: SearchFilters,
  inFolder: Boolean,
  tags: List<TagCount>,
  resultCount: Int,
  onChange: (SearchFilters) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.search_filters)) },
    text = {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(
          resultCountText(resultCount),
          style = MaterialTheme.typography.titleSmall,
          modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )

        if (inFolder) {
          Header(stringResource(R.string.filter_scope))
          Column(modifier = Modifier.selectableGroup()) {
            Choice(stringResource(R.string.filter_scope_folder), filters.withSubfolders.not()) {
              onChange(filters.copy(withSubfolders = false))
            }
            Choice(stringResource(R.string.filter_scope_subfolders), filters.withSubfolders) {
              onChange(filters.copy(withSubfolders = true))
            }
          }
        }

        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .padding(top = 8.dp)
              .toggleable(value = filters.pinnedOnly, role = Role.Switch) { onChange(filters.copy(pinnedOnly = it)) },
        ) {
          Text(stringResource(R.string.filter_pinned), modifier = Modifier.weight(1f))
          Switch(checked = filters.pinnedOnly, onCheckedChange = null)
        }

        Header(stringResource(R.string.filter_period))
        Column(modifier = Modifier.selectableGroup()) {
          Period.entries.forEach { period ->
            Choice(stringResource(period.labelRes()), filters.period == period) { onChange(filters.copy(period = period)) }
          }
        }

        Header(stringResource(R.string.filter_tag))
        if (tags.isEmpty()) {
          Text(stringResource(R.string.tags_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
          Column(modifier = Modifier.selectableGroup()) {
            Choice(stringResource(R.string.filter_tag_all), filters.tag == null) { onChange(filters.copy(tag = null)) }
            tags.forEach { tag ->
              val count = pluralStringResource(R.plurals.note_count, tag.count, tag.count)
              Choice(stringResource(R.string.tag_label, tag.name, count), filters.tag == tag.name) {
                onChange(filters.copy(tag = tag.name))
              }
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    dismissButton = {
      TextButton(
        enabled = filters != SearchFilters(),
        onClick = { onChange(SearchFilters()) },
      ) { Text(stringResource(R.string.filters_reset)) }
    },
  )
}

@Composable
private fun Header(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
  )
}

@Composable
private fun Choice(
  label: String,
  selected: Boolean,
  onSelect: () -> Unit,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
  ) {
    RadioButton(selected = selected, onClick = null)
    Text(label, modifier = Modifier.padding(start = 12.dp))
  }
}
