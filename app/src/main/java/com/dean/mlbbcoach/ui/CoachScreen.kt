package com.dean.mlbbcoach.ui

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
import com.dean.mlbbcoach.recommend.Recommendation

@Composable
fun CoachScreen(vm: CoachViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<SlotRef?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 16.dp),
    ) {
        item {
            Text("MLBB Draft Coach", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.dataStatus, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = vm::refresh, enabled = !s.refreshing) { Text(if (s.refreshing) "Updating…" else "Update") }
            }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }

        item {
            Text("Your lane", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Lane.entries.forEach { lane ->
                    FilterChip(
                        selected = s.lane == lane,
                        onClick = { vm.setLane(lane) },
                        label = { Text(lane.label.removeSuffix(" Lane"), fontSize = 12.sp) },
                    )
                }
            }
        }

        val data = s.data
        if (data != null) {
            Section.entries.forEach { section ->
                item(key = section.name) {
                    SlotRow(section, s.slots(section), data) { picking = SlotRef(section, it) }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Top picks for ${s.lane.label}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = vm::reset) { Text("Clear draft") }
                }
            }
            if (s.results.isEmpty()) {
                item { Text("No available heroes in this lane pool.", style = MaterialTheme.typography.bodyMedium) }
            }
            itemsIndexed(s.results, key = { _, r -> r.hero.id }) { i, r -> RecommendationCard(i + 1, r) }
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

@Composable
private fun SlotRow(section: Section, slots: List<Int?>, data: CoachData, onTap: (Int) -> Unit) {
    Column {
        Text(section.label, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        // Bans wrap onto two rows of 5 so slots stay tappable on a phone.
        slots.chunked(5).forEachIndexed { row, chunk ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                chunk.forEachIndexed { col, heroId ->
                    HeroSlot(data.hero(heroId ?: -1)) { onTap(row * 5 + col) }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun HeroSlot(hero: Hero?, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(60.dp).clickable(onClick = onClick)) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (hero == null) Text("+", fontSize = 20.sp)
            else HeroIcon(hero, 48)
        }
        Text(hero?.name ?: "", fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HeroIcon(hero: Hero, size: Int) {
    AsyncImage(
        model = hero.iconUrl,
        contentDescription = hero.name,
        modifier = Modifier.size(size.dp).clip(CircleShape),
    )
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
private fun RecommendationCard(rank: Int, r: Recommendation) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("#$rank", fontWeight = FontWeight.Bold, modifier = Modifier.width(32.dp))
                HeroIcon(r.hero, 44)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.hero.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(r.hero.roles.joinToString(" / "), style = MaterialTheme.typography.bodySmall)
                }
                Text("${r.score.display}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            Text(r.reasonLine.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyMedium)
            r.warnings.forEach { Text("⚠ $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

            val b = r.build
            if (b == null) {
                Text("No build data for this hero yet.", style = MaterialTheme.typography.bodySmall)
            } else {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Label("Emblem", "${b.emblem.name} — ${b.emblem.talents.joinToString(", ")}")
                Label("Spell", b.spell)
                val items = r.adapted?.items ?: b.items
                val changed = r.adapted?.changes?.map { it.newItem }?.toSet().orEmpty()
                Text("Items", style = MaterialTheme.typography.labelMedium)
                items.forEachIndexed { i, item ->
                    val mark = if (item in changed) "  (swapped)" else ""
                    Text("${i + 1}. $item$mark", style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (item in changed) FontWeight.Bold else FontWeight.Normal)
                }
                r.adapted?.changes?.forEach { c ->
                    Text("↺ ${c.newItem}${c.replaced?.let { " instead of $it" } ?: ""}: ${c.reason}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (r.buildStale) {
                    AssistChip(onClick = {}, label = { Text("Build guide may be outdated", fontSize = 11.sp) },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline))
                }
            }
        }
    }
}

@Composable
private fun Label(name: String, value: String) {
    Row {
        Text("$name: ", style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}
