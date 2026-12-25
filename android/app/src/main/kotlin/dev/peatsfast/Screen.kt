@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package dev.peatsfast

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.Locale

/** What the screen can ask for. The activity carries it out. */
interface Actions {
    fun set(prop: Prop, value: Int)
    fun preset(name: String)
    fun sliders(db: DoubleArray, done: Boolean)
    fun feel(feel: Feel)
    fun strength(s: Strength)
    fun allow()
    fun turnOnBluetooth()
    fun bluetoothSettings()
    fun choose()
    fun addTile()
    fun copyLog()
}

@Composable
fun MainScreen(snapshot: Snapshot, strength: Strength, canAddTile: Boolean, act: Actions) {
    val state = snapshot.state
    val usable = snapshot.link == Link.CONNECTED || snapshot.link == Link.CONNECTING || snapshot.link == Link.IDLE
    val dim by animateFloatAsState(if (usable) 1f else 0.45f, label = "dim")
    val bar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.app_name_long)) },
                subtitle = { Text(stringResource(status(snapshot))) },
                scrollBehavior = bar,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
            )
        },
    ) { inset ->
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(inset), Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Hero(snapshot)
                Notice(snapshot, act)
                Column(Modifier.alpha(dim), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    NoiseControl(state.values[Prop.ANC], usable, act)
                    Switches(state, usable, act)
                    if (!state.wrongModel) Equaliser(snapshot, usable, act)
                    state.values[Prop.PROMPT_VOLUME]?.let { PromptVolume(it, usable, act) }
                }
                Vibration(strength, act)
                More(canAddTile, act)
            }
        }
    }
}

private fun status(s: Snapshot) = when (s.link) {
    Link.CONNECTED -> if (s.state.answered) R.string.connected else R.string.connecting
    Link.CONNECTING, Link.IDLE -> R.string.connecting
    else -> R.string.not_connected
}

// ---- Headphones and battery

private fun badgeShape(mode: Int?): RoundedPolygon = when (mode) {
    Anc.ON -> MaterialShapes.Cookie9Sided
    Anc.TRANSPARENCY -> MaterialShapes.SoftBurst
    else -> MaterialShapes.Circle
}

@Composable
private fun Hero(s: Snapshot) {
    val c = MaterialTheme.colorScheme
    val mode = s.state.values[Prop.ANC]
    val waiting = status(s) == R.string.connecting
    val fill by animateColorAsState(when (mode) {
        Anc.ON -> c.primary
        Anc.TRANSPARENCY -> c.tertiary
        else -> c.secondaryContainer
    }, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "badge")
    val ink = when (mode) { Anc.ON -> c.onPrimary; Anc.TRANSPARENCY -> c.onTertiary; else -> c.onSecondaryContainer }

    Surface(shape = RoundedCornerShape(36.dp), color = c.surfaceBright) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(124.dp), Alignment.Center) {
                Badge(badgeShape(mode), fill)
                AnimatedContent(waiting, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "waiting") {
                    if (it) LoadingIndicator(Modifier.size(64.dp), color = ink)
                    else Icon(painterResource(R.drawable.ic_headphones), null, Modifier.size(56.dp), tint = ink)
                }
            }
            Spacer(Modifier.width(20.dp))
            val battery = s.state.battery
            val spoken = battery?.let { stringResource(R.string.battery, it) }.orEmpty()
            Column(Modifier.alpha(if (s.state.answered) 1f else 0.5f).semantics(mergeDescendants = true) { contentDescription = spoken }) {
                Text(battery?.let { "$it%" } ?: "–", style = MaterialTheme.typography.displayLarge, color = c.onSurface)
                Spacer(Modifier.height(8.dp))
                // The wave stands still: a moving one would redraw the screen the whole time.
                LinearWavyProgressIndicator(
                    progress = { (battery ?: 0) / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (battery != null && battery <= 15) c.error else c.primary,
                    amplitude = { 1f },
                    waveSpeed = 0.dp,
                )
            }
        }
    }
}

/** A shape that springs into the next one when the mode changes. */
@Composable
private fun Badge(shape: RoundedPolygon, color: Color) {
    var from by remember { mutableStateOf(shape) }
    var to by remember { mutableStateOf(shape) }
    val progress = remember { Animatable(1f) }
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(shape) {
        if (shape === to) return@LaunchedEffect
        from = to
        to = shape
        progress.snapTo(0f)
        progress.animateTo(1f, spec)
    }
    val morph = remember(from, to) { Morph(from, to) }
    val path = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        path.rewind()
        morph.toPath(progress.value, path)
        path.transform(Matrix().apply { scale(size.width, size.height) })
        rotate((1 - progress.value) * -60f) { drawPath(path, color) }
    }
}

@Composable
private fun Notice(s: Snapshot, act: Actions) {
    val text: String
    val buttons: List<Pair<Int, () -> Unit>>
    val pairing = listOf<Pair<Int, () -> Unit>>(R.string.bluetooth_settings to act::bluetoothSettings, R.string.choose to act::choose)
    when {
        s.link == Link.NO_PERMISSION -> { text = stringResource(R.string.need_permission); buttons = listOf(R.string.allow to act::allow) }
        s.link == Link.BLUETOOTH_OFF -> { text = stringResource(R.string.bluetooth_off); buttons = listOf(R.string.turn_on to act::turnOnBluetooth) }
        s.link == Link.NOT_PAIRED -> { text = stringResource(R.string.not_paired); buttons = pairing }
        s.link == Link.OFFLINE -> { text = stringResource(R.string.offline); buttons = pairing }
        s.link == Link.CONNECTED && s.state.silent -> { text = stringResource(R.string.silent); buttons = listOf(R.string.copy_log to act::copyLog) }
        s.link == Link.CONNECTED && s.state.wrongModel -> { text = stringResource(R.string.wrong_model, s.state.firmware.orEmpty()); buttons = listOf(R.string.choose to act::choose) }
        else -> return
    }
    val c = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(28.dp), color = c.tertiaryContainer, contentColor = c.onTertiaryContainer) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Row {
                Icon(painterResource(R.drawable.ic_bluetooth), null)
                Text(text, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
            }
            FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                buttons.forEachIndexed { i, (label, go) ->
                    val tap = { act.feel(Feel.TAP); go() }
                    if (i == 0) Button(tap, colors = ButtonDefaults.buttonColors(c.onTertiaryContainer, c.tertiaryContainer)) { Text(stringResource(label)) }
                    else TextButton(tap, colors = ButtonDefaults.textButtonColors(contentColor = c.onTertiaryContainer)) { Text(stringResource(label)) }
                }
            }
        }
    }
}

// ---- Controls

private class Mode(val value: Int, @param:DrawableRes val icon: Int, val label: Int, val feel: Feel)

private val modes = listOf(
    Mode(Anc.ON, R.drawable.ic_anc, R.string.anc_on, Feel.ANC),
    Mode(Anc.TRANSPARENCY, R.drawable.ic_transparency, R.string.anc_transparency, Feel.TRANSPARENCY),
    Mode(Anc.OFF, R.drawable.ic_off, R.string.anc_off, Feel.ANC_OFF),
)

private const val CHOSEN = 1.22f

@Composable
private fun NoiseControl(mode: Int?, enabled: Boolean, act: Actions) = BoxWithConstraints {
    // Every label stays on one line at one size, whichever tile is chosen. Where large text leaves no
    // room for that, the tiles go below each other instead.
    val style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.sp)
    val longest = with(LocalDensity.current) {
        val measurer = rememberTextMeasurer()
        modes.maxOf { measurer.measure(stringResource(it.label), style, softWrap = false).size.width }.toDp()
    }
    val fit = ((maxWidth - 8.dp) / (modes.size - 1 + CHOSEN) - 8.dp) / longest
    if (fit < 0.8f) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        modes.forEach { m ->
            ModeTile(m, mode, enabled, act, Modifier.fillMaxWidth().heightIn(min = 64.dp), RoundedCornerShape(16.dp)) {
                Icon(painterResource(m.icon), null, Modifier.size(28.dp))
                Text(stringResource(m.label), Modifier.padding(start = 12.dp), style = style)
            }
        }
    } else Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        modes.forEachIndexed { i, m ->
            // The chosen one takes a little room from its neighbours.
            val weight by animateFloatAsState(if (mode == m.value) CHOSEN else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "weight")
            val start = if (i == 0) 32.dp else 10.dp
            val end = if (i == modes.lastIndex) 32.dp else 10.dp
            ModeTile(m, mode, enabled, act, Modifier.weight(weight).height(116.dp), RoundedCornerShape(start, end, end, start)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(painterResource(m.icon), null, Modifier.size(32.dp))
                    Text(stringResource(m.label), softWrap = false, style = style.copy(fontSize = style.fontSize * fit.coerceAtMost(1f)))
                }
            }
        }
    }
}

@Composable
private fun ModeTile(m: Mode, mode: Int?, enabled: Boolean, act: Actions, modifier: Modifier, shape: Shape, content: @Composable RowScope.() -> Unit) =
    ToggleButton(
        checked = mode == m.value,
        onCheckedChange = { act.feel(m.feel); act.set(Prop.ANC, m.value) },
        enabled = enabled,
        modifier = modifier.semantics { role = Role.RadioButton },
        shapes = ToggleButtonShapes(shape, pressedShape = RoundedCornerShape(16.dp), checkedShape = RoundedCornerShape(48.dp)),
        colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
        contentPadding = PaddingValues(4.dp),
        content = content,
    )

@Composable
private fun Switches(state: State, enabled: Boolean, act: Actions) {
    class Item(val prop: Prop, @param:DrawableRes val icon: Int, val title: Int, val about: Int)
    val items = listOf(
        Item(Prop.GAME, R.drawable.ic_game, R.string.game, R.string.game_about),
        Item(Prop.MOVIE, R.drawable.ic_movie, R.string.movie, R.string.movie_about),
        Item(Prop.MULTIPOINT, R.drawable.ic_devices, R.string.multipoint, R.string.multipoint_about),
        Item(Prop.LDAC, R.drawable.ic_hq, R.string.ldac, R.string.ldac_about),
        // Something this model is not known to have appears only once it has answered.
    ).filter { it.prop.listed || it.prop in state.values }
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        items.forEachIndexed { i, item ->
            val on = state.values[item.prop] == 1
            SegmentedListItem(
                checked = on,
                onCheckedChange = { act.feel(if (it) Feel.ON else Feel.OFF); act.set(item.prop, if (it) 1 else 0) },
                enabled = enabled,
                verticalAlignment = Alignment.CenterVertically,
                colors = rowColors(),
                shapes = ListItemDefaults.segmentedShapes(i, items.size),
                modifier = Modifier.semantics { role = Role.Switch },
                leadingContent = { Icon(painterResource(item.icon), null) },
                supportingContent = { Text(stringResource(item.about)) },
                trailingContent = {
                    Switch(on, null, enabled = enabled, thumbContent = if (on) {
                        { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(SwitchDefaults.IconSize)) }
                    } else null)
                },
            ) { Text(stringResource(item.title)) }
        }
    }
}

/** Rows look like the cards around them. */
@Composable
private fun rowColors() = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceBright)

@Composable
private fun Section(title: Int, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceBright) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Equaliser(s: Snapshot, enabled: Boolean, act: Actions) = Section(R.string.eq) {
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (SpacePro.presets.keys + SpacePro.CUSTOM).forEach { name ->
            ToggleButton(
                checked = s.eq == name,
                onCheckedChange = { act.feel(Feel.TAP); act.preset(name) },
                enabled = enabled,
                modifier = Modifier.semantics { role = Role.RadioButton },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) { Text(name) }
        }
    }
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        s.eq == SpacePro.CUSTOM,
        enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
    ) { Bands(s.userDb, enabled, act) }
}

@Composable
private fun Bands(saved: DoubleArray, enabled: Boolean, act: Actions) {
    // While a finger is down, what it says counts, not what was last sent.
    var mine by remember { mutableStateOf<DoubleArray?>(null) }
    val db = mine ?: saved
    Column(Modifier.padding(top = 12.dp)) {
        SpacePro.stock.forEachIndexed { i, band ->
            val name = if (band.hz < 1000) "${band.hz} Hz" else "${(band.hz / 1000.0).toString().removeSuffix(".0")} kHz"
            val state = remember { SliderState(db[i].toFloat(), trackRange = -RANGE..RANGE) }
            LaunchedEffect(db[i]) { if (state.value != db[i].toFloat()) state.value = db[i].toFloat() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.width(64.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val touch = remember { MutableInteractionSource() }
                Slider(
                    state = state,
                    onValueChange = { raw ->
                        val v = (raw * 2).roundToInt() / 2.0
                        val now = mine ?: saved.copyOf()
                        if (v != now[i]) {
                            act.feel(when { v == 0.0 -> Feel.CENTRE; abs(v) == RANGE.toDouble() -> Feel.EDGE; else -> Feel.STEP })
                            mine = now.copyOf().also { it[i] = v; act.sliders(it, false) }
                        }
                        state.value = v.toFloat()
                    },
                    onValueChangeFinished = { mine?.let { act.sliders(it, true) }; mine = null },
                    enabled = enabled,
                    interactionSource = touch,
                    modifier = Modifier.weight(1f).height(48.dp).semantics { contentDescription = name; stateDescription = gain(db[i]) + " dB" },
                    thumb = { SliderDefaults.Thumb(touch, enabled = enabled, thumbSize = DpSize(4.dp, 32.dp)) },
                    track = { SliderDefaults.CenteredTrack(it, Modifier.height(18.dp), enabled = enabled, trackCornerSize = 9.dp, drawStopIndicator = null) },
                )
                Text(gain(db[i]), Modifier.width(52.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelLarge)
            }
        }
        FilledTonalButton({ act.feel(Feel.CENTRE); act.sliders(DoubleArray(10), true) }, Modifier.padding(top = 8.dp), enabled = enabled) {
            Icon(painterResource(R.drawable.ic_reset), null, Modifier.size(18.dp))
            Text(stringResource(R.string.flat), Modifier.padding(start = 8.dp))
        }
    }
}

private const val RANGE = SpacePro.USER_RANGE_DB.toFloat()

private fun gain(db: Double) = if (db == 0.0) "0" else String.format(Locale.getDefault(), "%+.1f", db)

@Composable
private fun PromptVolume(value: Int, enabled: Boolean, act: Actions) = Section(R.string.prompt) {
    val title = stringResource(R.string.prompt)
    val state = remember { SliderState(value.toFloat(), trackRange = 0f..100f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(value, dragging) { if (!dragging) state.value = value.toFloat() }
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_voice), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(
            state = state,
            onValueChange = {
                if ((it / 5).toInt() != (state.value / 5).toInt()) act.feel(if (it <= 0f || it >= 100f) Feel.EDGE else Feel.STEP)
                dragging = true
                state.value = it
            },
            onValueChangeFinished = { act.set(Prop.PROMPT_VOLUME, state.value.roundToInt()); dragging = false },
            enabled = enabled,
            modifier = Modifier.weight(1f).padding(start = 12.dp).semantics { contentDescription = title },
        )
    }
}

@Composable
private fun Vibration(strength: Strength, act: Actions) = Section(R.string.haptics) {
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        val labels = listOf(Strength.STRONG to R.string.strong, Strength.LIGHT to R.string.light, Strength.OFF to R.string.anc_off)
        labels.forEachIndexed { i, (s, label) ->
            ToggleButton(
                checked = strength == s,
                onCheckedChange = { act.strength(s); act.feel(Feel.ON) },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
            ) { Text(stringResource(label)) }
        }
    }
}

@Composable
private fun More(canAddTile: Boolean, act: Actions) {
    val items = buildList<Triple<Int, Int, () -> Unit>> {
        if (canAddTile) add(Triple(R.drawable.ic_tile, R.string.add_tile, act::addTile))
        add(Triple(R.drawable.ic_log, R.string.copy_log, act::copyLog))
    }
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        items.forEachIndexed { i, (icon, label, go) ->
            SegmentedListItem(
                onClick = { act.feel(Feel.TAP); go() },
                colors = rowColors(),
                shapes = ListItemDefaults.segmentedShapes(i, items.size),
                leadingContent = { Icon(painterResource(icon), null) },
            ) { Text(stringResource(label)) }
        }
    }
}
