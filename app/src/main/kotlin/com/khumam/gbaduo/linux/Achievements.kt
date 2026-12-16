package com.khumam.gbaduo.linux

import android.content.Context
import com.khumam.gbaduo.R
import com.khumam.gbaduo.achievements.AchievementList

/**
 * A RetroAchievements list as menu rows (upstream's achievements dialog and page): the totals, the notice about this
 * ROM if the server sent one, then each achievement, unlocked ones marked, its description as the hint.
 */
fun achievementItems(context: Context, list: AchievementList): List<MenuItem> = buildList {
    add(header(context.getString(R.string.achievements_summary, list.unlocked, list.items.size, list.earnedPoints, list.points)))
    list.notice?.let { add(header("${it.title}: ${it.description}")) }
    for (a in list.items) {
        val state = when {
            a.unlocked -> "✓ ${a.points}"
            a.progress.isNotBlank() -> "${a.progress} · ${a.points}"
            else -> "${a.points}"
        }
        add(action((if (a.unlocked) "" else "· ") + a.title, { state }, hint = { a.description }) {})
    }
}
