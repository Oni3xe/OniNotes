package com.oni3xe.cybrnotes.boards

import java.time.LocalDate

enum class TaskStatus(val mark: Char) {
    TODO(' '), DOING('/'), DONE('x');

    fun next(): TaskStatus = if (this == DONE) TODO else DONE
}

/**
 * A task card is a JSON Canvas `text` node holding one Markdown task line, the Obsidian Tasks
 * plugin syntax, so it stays a readable checkbox in Obsidian:
 *
 *     - [ ] Buy milk               todo
 *     - [/] Buy milk               doing (Obsidian Tasks "in progress")
 *     - [x] Buy milk               done  ([X] is read as done too)
 *     - [ ] Buy milk 📅 2026-12-12  with a due date (Tasks "due" field, ISO date)
 *
 * Only single-line text matching this shape is a task; anything else stays a text card.
 */
data class TaskLine(val title: String, val status: TaskStatus = TaskStatus.TODO, val due: LocalDate? = null) {
    fun format(): String = buildString {
        append("- [").append(status.mark).append("] ")
        append(title.replace('\n', ' ').trim())
        if (due != null) append(" ").append(DUE).append(" ").append(due)
    }

    companion object {
        const val DUE = "\uD83D\uDCC5" // 📅
        private val shape = Regex("""^- \[([ xX/])] (.*?)(?:\s+$DUE\s*(\d{4}-\d{2}-\d{2}))?\s*$""")

        fun parse(text: String?): TaskLine? {
            if (text == null || '\n' in text.trimEnd()) return null
            val m = shape.matchEntire(text.trimEnd()) ?: return null
            val status = when (m.groupValues[1]) {
                "x", "X" -> TaskStatus.DONE
                "/" -> TaskStatus.DOING
                else -> TaskStatus.TODO
            }
            val due = m.groupValues[3].takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            if (m.groupValues[3].isNotEmpty() && due == null) return TaskLine(m.groupValues[2] + " $DUE " + m.groupValues[3], status)
            return TaskLine(m.groupValues[2], status, due)
        }
    }
}
