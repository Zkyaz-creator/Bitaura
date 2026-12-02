package com.music.bitchord.ui.poster

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.replay.Fonts
import com.music.bitchord.ui.replay.drawArtwork
import com.music.bitchord.ui.replay.drawBackdrop
import com.music.bitchord.ui.replay.drawLogo
import com.music.bitchord.ui.replay.ellipsised
import com.music.bitchord.ui.replay.loadBitmap
import com.music.bitchord.ui.replay.paletteOf
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A photo with up to [MAX_POSTER_SONGS] songs laid over it, drawn to a bitmap.
 *
 * Drawn on a software `android.graphics.Canvas` for the same reasons
 * [com.music.bitchord.ui.replay.ReplayPoster] and the lyrics card are: it comes
 * out identically on every device from API 26 up, and the sleeve, the fonts,
 * the backdrop and the mark are the ones those two already use, imported rather
 * than copied so the three cannot drift apart.
 *
 * Everything is laid out in a fixed 1080-wide space and scaled onto the bitmap,
 * so the editor's preview (a fraction of the size) is the same composition as
 * the saved file, not a second layout that merely looks like it.
 */
internal const val MAX_POSTER_SONGS = 5

/** The three frames a poster can be cut to; every one is 1080 wide. */
internal enum class PosterRatio(val width: Int, val height: Int) {
    STORY(1080, 1920),
    SQUARE(1080, 1080),
    PORTRAIT(1080, 1350),
}

internal enum class PosterCardStyle { GLASS, SOLID, MINIMAL }

/** Whether the photo covers the frame (cropped) or sits whole inside it. */
internal enum class PhotoFit { FILL, CONTAIN }

internal data class PosterOptions(
    val ratio: PosterRatio = PosterRatio.STORY,
    val cardStyle: PosterCardStyle = PosterCardStyle.GLASS,
    /** Decides where each card sits and how it leans; a new value is a new design. */
    val seed: Int = 0,
    /** 0..1 black laid over the backdrop. */
    val dim: Float = 0.17f,
    /** 0..1, how far the backdrop is softened. */
    val blur: Float = 0f,
    /** 0..1, the halo behind each card, in its own sleeve's colour. */
    val glow: Float = 0.35f,
    /** 1 is the photo exactly fitting [photoFit]; above it zooms in. */
    val photoZoom: Float = 1f,
    /** -1..1, a fraction of half the frame. */
    val photoShiftX: Float = 0f,
    val photoShiftY: Float = 0f,
    val photoFit: PhotoFit = PhotoFit.FILL,
    val photoQuarterTurns: Int = 0,
    val showLogo: Boolean = true,
)

/** The sleeves for [songs], in order; a null is a song with none, drawn as a lettered tile. */
internal suspend fun loadPosterArt(context: Context, songs: List<Song>): List<Bitmap?> =
    withContext(Dispatchers.IO) {
        songs.map { song -> song.thumbnailUrl?.let { loadBitmap(context, it) } }
    }

/**
 * A photo from the system picker, shrunk to something a canvas can hold.
 *
 * From API 28 the platform decoder applies the photo's own orientation, which
 * is what makes a portrait shot come out upright; below that it is read as
 * stored and the editor's Rotate button is the fix.
 */
internal suspend fun decodePosterPhoto(context: Context, uri: Uri): Bitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    var sample = 1
                    val longest = max(info.size.width, info.size.height)
                    while (longest / sample > MAX_PHOTO_SIDE) sample *= 2
                    if (sample > 1) decoder.setTargetSampleSize(sample)
                }
            } else {
                val resolver = context.contentResolver
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_PHOTO_SIDE) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            }
        }.getOrNull()
    }

/**
 * Draws the poster. [scale] shrinks the whole picture for a preview; 1 is the
 * file that gets saved. Call from a background dispatcher: it allocates and
 * blurs full bitmaps.
 */
internal fun renderSongPoster(
    context: Context,
    songs: List<Song>,
    art: List<Bitmap?>,
    photo: Bitmap?,
    options: PosterOptions,
    scale: Float = 1f,
): Bitmap {
    val width = options.ratio.width.toFloat()
    val height = options.ratio.height.toFloat()
    val out = Bitmap.createBitmap(
        (width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888,
    )
    val canvas = Canvas(out)
    canvas.scale(scale, scale)

    drawBackground(canvas, out, scale, art.firstOrNull(), photo, options, width, height)
    drawCards(canvas, context, songs, art, options, width, height)
    if (options.showLogo) drawLogo(canvas, context, right = width - EDGE, baseline = EDGE + 44f)
    return out
}

// ── Backdrop ────────────────────────────────────────────────────────────────

private fun drawBackground(
    canvas: Canvas,
    target: Bitmap,
    scale: Float,
    lead: Bitmap?,
    photo: Bitmap?,
    options: PosterOptions,
    width: Float,
    height: Float,
) {
    // The app's own backdrop first: it is the whole background with no photo,
    // and the bars around a photo that is set to fit rather than fill.
    drawBackdrop(canvas, lead, hue = 0f, height = height)

    if (photo != null) {
        val turned = options.photoQuarterTurns % 2 != 0
        val sourceW = if (turned) photo.height.toFloat() else photo.width.toFloat()
        val sourceH = if (turned) photo.width.toFloat() else photo.height.toFloat()
        val base = when (options.photoFit) {
            PhotoFit.FILL -> max(width / sourceW, height / sourceH)
            PhotoFit.CONTAIN -> min(width / sourceW, height / sourceH)
        }
        val s = base * options.photoZoom
        val centreX = width / 2f + options.photoShiftX * (width / 2f)
        val centreY = height / 2f + options.photoShiftY * (height / 2f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.save()
        canvas.translate(centreX, centreY)
        canvas.rotate(90f * (options.photoQuarterTurns % 4))
        canvas.scale(s, s)
        canvas.drawBitmap(photo, -photo.width / 2f, -photo.height / 2f, paint)
        canvas.restore()
    }

    // Softened as a picture, not per layer: the photo and the backdrop blur
    // together, so a fitted photo's edges melt into the bars beside it.
    if (options.blur > 0.01f) soften(target, options.blur, scale)

    if (options.dim > 0f) {
        canvas.drawColor(Color.argb((options.dim.coerceIn(0f, 1f) * 255f).roundToInt(), 0, 0, 0))
    }
}

/**
 * A cheap blur that behaves the same on every API level: the picture is drawn
 * small and then back up with filtering on, which averages it. [amount] 1 is a
 * heavy blur. [scale] keeps a preview looking as soft as the file it stands for.
 */
private fun soften(bitmap: Bitmap, amount: Float, scale: Float) {
    val divisor = (1f + amount.coerceIn(0f, 1f) * 28f * scale.coerceAtLeast(0.25f)).coerceAtLeast(1f)
    val smallW = max(1, (bitmap.width / divisor).roundToInt())
    val smallH = max(1, (bitmap.height / divisor).roundToInt())
    val small = Bitmap.createScaledBitmap(bitmap, smallW, smallH, true)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(small, null, RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()), paint)
    small.recycle()
}

// ── Cards ───────────────────────────────────────────────────────────────────

private fun drawCards(
    canvas: Canvas,
    context: Context,
    songs: List<Song>,
    art: List<Bitmap?>,
    options: PosterOptions,
    width: Float,
    height: Float,
) {
    val picked = songs.take(MAX_POSTER_SONGS)
    if (picked.isEmpty()) return
    val type = Fonts(context)
    val random = Random(options.seed)

    val count = picked.size
    val gap = 30f
    val verticalMargin = height * 0.10f
    // Fewer songs get taller cards, so one song is a poster and not a strip.
    val wanted = CARD_H_MAX + (MAX_POSTER_SONGS - count) * 36f
    val cardH = min(wanted, (height - 2f * verticalMargin - gap * (count - 1)) / count)
    val cardW = min(width - 2f * EDGE, cardH * 3.1f)
    val stack = cardH * count + gap * (count - 1)
    var top = (height - stack) / 2f

    // Where on the line each card sits: left, middle or right, never the same
    // twice running, so the stack zigzags instead of forming a column.
    var previous = -1
    picked.forEachIndexed { index, song ->
        var slot = random.nextInt(3)
        if (slot == previous) slot = (slot + 1 + random.nextInt(2)) % 3
        previous = slot
        val room = width - 2f * EDGE - cardW
        val x = EDGE + room * (slot / 2f)
        val lean = (random.nextFloat() - 0.5f) * 8f
        val progress = 0.2f + random.nextFloat() * 0.6f
        drawCard(canvas, type, song, art.getOrNull(index), options, x, top, cardW, cardH, lean, progress)
        top += cardH + gap
    }
}

private fun drawCard(
    canvas: Canvas,
    type: Fonts,
    song: Song,
    art: Bitmap?,
    options: PosterOptions,
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    lean: Float,
    progress: Float,
) {
    val rect = RectF(x, y, x + w, y + h)
    val radius = h * 0.17f
    val pad = h * 0.13f
    val artSize = h - 2f * pad

    canvas.save()
    canvas.rotate(lean, rect.centerX(), rect.centerY())

    if (options.cardStyle != PosterCardStyle.MINIMAL) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when (options.cardStyle) {
                PosterCardStyle.SOLID -> 0xF21C1C21.toInt()
                else -> 0x55FFFFFF
            }
            if (options.glow > 0.01f) {
                val halo = paletteOf(art).firstOrNull() ?: Color.WHITE
                val alpha = (options.glow.coerceIn(0f, 1f) * 235f).roundToInt()
                setShadowLayer(
                    18f + options.glow * 70f, 0f, 0f,
                    Color.argb(alpha, Color.red(halo), Color.green(halo), Color.blue(halo)),
                )
            }
        }
        canvas.drawRoundRect(rect, radius, radius, fill)
        if (options.cardStyle == PosterCardStyle.GLASS) {
            val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = 0x66FFFFFF
            }
            canvas.drawRoundRect(rect, radius, radius, edge)
        }
    }

    drawArtwork(canvas, art, song.title, x + pad, y + pad, artSize, circular = false)

    val textX = x + pad + artSize + pad * 1.1f
    val textW = rect.right - pad - textX
    val title = type.heading(h * 0.15f, Color.WHITE)
    val artist = type.body(h * 0.115f, 0xCCFFFFFF.toInt())
    if (options.cardStyle == PosterCardStyle.MINIMAL) {
        // Nothing behind the words, so they carry their own shadow.
        title.setShadowLayer(10f, 0f, 2f, 0xAA000000.toInt())
        artist.setShadowLayer(10f, 0f, 2f, 0xAA000000.toInt())
    }
    canvas.drawText(ellipsised(song.title, title, textW), textX, y + pad + artSize * 0.40f, title)
    canvas.drawText(ellipsised(song.artist, artist, textW), textX, y + pad + artSize * 0.40f + h * 0.17f, artist)

    // A thin progress line along the foot of the text column, as a player draws one.
    val barH = 7f
    val barTop = y + h - pad - barH
    val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF }
    val done = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    canvas.drawRoundRect(RectF(textX, barTop, textX + textW, barTop + barH), barH / 2f, barH / 2f, track)
    canvas.drawRoundRect(
        RectF(textX, barTop, textX + textW * progress, barTop + barH),
        barH / 2f, barH / 2f, done,
    )

    canvas.restore()
}

private const val EDGE = 72f
private const val CARD_H_MAX = 250f
private const val MAX_PHOTO_SIDE = 2400
