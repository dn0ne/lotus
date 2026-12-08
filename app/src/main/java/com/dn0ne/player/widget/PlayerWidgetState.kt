package com.dn0ne.player.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.glance.appwidget.updateAll
import androidx.glance.state.GlanceStateDefinition
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import java.io.File

private const val DATA_STORE_NAME = "player-widget-state"
private const val ARTWORK_FILE_NAME = "player-widget-artwork.png"
private const val ARTWORK_MAX_SIZE = 300
private const val UPDATE_DEBOUNCE_MS = 150L

private val Context.playerWidgetDataStore by preferencesDataStore(name = DATA_STORE_NAME)

/**
 * Every widget instance shows the same player, so all of them share a single data store.
 */
object PlayerWidgetStateDefinition : GlanceStateDefinition<Preferences> {
    override suspend fun getDataStore(context: Context, fileKey: String): DataStore<Preferences> =
        context.playerWidgetDataStore

    override fun getLocation(context: Context, fileKey: String): File =
        context.preferencesDataStoreFile(DATA_STORE_NAME)
}

object PlayerWidgetKeys {
    val title = stringPreferencesKey("title")
    val artist = stringPreferencesKey("artist")
    val artworkVersion = intPreferencesKey("artwork-version")
    val isPlaying = booleanPreferencesKey("is-playing")
    val hasQueue = booleanPreferencesKey("has-queue")
}

fun artworkFile(context: Context): File = File(context.noBackupFilesDir, ARTWORK_FILE_NAME)

private class TrackMetadata(
    val title: String?,
    val artist: String?,
    val artworkData: ByteArray?
)

private class WidgetUpdate(
    /** null means "keep what the widget already shows" */
    val metadata: TrackMetadata?,
    val isPlaying: Boolean,
    val hasQueue: Boolean
)

/**
 * Listens to the service's player and mirrors its state into the widget.
 */
class PlayerWidgetUpdater(
    context: Context,
    private val hasSavedQueue: () -> Boolean
) : Player.Listener {
    private val context = context.applicationContext
    private var lastMetadata: TrackMetadata? = null

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_MEDIA_METADATA_CHANGED,
                Player.EVENT_TIMELINE_CHANGED
            )
        ) {
            update(player)
        }
    }

    fun onPlayerReleased() {
        push(
            WidgetUpdate(
                metadata = lastMetadata,
                isPlaying = false,
                hasQueue = hasSavedQueue()
            )
        )
    }

    private fun update(player: Player) {
        val hasItems = player.mediaItemCount > 0
        val metadata = player.mediaMetadata

        if (!hasItems) {
            lastMetadata = TrackMetadata(null, null, null)
        } else if (metadata.title != null || metadata.artist != null || metadata.artworkData != null) {
            // Metadata is empty until the player has read the file's tags,
            // keep showing the previous track until then
            lastMetadata = TrackMetadata(
                title = metadata.title?.toString(),
                artist = metadata.artist?.toString(),
                artworkData = metadata.artworkData
            )
        }

        push(
            WidgetUpdate(
                metadata = lastMetadata,
                isPlaying = player.isPlaying,
                hasQueue = hasItems || hasSavedQueue()
            )
        )
    }

    @OptIn(FlowPreview::class)
    private fun push(update: WidgetUpdate) {
        if (collectJob == null) {
            collectJob = scope.launch {
                // A track change fires several player events in a row, render only the last state
                updates.filterNotNull()
                    .debounce(UPDATE_DEBOUNCE_MS)
                    .collect { apply(context, it) }
            }
        }
        updates.value = update
    }

    private companion object {
        // Outlives the service, so the final "not playing" update is still written after onDestroy
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val updates = MutableStateFlow<WidgetUpdate?>(null)
        var collectJob: Job? = null
        var lastArtworkHash: Int? = null

        suspend fun apply(context: Context, update: WidgetUpdate) {
            try {
                val artworkVersion = update.metadata?.let { writeArtwork(context, it.artworkData) }

                context.playerWidgetDataStore.edit { prefs ->
                    prefs[PlayerWidgetKeys.isPlaying] = update.isPlaying
                    prefs[PlayerWidgetKeys.hasQueue] = update.hasQueue

                    update.metadata?.let { metadata ->
                        metadata.title?.let { prefs[PlayerWidgetKeys.title] = it }
                            ?: prefs.remove(PlayerWidgetKeys.title)
                        metadata.artist?.let { prefs[PlayerWidgetKeys.artist] = it }
                            ?: prefs.remove(PlayerWidgetKeys.artist)
                    }
                    artworkVersion?.let { prefs[PlayerWidgetKeys.artworkVersion] = it }
                }

                PlayerWidget().updateAll(context)
            } catch (e: Exception) {
                Log.e("PLAYER WIDGET UPDATE", e.message, e)
            }
        }

        /**
         * Stores a downscaled copy of the artwork, since widgets have a tight bitmap memory limit.
         * @return version of the stored artwork, 0 if there is none
         */
        fun writeArtwork(context: Context, artworkData: ByteArray?): Int {
            val hash = artworkData?.contentHashCode() ?: 0
            if (hash == lastArtworkHash) return hash
            lastArtworkHash = hash

            val file = artworkFile(context)
            if (artworkData == null) {
                file.delete()
                return 0
            }

            val bitmap = decodeScaled(artworkData) ?: run {
                file.delete()
                return 0
            }

            val tempFile = File(file.parentFile, "${file.name}.tmp")
            tempFile.outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
            tempFile.renameTo(file)

            return hash
        }

        fun decodeScaled(data: ByteArray): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= ARTWORK_MAX_SIZE) {
                sampleSize *= 2
            }

            val bitmap = BitmapFactory.decodeByteArray(
                data,
                0,
                data.size,
                BitmapFactory.Options().apply { inSampleSize = sampleSize }
            ) ?: return null

            val scale = ARTWORK_MAX_SIZE.toFloat() / maxOf(bitmap.width, bitmap.height)
            if (scale >= 1f) return bitmap

            return Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            ).also { if (it !== bitmap) bitmap.recycle() }
        }
    }
}
