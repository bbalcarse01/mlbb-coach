package com.dean.mlbbcoach.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.dean.mlbbcoach.data.CoachData
import com.dean.mlbbcoach.data.Hero
import com.dean.mlbbcoach.data.Lane
import com.dean.mlbbcoach.recommend.LaneAdvice
import com.dean.mlbbcoach.recommend.BanAdvice
import com.dean.mlbbcoach.recommend.CounterTip
import com.dean.mlbbcoach.recommend.DraftInsights
import com.dean.mlbbcoach.recommend.HeroDelta
import com.dean.mlbbcoach.data.Rank
import com.dean.mlbbcoach.recommend.Recommendation
import com.dean.mlbbcoach.data.IconKind
import com.dean.mlbbcoach.data.IconUrls
import coil.compose.SubcomposeAsyncImage
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color


private val LocalIcons = staticCompositionLocalOf { IconUrls.default() }

@Composable
fun CoachScreen(vm: CoachViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<SlotRef?>(null) }
    val pickScreenshot = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.readScreenshot(uri)
    }
    val context = LocalContext.current
    val captureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) vm.startLive(r.resultCode, data)
    }
    val askCapture = {
        captureLauncher.launch(context.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
    }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { askCapture() }
    val startLive = {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else askCapture()
    }
    // While the live coach runs, this window shows as black in the screen capture, so if it floats over
    // MLBB its hero names can't be mistaken for draft picks. (Normal screenshots work again after Stop.)
    val running = s.live.running
    DisposableEffect(running) {
        val w = (context as? Activity)?.window
        if (running) w?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else w?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { }
    }
    // In a small floating window, start with the draft folded so the picks are visible straight away.
    val small = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 600
    var draftOpen by rememberSaveable { mutableStateOf(!small) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        // ---- header: title, update, minimize ----
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("MLBB Coach", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = vm::refresh, enabled = !s.refreshing) { Text(if (s.refreshing) "…" else "Update") }
            }
            Text(s.dataStatus, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        }

        // ---- controls: live, screenshot, voice ----
        item { Controls(s, startLive, vm::stopLive, vm::setVoice) {
            pickScreenshot.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Lane.entries.forEach { lane ->
                    FilterChip(selected = s.lane == lane, onClick = { vm.setLane(lane) },
                        label = { Text(lane.short, fontSize = 12.sp) })
                }
            }
            // Rank: which bracket's win rates / counters / team-ups are used.
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                val have = s.data?.availableRanks.orEmpty()
                Rank.entries.forEach { rk ->
                    FilterChip(selected = s.rank == rk, onClick = { vm.setRank(rk) }, enabled = rk in have && !s.live.running,
                        label = { Text(rk.label, fontSize = 12.sp) })
                }
            }
        }

        val data = s.data
        if (data != null) {
            item(key = "draft") {
                DraftCard(s, data, draftOpen, onToggle = { draftOpen = !draftOpen }, onClear = vm::reset) { picking = it }
            }
            val ins = s.insights
            if (ins != null && ins.bans.isNotEmpty()) item(key = "bans") { BanCard(ins.bans) }
            val mine = s.laneAdvice.firstOrNull()
            item(key = "mine-h") { SectionTitle("${s.lane.label} · ${s.rank.label}") }
            if (s.results.isEmpty()) item { Text("No heroes left in this pool", fontSize = 12.sp) }
            itemsIndexed(s.results, key = { _, r -> "mine-${r.hero.id}" }) { i, r -> PickCard(i + 1, r, startOpen = i == 0) }
            if (ins != null && ins.counters.isNotEmpty()) item(key = "counters") { CounterCard(ins.counters) }
            if (ins != null && (ins.enemy.lines.isNotEmpty() || ins.ally.lines.isNotEmpty())) item(key = "report") { DraftReportCard(ins) }
            val others = s.laneAdvice.drop(1)
            if (mine != null && others.isNotEmpty()) {
                item(key = "others-h") { SectionTitle("Other lanes") }
                others.forEach { a -> item(key = "lane-${a.lane.id}") { LaneRow(a) } }
            }
        }
    }

    val ref = picking
    if (ref != null && s.data != null) {
        HeroPickerDialog(
            data = s.data!!,
            current = s.slots(ref.section)[ref.index],
            unavailable = s.used,
            title = "${ref.section.label} #${ref.index + 1}",
            onPick = { vm.setSlot(ref, it); picking = null },
            onDismiss = { picking = null },
        )
    }
}

private val Lane.short get() = label.removeSuffix(" Lane")

@Composable
private fun SectionTitle(text: String) =
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))

@Composable
private fun Controls(s: CoachUiState, onStart: () -> Unit, onStop: () -> Unit, onVoice: (Boolean) -> Unit, onScreenshot: () -> Unit) {
    val context = LocalContext.current
    val live = s.live
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (live.running) Button(onClick = onStop, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("■ Stop") }
            else Button(onClick = onStart, enabled = s.data != null, modifier = Modifier.weight(1f)) { Text("● Live") }
            OutlinedButton(onClick = onScreenshot, enabled = s.data != null && !s.readingBusy, modifier = Modifier.weight(1f)) {
                Text(if (s.readingBusy) "Reading…" else "Screenshot")
            }
            FilterChip(selected = s.voice, onClick = { onVoice(!s.voice) }, enabled = !live.running,
                label = { Text(if (s.voice) "🔊" else "🔇") })
        }
        val status = when {
            live.running -> "● ${live.status} · ${live.framesRead}"
            s.reading != null -> s.reading
            live.status.isNotBlank() -> live.status
            else -> null
        }
        status?.let {
            Text(it, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (live.running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (live.running) FontWeight.Bold else FontWeight.Normal)
        }
        val pm = context.getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(context.packageName)) {
            AssistChip(onClick = {
                context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
            }, label = { Text("Allow background", fontSize = 12.sp) })
        }
    }
}

@Composable
private fun DraftCard(s: CoachUiState, data: CoachData, open: Boolean, onToggle: () -> Unit, onClear: () -> Unit, onTap: (SlotRef) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(onClick = onToggle)) {
                Text((if (open) "▾ " else "▸ ") + "Draft", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (!open) Text("${s.bans.count { it != null }}/10 · ${(s.allies + s.myPick).count { it != null }} · ${s.enemies.count { it != null }}",
                    fontSize = 12.sp, modifier = Modifier.padding(end = 4.dp))
                TextButton(onClick = onClear) { Text("Clear", fontSize = 12.sp) }
            }
            if (open) {
                SlotStrip("Bans", data, s.bans, 30) { onTap(SlotRef(Section.BANS, it)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SlotStrip("You", data, listOf(s.myPick), 38, highlight = true) { onTap(SlotRef(Section.ME, 0)) }
                    Spacer(Modifier.width(8.dp))
                    SlotStrip("Allies", data, s.allies, 38) { onTap(SlotRef(Section.ALLIES, it)) }
                }
                SlotStrip("Enemies", data, s.enemies, 38) { onTap(SlotRef(Section.ENEMIES, it)) }
            }
        }
    }
}

@Composable
private fun SlotStrip(label: String, data: CoachData, slots: List<Int?>, size: Int, highlight: Boolean = false, onTap: (Int) -> Unit) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            slots.forEachIndexed { i, id ->
                if (slots.size == 10 && i == 5) Spacer(Modifier.width(6.dp))
                HeroSlot(data.hero(id ?: -1), size, highlight) { onTap(i) }
            }
        }
    }
}

@Composable
private fun HeroSlot(hero: Hero?, size: Int, highlight: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .border(if (highlight) 2.dp else 1.dp, if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (hero == null) Text("+", fontSize = 14.sp) else HeroIcon(hero, size)
    }
}

@Composable
private fun HeroIcon(hero: Hero, size: Int) {
    AsyncImage(model = hero.iconUrl, contentDescription = hero.name, modifier = Modifier.size(size.dp).clip(CircleShape))
}

/** Item / emblem / spell / talent picture; shows short text if the picture can't load (offline). */
@Composable
private fun GamePic(kind: IconKind, name: String, size: Int, mark: Boolean = false) {
    val url = LocalIcons.current.url(kind, name)
    val shape = RoundedCornerShape(6.dp)
    val fallback: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Text(name.split(' ').take(2).joinToString("") { it.take(1) }, fontSize = 10.sp)
        }
    }
    Box(Modifier.size(size.dp).clip(shape)
        .border(if (mark) 2.dp else 0.dp, if (mark) MaterialTheme.colorScheme.primary else Color.Transparent, shape)) {
        SubcomposeAsyncImage(model = url, contentDescription = name, modifier = Modifier.fillMaxSize(),
            loading = { fallback() }, error = { fallback() })
    }
}

@Composable
private fun HeroPickerDialog(
    data: CoachData, current: Int?, unavailable: Set<Int>, title: String,
    onPick: (Int?) -> Unit, onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val heroes = remember(query, unavailable) {
        data.heroes.filter { (it.id !in unavailable || it.id == current) && it.name.contains(query.trim(), ignoreCase = true) }
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f)) {
            Column(Modifier.padding(16.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text("Search hero") }, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                LazyVerticalGrid(GridCells.Adaptive(68.dp), modifier = Modifier.weight(1f)) {
                    items(heroes, key = { it.id }) { h ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(4.dp).clickable { onPick(h.id) },
                        ) {
                            HeroIcon(h, 52)
                            Text(h.name, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Row {
                    if (current != null) TextButton(onClick = { onPick(null) }) { Text("Clear slot") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }
            }
        }
    }
}

@Composable
private fun PickCard(rank: Int, r: Recommendation, startOpen: Boolean) {
    var open by rememberSaveable(r.hero.id) { mutableStateOf(startOpen) }
    Card(modifier = Modifier.fillMaxWidth().clickable { open = !open }) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$rank", fontWeight = FontWeight.Bold, modifier = Modifier.width(18.dp))
                HeroIcon(r.hero, 40)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.hero.name, fontWeight = FontWeight.Bold)
                    Text(r.reasonLine, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (r.vsEnemies != 0.0 || r.withTeam != 0.0)
                        Text("${pct1(r.vsEnemies)} vs their draft · ${pct1(r.withTeam)} with your team", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary, maxLines = 1)
                    r.warnings.firstOrNull()?.let { Text("⚠ $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.error, maxLines = 1) }
                }
                Text("${r.score.display}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            if (open) BuildPics(r)
        }
    }
}

@Composable
private fun BuildPics(r: Recommendation) {
    val b = r.build ?: run { Text("No build data yet", fontSize = 11.sp); return }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        GamePic(IconKind.EMBLEM, b.emblem.name, 34)
        b.emblem.talents.forEach { GamePic(IconKind.TALENT, it, 28) }
        Spacer(Modifier.weight(1f))
        GamePic(IconKind.SPELL, b.spell, 34)
    }
    val items = r.adapted?.items ?: b.items
    val changed = r.adapted?.changes?.map { it.newItem }?.toSet().orEmpty()
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { GamePic(IconKind.ITEM, it, 44, mark = it in changed) }
    }
    r.adapted?.changes?.forEach { c ->
        Text("↺ ${c.newItem}: ${c.reason}", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (r.buildStale) Text("build may be outdated", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun LaneRow(a: LaneAdvice) {
    var open by rememberSaveable(a.lane.id) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 2.dp)) {
            Text((if (a.open) "● " else "○ ") + a.lane.short, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                color = if (a.open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(76.dp))
            a.picks.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    HeroIcon(r.hero, 28)
                    Spacer(Modifier.width(4.dp))
                    Text(r.hero.name, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (open) a.picks.forEachIndexed { i, r -> PickCard(i + 1, r, startOpen = i == 0) }
    }
}

private fun pct1(x: Double) = String.format(java.util.Locale.US, "%+.1f%%", x * 100)

/** Collapsible card with a bold title. */
@Composable
private fun Fold(title: String, key: String, startOpen: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(key) { mutableStateOf(startOpen) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text((if (open) "▾ " else "▸ ") + title, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().clickable { open = !open })
            if (open) content()
        }
    }
}

@Composable
private fun BanCard(bans: List<BanAdvice>) = Fold("Ban", "bans") {
    bans.forEach { b ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            HeroIcon(b.hero, 30)
            Spacer(Modifier.width(8.dp))
            Text(b.hero.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.width(92.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(b.reason, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DeltaChip(d: HeroDelta, bad: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        HeroIcon(d.hero, 24)
        Spacer(Modifier.width(3.dp))
        Text("${d.hero.name} ${pct1(d.delta)}", fontSize = 11.sp, maxLines = 1,
            color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
}

/** Hero by hero: what beats each enemy, from your lane and from any lane, and what to avoid. */
@Composable
private fun CounterCard(tips: List<CounterTip>) = Fold("Counters", "counters") {
    tips.forEach { t ->
        Row(verticalAlignment = Alignment.Top) {
            HeroIcon(t.enemy, 32)
            Spacer(Modifier.width(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(t.enemy.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                if (t.yourLane.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    Text("Lane", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    t.yourLane.forEach { DeltaChip(it) }
                }
                val other = t.anyLane.filter { a -> t.yourLane.none { it.hero.id == a.hero.id } }
                if (other.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    Text("Any", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    other.forEach { DeltaChip(it) }
                }
                if (t.avoid.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    Text("Avoid", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                    t.avoid.forEach { DeltaChip(it, bad = true) }
                }
                if (t.yourLane.isEmpty() && t.anyLane.isEmpty() && t.avoid.isEmpty())
                    Text("no clear counter in the data", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Whole draft: each team's make-up, combos, and which side the matchups favour. */
@Composable
private fun DraftReportCard(ins: DraftInsights) = Fold("Team comp", "report") {
    ins.draftEdge?.let { e ->
        Text("Matchups: ${if (e >= 0) "your draft" else "their draft"} favoured ${pct1(kotlin.math.abs(e))} avg",
            fontSize = 12.sp, fontWeight = FontWeight.Bold,
            color = if (e >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    }
    @Composable
    fun team(label: String, lines: List<String>, combos: List<String>) {
        if (lines.isEmpty()) return
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(lines.joinToString(" · "), fontSize = 11.sp)
        if (combos.isNotEmpty()) Text("Combos: " + combos.joinToString(" · "), fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    team("Enemy", ins.enemy.lines, ins.enemy.combos)
    team("Your team", ins.ally.lines, ins.ally.combos)
}
