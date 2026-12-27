// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.WorkerThread
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import java.io.File
import java.text.NumberFormat
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Durable
import moe.shiomi.hometint.app.data.PictureIcon
import moe.shiomi.hometint.app.data.PictureImport
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.format.bestEffort

/**
 * Crops a picture to the square an icon is made from. The picture is shown whole with the square on it: drag the
 * square to move it, its corners or sides to size it; pinch (or the mouse wheel) zooms the view for small squares.
 * At first the square holds the whole picture. Below: whether the icon keeps the square's subject alone (its
 * background removed) or all of it filling the icon, and the icon it makes, as it will look. The picture stays in this process ([Crops]);
 * the result comes back the same way. Left for another app, the page keeps the picture in the cache too: the system may
 * end the process meanwhile.
 */
class CropActivity : ComposeActivity() {
    @Composable
    override fun Content() {
        val token = intent.getStringExtra(EXTRA_PICTURE)
        val ctx = LocalContext.current.applicationContext
        var read by remember(token) { mutableStateOf(token?.let(Crops::get)) }
        val picture = read
        if (picture == null) {
            // The process was restarted since the picture was read: from the cache.
            LaunchedEffect(token) {
                val kept = token?.let { withContext(Dispatchers.IO) { Crops.kept(ctx, it) } }
                if (token == null || kept == null) {
                    // (The cache was emptied, or there was no room to keep it: the page can't go on, and says why.)
                    Toast.makeText(ctx, R.string.image_unusable, Toast.LENGTH_LONG).show()
                    finish()
                    return@LaunchedEffect
                }
                Crops.put(kept, token)
                read = kept
            }
            return
        }
        val kind = PictureIcon.Kind.entries.getOrElse(intent.getIntExtra(EXTRA_KIND, 0)) { PictureIcon.Kind.GENERATE }
        val mode = GenMode.entries.getOrElse(intent.getIntExtra(EXTRA_MODE, 0)) { GenMode.AUTO }
        val scale = intent.getFloatExtra(EXTRA_SCALE, 1f)
        val shaped = intent.getBooleanExtra(EXTRA_SHAPED, false)
        val label = stringResource(if (kind == PictureIcon.Kind.COLOR) R.string.preview_drawer else R.string.preview_home)
        CropScreen(
            picture,
            previewLabel = label,
            // (A colour icon is the square itself: it has nothing to place.)
            placeable = kind != PictureIcon.Kind.COLOR,
            preview = { crop, fit, place, size ->
                PictureIcon.preview(ctx, crop, kind, mode, fit, place, scale, shaped || fit == PictureIcon.Fit.FILL, size)
            },
            onClose = { finish() },
        ) { cropped, fit, place ->
            setResult(
                Activity.RESULT_OK,
                Intent().putExtra(EXTRA_PICTURE, Crops.put(cropped)).putExtra(EXTRA_FIT, fit.ordinal).putExtra(EXTRA_PLACE, place.ordinal),
            )
            finish()
        }
    }

    override fun onStop() {
        super.onStop()
        val token = intent.getStringExtra(EXTRA_PICTURE) ?: return
        val app = applicationContext
        if (!isFinishing && !isChangingConfigurations) UiTasks.scope.launch(Dispatchers.IO) { Crops.keep(app, token) }
    }

    override fun onDestroy() {
        // (Leaving for good, however: the picture isn't needed any more. A rotation keeps it.)
        if (isFinishing) intent.getStringExtra(EXTRA_PICTURE)?.let { Crops.remove(applicationContext, it) }
        super.onDestroy()
    }

    /**
     * What to crop: the [picture], what it is for ([kind], generated by [mode], drawn at [scale]; a colour icon cut to
     * the system shape when [shaped]) so the page shows the icon it makes.
     */
    class Request(val picture: Bitmap, val kind: PictureIcon.Kind, val mode: GenMode = GenMode.AUTO, val scale: Float = 1f, val shaped: Boolean = false)

    /**
     * The square cut from the picture (without its background with [Fit.CUTOUT][PictureIcon.Fit.CUTOUT]), how it fits
     * the icon and where its subject goes.
     */
    class Result(val picture: Bitmap, val fit: PictureIcon.Fit, val place: PictureIcon.Place)

    /** Picks the square of a picture, or null if the page was closed. */
    class Pick : ActivityResultContract<Request, Result?>() {
        override fun createIntent(context: Context, input: Request): Intent =
            Intent(context, CropActivity::class.java)
                .putExtra(EXTRA_PICTURE, Crops.put(input.picture))
                .putExtra(EXTRA_KIND, input.kind.ordinal)
                .putExtra(EXTRA_MODE, input.mode.ordinal)
                .putExtra(EXTRA_SCALE, input.scale)
                .putExtra(EXTRA_SHAPED, input.shaped)

        override fun parseResult(resultCode: Int, intent: Intent?): Result? {
            if (resultCode != Activity.RESULT_OK || intent == null) return null
            val b = intent.getStringExtra(EXTRA_PICTURE)?.let(Crops::take) ?: return null
            return Result(
                b,
                PictureIcon.Fit.entries.getOrElse(intent.getIntExtra(EXTRA_FIT, 0)) { PictureIcon.Fit.CUTOUT },
                PictureIcon.Place.entries.getOrElse(intent.getIntExtra(EXTRA_PLACE, 0)) { PictureIcon.Place.FRAMED },
            )
        }
    }

    companion object {
        private const val EXTRA_PICTURE = "picture"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_SCALE = "scale"
        private const val EXTRA_SHAPED = "shaped"
        private const val EXTRA_FIT = "fit"
        private const val EXTRA_PLACE = "place"
    }
}

/**
 * Pictures on their way to and from the crop page, in memory (they are only ever passed within this process), and in the
 * cache those of crop pages left for another app ([keep]).
 */
object Crops {
    private val pictures = ConcurrentHashMap<String, Bitmap>()

    fun put(b: Bitmap, token: String = UUID.randomUUID().toString()): String = token.also { pictures[it] = b }
    fun get(token: String): Bitmap? = pictures[token]
    fun take(token: String): Bitmap? = pictures.remove(token)
    fun remove(ctx: Context, token: String) {
        pictures.remove(token)
        file(ctx, token).delete()
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "crops")
    private fun file(ctx: Context, token: String) = File(dir(ctx), "$token.png")

    /** [token]'s picture in the cache too, whole or not at all (a full disk: only in memory, as before). */
    @WorkerThread
    fun keep(ctx: Context, token: String) {
        val b = pictures[token] ?: return
        val f = file(ctx, token)
        if (f.isFile) return
        // (Those of pages swiped away while the process was gone: nothing else deletes them.)
        val now = System.currentTimeMillis()
        dir(ctx).listFiles()?.forEach { if (!pictures.containsKey(it.name.removeSuffix(".png")) && now - it.lastModified() > KEPT_MS) it.delete() }
        bestEffort { Durable.write(f, Store.png(b)) }
        // (The page was closed meanwhile.)
        if (!pictures.containsKey(token)) f.delete()
    }

    /** [token]'s picture as [keep] left it, or null. */
    @WorkerThread
    fun kept(ctx: Context, token: String): Bitmap? = runCatching { BitmapFactory.decodeFile(file(ctx, token).path) }.getOrNull()

    /**
     * The square of [picture] around ([cx], [cy]) with sides [side] px, drawn at most [max] px (transparent where it
     * goes past the picture).
     */
    fun crop(picture: Bitmap, cx: Float, cy: Float, side: Float, max: Int = MAX_OUT): Bitmap {
        val out = side.roundToInt().coerceIn(PictureImport.MIN_SIDE, max)
        val k = out / side
        val b = createBitmap(out, out)
        val m = Matrix().apply {
            setTranslate(side / 2 - cx, side / 2 - cy)
            postScale(k, k)
        }
        Canvas(b).drawBitmap(picture, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return b
    }

    /** The largest crop kept (the icons made from it are smaller). */
    private const val MAX_OUT = 1024

    /** How long a picture no page here holds stays in the cache. */
    private const val KEPT_MS = 24 * 3_600_000L
}

/** What a touch on the crop page holds: the square (to move), one of its corners or sides, or the view. */
private class Grab(val sx: Int, val sy: Int, val move: Boolean)

@Composable
internal fun CropScreen(
    picture: Bitmap,
    previewLabel: String,
    placeable: Boolean,
    preview: (crop: Bitmap, fit: PictureIcon.Fit, place: PictureIcon.Place, size: Int) -> Bitmap?,
    onClose: () -> Unit,
    onDone: (Bitmap, PictureIcon.Fit, PictureIcon.Place) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val page = pageColor()
    val image = remember(picture) { picture.asImageBitmap() }
    // The square may hold the whole picture: it moves within the picture's bounding square (side [big], the picture
    // centred in it), in the picture's pixels.
    val big = maxOf(picture.width, picture.height).toFloat()
    val ox = (big - picture.width) / 2
    val oy = (big - picture.height) / 2
    var cx by rememberSaveable { mutableFloatStateOf(big / 2) }
    var cy by rememberSaveable { mutableFloatStateOf(big / 2) }
    var side by rememberSaveable { mutableFloatStateOf(big) }
    // The view: zoom (1 = the bounding square fits) and its offset from the centre, in screen px.
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var panX by rememberSaveable { mutableFloatStateOf(0f) }
    var panY by rememberSaveable { mutableFloatStateOf(0f) }
    var fit by rememberSaveable { mutableStateOf(PictureIcon.Fit.CUTOUT) }
    var place by rememberSaveable { mutableStateOf(PictureIcon.Place.FRAMED) }
    var dragging by remember { mutableStateOf(false) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val margin = with(density) { Spacing.Space300.toPx() }
    val touch = with(density) { Spacing.Space300.toPx() }
    // (Read from the state on each call: the gesture handler outlives the composition it started in.)
    fun fit() = ((minOf(area.width, area.height) - 2 * margin) / big).coerceAtLeast(1e-3f)
    fun k() = fit() * zoom
    fun screenX(x: Float) = area.width / 2f + panX + (x - big / 2) * k()
    fun screenY(y: Float) = area.height / 2f + panY + (y - big / 2) * k()
    fun pictureX(sx: Float) = big / 2 + (sx - area.width / 2f - panX) / k()
    fun pictureY(sy: Float) = big / 2 + (sy - area.height / 2f - panY) / k()
    // The smallest square: 16 px of the picture, and never smaller on screen than a touch target (zoom in for less).
    fun minSide() = maxOf(PictureImport.MIN_SIDE.toFloat(), 2 * touch / k()).coerceAtMost(big)

    fun clampPan() {
        val spanX = ((big * k() - (area.width - 2 * margin)) / 2).coerceAtLeast(0f)
        val spanY = ((big * k() - (area.height - 2 * margin)) / 2).coerceAtLeast(0f)
        panX = panX.coerceIn(-spanX, spanX)
        panY = panY.coerceIn(-spanY, spanY)
    }

    /** Zooms the view by [factor] keeping the point under [at] (screen px) where it is. */
    fun zoomView(factor: Float, at: Offset) {
        val nz = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val px = pictureX(at.x)
        val py = pictureY(at.y)
        val nk = fit() * nz
        panX = at.x - (px - big / 2) * nk - area.width / 2f
        panY = at.y - (py - big / 2) * nk - area.height / 2f
        zoom = nz
        clampPan()
    }

    /** What a touch at [p] takes: a corner, then a side, then the square itself; null for the view around it. */
    fun grab(p: Offset): Grab? {
        val l = screenX(cx - side / 2)
        val r = screenX(cx + side / 2)
        val t = screenY(cy - side / 2)
        val b = screenY(cy + side / 2)
        val nearL = abs(p.x - l) <= touch
        val nearR = abs(p.x - r) <= touch
        val nearT = abs(p.y - t) <= touch
        val nearB = abs(p.y - b) <= touch
        val inX = p.x in (l - touch)..(r + touch)
        val inY = p.y in (t - touch)..(b + touch)
        // (When the square is small, a corner wins over moving it.)
        val sx = if (nearL && (!nearR || abs(p.x - l) < abs(p.x - r))) -1 else if (nearR) 1 else 0
        val sy = if (nearT && (!nearB || abs(p.y - t) < abs(p.y - b))) -1 else if (nearB) 1 else 0
        return when {
            sx != 0 && sy != 0 -> Grab(sx, sy, false)
            sx != 0 && inY -> Grab(sx, 0, false)
            sy != 0 && inX -> Grab(0, sy, false)
            p.x in l..r && p.y in t..b -> Grab(0, 0, true)
            else -> null
        }
    }

    /** Applies a drag of [g] to the pointer at [p]; [fx], [fy]: the fixed corner/side (or the grab offset when moving). */
    fun drag(g: Grab, p: Offset, fx: Float, fy: Float) {
        val x = pictureX(p.x)
        val y = pictureY(p.y)
        val lo = minSide()
        if (g.move) {
            cx = (x + fx).coerceIn(side / 2, big - side / 2)
            cy = (y + fy).coerceIn(side / 2, big - side / 2)
            return
        }
        // Room from the fixed corner or side to the bounding square's edge, in each direction the grab moves.
        val roomX = if (g.sx > 0) big - fx else fx
        val roomY = if (g.sy > 0) big - fy else fy
        val max = when {
            g.sx != 0 && g.sy != 0 -> minOf(roomX, roomY)
            // (A side keeps the square's centre across it.)
            g.sx != 0 -> minOf(roomX, 2 * minOf(cy, big - cy))
            else -> minOf(roomY, 2 * minOf(cx, big - cx))
        }
        val want = when {
            // (A corner follows the finger along the square's diagonal: halfway between where it is across and down.)
            g.sx != 0 && g.sy != 0 -> ((x - fx) * g.sx + (y - fy) * g.sy) / 2
            g.sx != 0 -> (x - fx) * g.sx
            else -> (y - fy) * g.sy
        }
        side = want.coerceIn(lo, maxOf(lo, max))
        if (g.sx != 0) cx = fx + g.sx * side / 2
        if (g.sy != 0) cy = fy + g.sy * side / 2
    }

    /** The square's middle when moved by ([dx], [dy]) of the bounding square's side: the one it has when it can't. */
    fun movedBy(dx: Float, dy: Float) =
        Offset((cx + dx * big).coerceIn(side / 2, big - side / 2), (cy + dy * big).coerceIn(side / 2, big - side / 2))

    /** The square's side when sized by [d] of the bounding square's side: the one it has when it can't. */
    fun sizedBy(d: Float) = (side + d * big).coerceIn(minSide(), big)

    /** Moves the square by [dx], [dy] of the bounding square's side; false when it is at the edge already. */
    fun moveBy(dx: Float, dy: Float): Boolean {
        val to = movedBy(dx, dy)
        if (to.x == cx && to.y == cy) return false
        cx = to.x
        cy = to.y
        return true
    }

    /** Sizes the square by [d] of the bounding square's side around its centre, within the picture; false when it can't. */
    fun sizeBy(d: Float): Boolean {
        val s = sizedBy(d)
        if (s == side) return false
        side = s
        cx = cx.coerceIn(s / 2, big - s / 2)
        cy = cy.coerceIn(s / 2, big - s / 2)
        return true
    }

    fun done() {
        if (working) return
        working = true
        val x = cx - ox
        val y = cy - oy
        val s = side
        val f = fit
        val p = place
        scope.launch {
            val out = withContext(Dispatchers.Default) {
                Crops.crop(picture, x, y, s).let { if (f == PictureIcon.Fit.CUTOUT) PictureIcon.cutout(it) else it }
            }
            onDone(out, f, p)
        }
    }

    // The icon the square makes, drawn again a moment after it last changed.
    val previewSize = dimensionResource(R.dimen.list_icon)
    val previewPx = with(density) { previewSize.roundToPx() }
    var icon by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(cx, cy, side, fit, place) {
        delay(PREVIEW_DELAY_MS)
        val x = cx - ox
        val y = cy - oy
        val s = side
        val f = fit
        val p = place
        icon = withContext(Dispatchers.Default) {
            val crop = Crops.crop(picture, x, y, s, PREVIEW_SIDE).let { if (f == PictureIcon.Fit.CUTOUT) PictureIcon.cutout(it) else it }
            preview(crop, f, p, previewPx)?.asImageBitmap()
        }
    }

    val title = stringResource(R.string.crop)
    val doneLabel = stringResource(R.string.done)
    ActivityTitle(title)
    Scaffold(
        containerColor = page,
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { BackButton(onClose, R.drawable.ic_close, stringResource(R.string.close)) },
                actions = {
                    // (Shown once the square or the view changed: it would do nothing before.)
                    if (side != big || cx != big / 2 || cy != big / 2 || zoom != 1f) {
                        TooltipIconButton(R.drawable.ic_reset_settings, stringResource(R.string.reset), TooltipAnchorPosition.Below) {
                            cx = big / 2
                            cy = big / 2
                            side = big
                            zoom = 1f
                            panX = 0f
                            panY = 0f
                        }
                    }
                    // A full-screen task's confirming action: a filled icon button (as the app's other full-screen
                    // editors), with its tooltip below, as for every element in an app bar.
                    TooltipBox(
                        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
                        tooltip = { PlainTooltip { Text(doneLabel) } },
                        state = rememberTooltipState(),
                    ) {
                        FilledIconButton(onClick = ::done, enabled = !working, shapes = IconButtonDefaults.shapes()) {
                            Icon(painterResource(R.drawable.ic_check), contentDescription = doneLabel)
                        }
                    }
                },
                windowInsets = TopAppBarDefaults.windowInsets,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = page, scrolledContainerColor = page),
            )
        },
    ) { padding ->
        // The picture over the controls; in a window wider than tall, beside them in a fixed pane (M3 adaptive
        // layout: 360 dp, a fixed pane's width), so the picture keeps the window's height.
        val locale = LocalConfiguration.current.locales[0]
        val percent = remember(locale) { NumberFormat.getPercentInstance(locale) }
        // Without touch: where the square is, and what moves and sizes it, for TalkBack and Switch Access.
        val square = stringResource(R.string.crop_square, percent.format(side / big), percent.format((cx - side / 2) / big), percent.format((cy - side / 2) / big))
        val sized = listOf(stringResource(R.string.crop_smaller) to -ACTION_STEP, stringResource(R.string.crop_larger) to ACTION_STEP)
        val moved = listOf(
            stringResource(R.string.move_left) to Offset(-ACTION_STEP, 0f), stringResource(R.string.move_right) to Offset(ACTION_STEP, 0f),
            stringResource(R.string.move_up) to Offset(0f, -ACTION_STEP), stringResource(R.string.move_down) to Offset(0f, ACTION_STEP),
        )
        var focused by remember { mutableStateOf(false) }
        val pictureArea: @Composable (Modifier) -> Unit = { modifier ->
                Box(
                    modifier
                        // The picture on its own rounded surface, the square's outside dimmed on it.
                        .clip(MaterialTheme.shapes.extraLarge)
                        .background(colors.surfaceContainerHighest)
                        .then(if (focused) Modifier.border(FOCUS_RING, colors.secondary, MaterialTheme.shapes.extraLarge) else Modifier)
                        // Keyboard: the arrows move the square, + and - size it. (Where it can't move further an arrow
                        // takes the focus on, as from any other element.)
                        .onFocusChanged { focused = it.isFocused }
                        .onKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                            when (e.key) {
                                Key.DirectionLeft -> moveBy(-KEY_STEP, 0f)
                                Key.DirectionRight -> moveBy(KEY_STEP, 0f)
                                Key.DirectionUp -> moveBy(0f, -KEY_STEP)
                                Key.DirectionDown -> moveBy(0f, KEY_STEP)
                                Key.Plus, Key.Equals, Key.NumPadAdd -> true.also { sizeBy(KEY_STEP) }
                                Key.Minus, Key.NumPadSubtract -> true.also { sizeBy(-KEY_STEP) }
                                else -> false
                            }
                        }
                        .focusable()
                        // (In another size, as after a rotation, a zoomed view would otherwise sit beside the page.)
                        .onSizeChanged {
                            area = it
                            clampPan()
                        }
                        // (The square's sides can sit in the back gesture's edges.)
                        .systemGestureExclusion()
                        .semantics {
                            contentDescription = title
                            stateDescription = square
                            // (Only what the square can do from where it is.)
                            customActions = sized.filter { (_, d) -> sizedBy(d) != side }.map { (name, d) -> CustomAccessibilityAction(name) { sizeBy(d) } } +
                                moved.filter { (_, d) -> movedBy(d.x, d.y) != Offset(cx, cy) }.map { (name, d) -> CustomAccessibilityAction(name) { moveBy(d.x, d.y) } }
                        }
                        .pointerInput(big) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val g = grab(down.position)
                                // The fixed corner or side (or, moving, where the square's centre is from the finger).
                                val fx = when {
                                    g == null -> 0f
                                    g.move -> cx - pictureX(down.position.x)
                                    else -> cx - g.sx * side / 2
                                }
                                val fy = when {
                                    g == null -> 0f
                                    g.move -> cy - pictureY(down.position.y)
                                    else -> cy - g.sy * side / 2
                                }
                                var pinched = false
                                dragging = g != null
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressed = event.changes.count { it.pressed }
                                    if (pressed == 0) break
                                    if (pressed >= 2) pinched = true
                                    if (pinched) {
                                        // Two fingers: the view zooms and moves (whatever the first finger held).
                                        dragging = false
                                        val c = event.calculateCentroid()
                                        if (c != Offset.Unspecified) zoomView(event.calculateZoom(), c)
                                        val pan = event.calculatePan()
                                        panX += pan.x
                                        panY += pan.y
                                        clampPan()
                                    } else {
                                        val ch = event.changes.first { it.pressed }
                                        if (g != null) drag(g, ch.position, fx, fy) else {
                                            val d = ch.position - ch.previousPosition
                                            panX += d.x
                                            panY += d.y
                                            clampPan()
                                        }
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                                dragging = false
                            }
                        }
                        .pointerInput(big) {
                            // The mouse wheel zooms the view where the pointer is.
                            awaitPointerEventScope {
                                while (true) {
                                    val e = awaitPointerEvent()
                                    if (e.type != PointerEventType.Scroll) continue
                                    val c = e.changes.first()
                                    zoomView(1f - c.scrollDelta.y * WHEEL_STEP, c.position)
                                    c.consume()
                                }
                            }
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val k = k()
                        val left = screenX(ox)
                        val top = screenY(oy)
                        // What the square can take that is transparent (the picture's own transparency and the rest of
                        // its bounding square) as a checkerboard, as image editors show it: no background of its own.
                        val cell = CHECKER.toPx()
                        val sx = screenX(0f)
                        val sy = screenY(0f)
                        val shown = Rect(sx, sy, screenX(big), screenY(big)).intersect(Rect(Offset.Zero, size))
                        if (!shown.isEmpty) clipRect(shown.left, shown.top, shown.right, shown.bottom) {
                            drawRect(colors.surfaceBright, shown.topLeft, shown.size)
                            val i0 = floor((shown.left - sx) / cell).toInt()
                            val j0 = floor((shown.top - sy) / cell).toInt()
                            val i1 = ceil((shown.right - sx) / cell).toInt()
                            val j1 = ceil((shown.bottom - sy) / cell).toInt()
                            for (j in j0 until j1) for (i in i0 until i1) {
                                if ((i + j) % 2 == 0) continue
                                drawRect(colors.surfaceContainerHigh, Offset(sx + i * cell, sy + j * cell), Size(cell, cell))
                            }
                        }
                        drawImage(
                            image,
                            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                            dstSize = IntSize((picture.width * k).roundToInt().coerceAtLeast(1), (picture.height * k).roundToInt().coerceAtLeast(1)),
                            filterQuality = FilterQuality.High,
                        )
                        val frame = Rect(screenX(cx - side / 2), screenY(cy - side / 2), screenX(cx + side / 2), screenY(cy + side / 2))
                        // What the square leaves out: under the scrim (32 % of the scrim colour, as m3 scrims).
                        val outside = Path().apply {
                            fillType = PathFillType.EvenOdd
                            addRect(Rect(sx, sy, screenX(big), screenY(big)))
                            addRect(frame)
                        }
                        drawPath(outside, colors.scrim.copy(alpha = SCRIM_ALPHA))
                        val line = 1.dp.toPx()
                        // Thirds while the square moves, to place what matters in it.
                        if (dragging) for (i in 1..2) {
                            val gx = frame.left + frame.width * i / 3
                            val gy = frame.top + frame.height * i / 3
                            drawLine(colors.primary.copy(alpha = GRID_ALPHA), Offset(gx, frame.top), Offset(gx, frame.bottom), line)
                            drawLine(colors.primary.copy(alpha = GRID_ALPHA), Offset(frame.left, gy), Offset(frame.right, gy), line)
                        }
                        drawRect(colors.primary, topLeft = frame.topLeft, size = Size(frame.width, frame.height), style = Stroke(2 * line))
                        // Corner handles on the square's corners: what to drag to size it.
                        val handle = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        val arm = minOf(HANDLE_ARM.toPx(), frame.width / 3)
                        for ((x, y, dx, dy) in listOf(
                            listOf(frame.left, frame.top, 1f, 1f), listOf(frame.right, frame.top, -1f, 1f),
                            listOf(frame.left, frame.bottom, 1f, -1f), listOf(frame.right, frame.bottom, -1f, -1f),
                        )) {
                            val corner = Path().apply {
                                moveTo(x + dx * arm, y)
                                lineTo(x, y)
                                lineTo(x, y + dy * arm)
                            }
                            drawPath(corner, colors.primary, style = handle)
                        }
                    }
                }
        }
        // The icon the square makes, beside the choice of how, on a card as the app's list items (the choice's
        // unselected buttons are drawn for that surface).
        val controls: @Composable (Modifier) -> Unit = { modifier ->
            Row(
                modifier
                    .padding(Spacing.Space200)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .background(colors.surfaceBright)
                    .padding(Spacing.Space200),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.Space200),
            ) {
                val shown = icon
                if (shown != null) {
                    Image(shown, contentDescription = previewLabel, modifier = Modifier.size(previewSize), filterQuality = FilterQuality.High)
                } else {
                    Box(Modifier.size(previewSize))
                }
                // (A colour icon is the square itself: nothing to centre.)
                val looks = Look.entries.filter { placeable || it != Look.CENTRE }
                val names = mapOf(
                    Look.CUTOUT to stringResource(R.string.crop_cutout),
                    Look.CENTRE to stringResource(R.string.crop_centre),
                    Look.FILL to stringResource(R.string.crop_fill),
                )
                Box(Modifier.weight(1f)) {
                    ChoiceGroup(stringResource(R.string.crop_fit), looks.map { it to names.getValue(it) }, Look.of(fit, place)) {
                        fit = it.fit
                        place = it.place
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            // Beside the controls when that leaves the picture more room than above them (a phone on its side, a
            // tablet), not in a window about as wide as tall (a foldable's inner screen) where a pane would squeeze it.
            val controlsHeight = dimensionResource(R.dimen.list_icon) + Spacing.Space200 * 4
            val besideSide = minOf(maxWidth - FIXED_PANE - Spacing.Space200, maxHeight - Spacing.Space200)
            val aboveSide = minOf(maxWidth - Spacing.Space200 * 2, maxHeight - controlsHeight)
            if (besideSide > aboveSide) {
                Row(Modifier.fillMaxSize()) {
                    pictureArea(Modifier.weight(1f).fillMaxHeight().padding(start = Spacing.Space200, bottom = Spacing.Space200))
                    controls(Modifier.width(FIXED_PANE).verticalScroll(rememberScrollState()))
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    pictureArea(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Spacing.Space200))
                    controls(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** How the square becomes the icon, as the crop page offers it. */
private enum class Look(val fit: PictureIcon.Fit, val place: PictureIcon.Place) {
    /** The subject alone, where the square has it. */
    CUTOUT(PictureIcon.Fit.CUTOUT, PictureIcon.Place.FRAMED),

    /** The subject alone, centred and sized as generated glyphs are. */
    CENTRE(PictureIcon.Fit.CUTOUT, PictureIcon.Place.CENTRE),

    /** The whole square, background and all. */
    FILL(PictureIcon.Fit.FILL, PictureIcon.Place.FRAMED);

    companion object {
        fun of(fit: PictureIcon.Fit, place: PictureIcon.Place) = when {
            fit == PictureIcon.Fit.FILL -> FILL
            place == PictureIcon.Place.CENTRE -> CENTRE
            else -> CUTOUT
        }
    }
}

/** The transparency checkerboard's cells. */
private val CHECKER = 8.dp

/** How far a corner handle reaches along each side. */
private val HANDLE_ARM = 24.dp

/** A fixed pane's width in M3's adaptive layouts (the crop page's controls beside the picture). */
private val FIXED_PANE = 360.dp

/** The most the crop page's view zooms in. */
private const val MAX_ZOOM = 8f

/** How far a key press moves or sizes the square, of the picture's longer side. */
private const val KEY_STEP = 0.02f

/** The same for an accessibility action: each takes a menu to reach. */
private const val ACTION_STEP = 0.1f

/** m3's focus indicator. */
private val FOCUS_RING = 3.dp

/** How much one mouse wheel step zooms. */
private const val WHEEL_STEP = 0.1f

/** m3 scrim opacity. */
private const val SCRIM_ALPHA = 0.32f

/** The thirds lines' opacity. */
private const val GRID_ALPHA = 0.6f

/** The preview is drawn this long after the square last changed (a drag changes it every frame). */
private const val PREVIEW_DELAY_MS = 60L

/** The side the square is cut at for the preview. */
private const val PREVIEW_SIDE = 384
