package com.music.bitchord.ui.poster

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.replay.cacheForSharing
import com.music.bitchord.ui.replay.saveToGallery
import com.music.bitchord.ui.replay.sendIntent
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Make a poster from up to five songs, in two steps: pick the songs, then
 * dress the picture (photo, cards, backdrop) and save or share it.
 *
 * It is plain content for a `ModalBottomSheet` the host provides, the same way
 * [com.music.bitchord.ui.replay.ReplayShareSheet] is. [candidates] is whatever
 * list the menu was opened from; [initial] is the song it was opened on, which
 * starts out picked and first.
 */
@Composable
fun SongPosterSheet(
    candidates: List<Song>,
    initial: Song,
    onDismiss: () -> Unit,
) {
    val all = remember(candidates, initial) {
        (listOf(initial) + candidates).distinctBy { it.videoId }
    }
    val picked = remember(initial) { mutableStateListOf(initial.videoId) }
    var editing by remember(initial) { mutableStateOf(false) }

    if (!editing) {
        PickStep(all = all, picked = picked, onContinue = { editing = true })
    } else {
        val songs = picked.mapNotNull { id -> all.firstOrNull { it.videoId == id } }
        EditStep(songs = songs, onBack = { editing = false })
    }
}

// ── Step 1: the songs ───────────────────────────────────────────────────────

@Composable
private fun PickStep(
    all: List<Song>,
    picked: SnapshotStateList<String>,
    onContinue: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.poster_pick_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.poster_picked_count, picked.size, MAX_POSTER_SONGS),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = {
                picked.clear()
                all.take(MAX_POSTER_SONGS).forEach { picked.add(it.videoId) }
            }) { Text(stringResource(R.string.poster_pick_first)) }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
            items(all, key = { it.videoId }) { song ->
                val checked = song.videoId in picked
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (checked) picked.remove(song.videoId)
                            else if (picked.size < MAX_POSTER_SONGS) picked.add(song.videoId)
                        }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AsyncImage(
                        model = song.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(46.dp).clip(RoundedCornerShape(8.dp)),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            song.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Checkbox(checked = checked, onCheckedChange = null)
                }
            }
        }
        Button(
            onClick = onContinue,
            enabled = picked.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(20.dp),
        ) { Text(stringResource(R.string.poster_continue)) }
    }
}

// ── Step 2: the picture ─────────────────────────────────────────────────────

private enum class EditTab { PHOTO, CARDS, BACKDROP }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditStep(songs: List<Song>, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var options by remember { mutableStateOf(PosterOptions()) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var art by remember { mutableStateOf<List<Bitmap?>>(emptyList()) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(EditTab.PHOTO) }

    LaunchedEffect(songs) { art = loadPosterArt(context, songs) }

    // Redrawn on every change; a slider being dragged cancels the draw before
    // it, and the short wait keeps a drag from queueing a render per pixel.
    LaunchedEffect(songs, art, photo, options) {
        delay(30)
        failed = false
        try {
            preview = withContext(Dispatchers.Default) {
                renderSongPoster(context, songs, art, photo, options, PREVIEW_SCALE)
            }
            saved = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed = true
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            decodePosterPhoto(context, uri)?.let { decoded ->
                photo = decoded
                options = options.copy(
                    photoZoom = 1f,
                    photoShiftX = 0f,
                    photoShiftY = 0f,
                    photoQuarterTurns = 0,
                )
            }
        }
    }
    fun pickPhoto() =
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    suspend fun fullSize(): Bitmap = withContext(Dispatchers.Default) {
        renderSongPoster(context, songs, art, photo, options, 1f)
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(SfIcons.ArrowBack, contentDescription = stringResource(R.string.back))
            }
            Text(
                stringResource(R.string.poster_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val uri = cacheForSharing(context, fullSize(), "poster.png")
                        busy = false
                        if (uri != null) {
                            context.startActivity(Intent.createChooser(sendIntent(uri), null))
                        }
                    }
                },
            ) { Text(stringResource(R.string.share)) }
            Button(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        saved = saveToGallery(
                            context,
                            fullSize(),
                            System.currentTimeMillis().toString(),
                            prefix = "bitchord-poster",
                        )
                        busy = false
                    }
                },
            ) { Text(stringResource(if (saved) R.string.poster_saved else R.string.poster_save)) }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height((LocalConfiguration.current.screenHeightDp * 0.38f).dp),
            contentAlignment = Alignment.Center,
        ) {
            val shown = preview
            when {
                failed -> Text(stringResource(R.string.poster_render_failed))
                shown == null -> CircularProgressIndicator()
                else -> Image(
                    bitmap = shown.asImageBitmap(),
                    contentDescription = stringResource(R.string.poster_title),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().height((LocalConfiguration.current.screenHeightDp * 0.38f).dp),
                )
            }
        }

        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PosterRatio.entries.forEach { ratio ->
                FilterChip(
                    selected = options.ratio == ratio,
                    onClick = { options = options.copy(ratio = ratio) },
                    label = {
                        Text(
                            stringResource(
                                when (ratio) {
                                    PosterRatio.STORY -> R.string.poster_ratio_story
                                    PosterRatio.SQUARE -> R.string.poster_ratio_square
                                    PosterRatio.PORTRAIT -> R.string.poster_ratio_portrait
                                },
                            ),
                        )
                    },
                )
            }
            AssistChip(
                onClick = { options = options.copy(seed = Random.nextInt()) },
                label = { Text(stringResource(R.string.poster_shuffle)) },
            )
        }

        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EditTab.entries.forEach { entry ->
                FilterChip(
                    selected = tab == entry,
                    onClick = { tab = entry },
                    label = {
                        Text(
                            stringResource(
                                when (entry) {
                                    EditTab.PHOTO -> R.string.poster_tab_photo
                                    EditTab.CARDS -> R.string.poster_tab_cards
                                    EditTab.BACKDROP -> R.string.poster_tab_backdrop
                                },
                            ),
                        )
                    },
                )
            }
        }

        when (tab) {
            EditTab.PHOTO -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = ::pickPhoto) {
                        Text(stringResource(if (photo == null) R.string.poster_pick_photo else R.string.poster_change_photo))
                    }
                    if (photo != null) {
                        OutlinedButton(onClick = { photo = null }) {
                            Text(stringResource(R.string.poster_remove_photo))
                        }
                    }
                }
                if (photo != null) {
                    LabeledSlider(
                        label = stringResource(R.string.poster_size),
                        value = options.photoZoom,
                        range = 0.5f..3f,
                        shown = "${(options.photoZoom * 100).toInt()}%",
                    ) { options = options.copy(photoZoom = it) }
                    LabeledSlider(
                        label = stringResource(R.string.poster_shift_x),
                        value = options.photoShiftX,
                        range = -1f..1f,
                        shown = "${(options.photoShiftX * 100).toInt()}%",
                    ) { options = options.copy(photoShiftX = it) }
                    LabeledSlider(
                        label = stringResource(R.string.poster_shift_y),
                        value = options.photoShiftY,
                        range = -1f..1f,
                        shown = "${(options.photoShiftY * 100).toInt()}%",
                    ) { options = options.copy(photoShiftY = it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = options.photoFit == PhotoFit.FILL,
                            onClick = { options = options.copy(photoFit = PhotoFit.FILL) },
                            label = { Text(stringResource(R.string.poster_fill)) },
                        )
                        FilterChip(
                            selected = options.photoFit == PhotoFit.CONTAIN,
                            onClick = { options = options.copy(photoFit = PhotoFit.CONTAIN) },
                            label = { Text(stringResource(R.string.poster_fit)) },
                        )
                        AssistChip(
                            onClick = {
                                options = options.copy(photoQuarterTurns = (options.photoQuarterTurns + 1) % 4)
                            },
                            label = { Text(stringResource(R.string.poster_rotate)) },
                        )
                    }
                }
            }

            EditTab.CARDS -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PosterCardStyle.entries.forEach { style ->
                        FilterChip(
                            selected = options.cardStyle == style,
                            onClick = { options = options.copy(cardStyle = style) },
                            label = {
                                Text(
                                    stringResource(
                                        when (style) {
                                            PosterCardStyle.GLASS -> R.string.poster_style_glass
                                            PosterCardStyle.SOLID -> R.string.poster_style_solid
                                            PosterCardStyle.MINIMAL -> R.string.poster_style_minimal
                                        },
                                    ),
                                )
                            },
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.poster_logo))
                    Switch(
                        checked = options.showLogo,
                        onCheckedChange = { options = options.copy(showLogo = it) },
                    )
                }
            }

            EditTab.BACKDROP -> {
                LabeledSlider(
                    label = stringResource(R.string.poster_dim),
                    value = options.dim,
                    range = 0f..0.85f,
                    shown = "${(options.dim * 100).toInt()}%",
                ) { options = options.copy(dim = it) }
                LabeledSlider(
                    label = stringResource(R.string.poster_blur),
                    value = options.blur,
                    range = 0f..1f,
                    shown = "${(options.blur * 100).toInt()}%",
                ) { options = options.copy(blur = it) }
                LabeledSlider(
                    label = stringResource(R.string.poster_glow),
                    value = options.glow,
                    range = 0f..1f,
                    shown = "${(options.glow * 100).toInt()}%",
                ) { options = options.copy(glow = it) }
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    shown: String,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                shown,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}

/** The editor draws at 40% size: enough to judge a layout, quick enough to follow a slider. */
private const val PREVIEW_SCALE = 0.4f
