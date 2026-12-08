package com.dn0ne.player.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartService
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.dn0ne.player.MainActivity
import com.dn0ne.player.PlaybackService
import com.dn0ne.player.R

class PlayerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PlayerWidget()
}

class PlayerWidget : GlanceAppWidget() {
    override val stateDefinition: GlanceStateDefinition<*> = PlayerWidgetStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            GlanceTheme {
                PlayerWidgetContent()
            }
        }
    }
}

@Composable
private fun PlayerWidgetContent() {
    val context = LocalContext.current
    val state = currentState<Preferences>()

    val title = state[PlayerWidgetKeys.title]
    val artist = state[PlayerWidgetKeys.artist]
    val artworkVersion = state[PlayerWidgetKeys.artworkVersion] ?: 0
    val isPlaying = state[PlayerWidgetKeys.isPlaying] ?: false
    val hasQueue = state[PlayerWidgetKeys.hasQueue] ?: false

    val artwork = remember(artworkVersion) {
        if (artworkVersion != 0) {
            BitmapFactory.decodeFile(artworkFile(context).path)
        } else null
    }

    val openApp = actionStartActivity<MainActivity>()

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(24.dp)
            .padding(12.dp)
    ) {
        Image(
            provider = artwork?.let { ImageProvider(it) }
                ?: ImageProvider(R.drawable.ic_widget_music_note),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            colorFilter = if (artwork == null) {
                ColorFilter.tint(GlanceTheme.colors.onSecondaryContainer)
            } else null,
            modifier = GlanceModifier
                .size(56.dp)
                .cornerRadius(16.dp)
                .background(GlanceTheme.colors.secondaryContainer)
                .clickable(openApp)
        )

        Spacer(modifier = GlanceModifier.width(12.dp))

        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(openApp)
        ) {
            Text(
                text = title ?: context.getString(
                    if (hasQueue) R.string.unknown_title else R.string.app_name
                ),
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            Text(
                text = artist ?: context.getString(
                    if (hasQueue) R.string.unknown_artist else R.string.widget_nothing_playing
                ),
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 13.sp
                )
            )
        }

        Spacer(modifier = GlanceModifier.width(4.dp))

        ControlButton(
            icon = R.drawable.ic_widget_skip_previous,
            contentDescription = context.getString(R.string.widget_previous),
            onClick = mediaButtonAction(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        )
        ControlButton(
            icon = if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
            contentDescription = context.getString(
                if (isPlaying) R.string.widget_pause else R.string.widget_play
            ),
            onClick = if (hasQueue) {
                // Starting playback has to promote the service to the foreground,
                // the same way media notification buttons do
                mediaButtonAction(
                    context,
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    isForegroundService = !isPlaying
                )
            } else openApp,
            isPrimary = true
        )
        ControlButton(
            icon = R.drawable.ic_widget_skip_next,
            contentDescription = context.getString(R.string.widget_next),
            onClick = mediaButtonAction(context, KeyEvent.KEYCODE_MEDIA_NEXT)
        )
    }
}

@Composable
private fun ControlButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: Action,
    isPrimary: Boolean = false
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = GlanceModifier
            .size(44.dp)
            .cornerRadius(22.dp)
            .let {
                if (isPrimary) it.background(GlanceTheme.colors.primary) else it
            }
            .clickable(onClick)
    ) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = contentDescription,
            colorFilter = ColorFilter.tint(
                if (isPrimary) GlanceTheme.colors.onPrimary else GlanceTheme.colors.onSurface
            ),
            modifier = GlanceModifier.size(24.dp)
        )
    }
}

/**
 * Sends a media button event straight to [PlaybackService], which forwards it to its media session.
 */
private fun mediaButtonAction(
    context: Context,
    keyCode: Int,
    isForegroundService: Boolean = false
): Action {
    val intent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
        component = ComponentName(context, PlaybackService::class.java)
        putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
    }
    return actionStartService(intent, isForegroundService)
}
