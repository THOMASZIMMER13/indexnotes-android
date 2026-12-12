package fr.tzimmer.indexnotes.ui.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import fr.tzimmer.indexnotes.R
import fr.tzimmer.indexnotes.data.repository.NotesRepository
import fr.tzimmer.indexnotes.domain.Note
import fr.tzimmer.indexnotes.domain.displayTitle
import fr.tzimmer.indexnotes.ui.navigation.LaunchAction
import kotlinx.coroutines.flow.first

/** L'accès au dépôt depuis le widget, qui n'est pas créé par Hilt. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
  fun repository(): NotesRepository
}

/**
 * Le widget d'écran d'accueil : « Nouvelle note » en haut, puis les notes épinglées (les plus
 * récemment modifiées d'abord). Chaque élément est une cible d'au moins 48 dp, lue par TalkBack
 * avec un libellé complet (« Nouvelle note », « Note épinglée : Courses »).
 */
class NotesWidget : GlanceAppWidget() {
  override suspend fun provideGlance(
    context: Context,
    id: GlanceId,
  ) {
    val repository = EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java).repository()
    val pinned =
      repository.notes
        .first()
        .filter { it.pinned }
        .sortedByDescending { it.updatedAt }
        .take(MAX_NOTES)

    provideContent {
      GlanceTheme {
        WidgetContent(context, pinned)
      }
    }
  }

  @Composable
  private fun WidgetContent(
    context: Context,
    pinned: List<Note>,
  ) {
    val newNote = context.getString(R.string.action_new_note)
    val untitled = context.getString(R.string.untitled_note)

    Column(
      modifier =
        GlanceModifier
          .fillMaxSize()
          .background(GlanceTheme.colors.background)
          .cornerRadius(16.dp)
          .padding(8.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          GlanceModifier
            .fillMaxWidth()
            .height(TARGET_HEIGHT.dp)
            .background(GlanceTheme.colors.primary)
            .cornerRadius(12.dp)
            .padding(horizontal = 16.dp)
            .clickable(actionStartActivity(LaunchAction.newNoteIntent(context)))
            .semantics { contentDescription = newNote },
      ) {
        Text(
          text = "+  $newNote",
          style = TextStyle(color = GlanceTheme.colors.onPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold),
        )
      }

      Spacer(GlanceModifier.height(8.dp))

      if (pinned.isEmpty()) {
        Text(
          text = context.getString(R.string.widget_no_pinned),
          style = TextStyle(color = GlanceTheme.colors.onBackground, fontSize = 15.sp),
          modifier = GlanceModifier.padding(8.dp),
        )
      } else {
        LazyColumn {
          items(pinned, itemId = { it.id.hashCode().toLong() }) { note ->
            val title = displayTitle(note, untitled)
            val label = context.getString(R.string.widget_pinned_note, title)
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier =
                GlanceModifier
                  .fillMaxWidth()
                  .height(TARGET_HEIGHT.dp)
                  .padding(horizontal = 12.dp)
                  .clickable(actionStartActivity(LaunchAction.openNoteIntent(context, note.id)))
                  .semantics { contentDescription = label },
            ) {
              Text(
                text = title,
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onBackground, fontSize = 17.sp),
              )
            }
          }
        }
      }
    }
  }

  private companion object {
    // au-delà des 48 dp minimum : plus confortable au doigt
    const val TARGET_HEIGHT = 56
    const val MAX_NOTES = 20
  }
}

/** Le récepteur Android du widget. */
class NotesWidgetReceiver : GlanceAppWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = NotesWidget()
}
