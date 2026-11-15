package com.dean.mlbbcoach.recommend

import com.dean.mlbbcoach.data.Build
import com.dean.mlbbcoach.data.Hero

data class ItemChange(val newItem: String, val replaced: String?, val reason: String)

data class AdaptedBuild(val items: List<String>, val changes: List<ItemChange>)

/**
 * Swaps one or two items to fit the enemy team (e.g. anti-heal vs sustain heroes).
 * Prefers the build's own flex items (their plain-English trigger is matched by keywords);
 * otherwise uses the rule's fallback item. Rules and keywords live in weights.json.
 */
object ItemAdapter {

    fun adapt(build: Build, hero: Hero, enemies: List<Hero>, cfg: ItemCfg): AdaptedBuild {
        val items = build.items.toMutableList()
        val changes = mutableListOf<ItemChange>()
        val touched = mutableSetOf<Int>()   // slot indexes already changed

        val active = cfg.rules.filter { rule ->
            val n = enemies.count { matches(it, rule.enemyFilter) }
            n >= rule.minEnemies && n > 0
        }
        // Items that answer an active threat must stay (e.g. never drop Sea Halberd vs healers).
        val protected = active.flatMap { it.satisfiedBy }.toSet()

        for (rule in active) {
            if (changes.size >= cfg.maxChanges) break
            if (items.any { it in rule.satisfiedBy }) continue          // already covered
            val matching = enemies.filter { matches(it, rule.enemyFilter) }
            val why = "${rule.label} (${matching.take(2).joinToString(", ") { it.name }})"

            // 1) the build's own flex item whose trigger mentions this situation
            val flex = build.flexItems.firstOrNull { f ->
                f.item !in items && rule.keywords.any { f.trigger.contains(it, ignoreCase = true) }
            }
            if (flex != null) {
                val slot = items.indexOf(flex.replaces).takeIf { it >= 0 && it !in touched && items[it] !in protected }
                    ?: replaceableSlot(items, build, touched + items.indices.filter { items[it] in protected })
                if (slot != null) {
                    changes += ItemChange(flex.item, items[slot], why)
                    items[slot] = flex.item
                    touched += slot
                }
                continue
            }

            // 2) generic fallback for this hero type
            val key = when {
                hero.isFrontline && "frontline" in rule.fallback -> "frontline"
                hero.damageType == "magic" -> "magic"
                else -> "physical"
            }
            val fallback = rule.fallback[key] ?: continue
            if (fallback in items) continue
            val slot = replaceableSlot(items, build, touched + items.indices.filter { items[it] in protected }) ?: continue
            changes += ItemChange(fallback, items[slot], why)
            items[slot] = fallback
            touched += slot
        }
        return AdaptedBuild(items, changes)
    }

    private fun matches(hero: Hero, filter: String): Boolean = when (filter) {
        "sustain" -> hero.hasSustain
        "magic" -> hero.damageType == "magic"
        "physical" -> hero.damageType == "physical"
        "cc" -> hero.hasCc
        else -> false
    }

    /** Last item that isn't boots, a core item, or already swapped. */
    private fun replaceableSlot(items: List<String>, build: Build, touched: Set<Int>): Int? =
        items.indices.reversed().firstOrNull { i ->
            i !in touched && items[i] !in build.coreItems && !items[i].contains("Boots", ignoreCase = true)
        }
}
