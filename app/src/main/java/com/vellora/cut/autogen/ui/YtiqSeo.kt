package com.vellora.cut.autogen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A video's SEO score (0–100) from its own title, description and tags — 11 clear checks, each with a short tip.
 * It is our own estimate (not YouTube's score); it works for any language.
 */
object YtiqSeo {

    data class Check(val name: String, val points: Int, val max: Int, val tip: String)
    data class Report(val score: Int, val checks: List<Check>)

    private val STOP = setOf(
        "the", "and", "for", "with", "your", "you", "how", "what", "this", "that", "from", "are", "was", "not", "but",
        "all", "can", "will", "best", "new", "video", "ke", "ki", "ka", "ko", "se", "mein", "hai", "aur", "ye", "wo",
        "kya", "kyun", "kaise", "کے", "کی", "کا", "کو", "سے", "میں", "ہے", "اور", "یہ", "وہ", "کیا", "کیسے"
    )

    private fun words(s: String): List<String> =
        Regex("[\\p{L}\\p{N}]+").findAll(s.lowercase()).map { it.value }.filter { it.length >= 3 && it !in STOP }.toList()

    fun analyze(title: String, description: String, tags: List<String>): Report {
        val t = title.trim()
        val d = description.trim()
        val tw = words(t).distinct()
        val checks = ArrayList<Check>()

        // 1. title length (15)
        val n = t.length
        checks += when {
            n in 30..70 -> Check("Title length", 15, 15, "")
            n in 20..29 -> Check("Title length", 8, 15, "Title is $n characters — aim for 30–70.")
            n in 71..100 -> Check("Title length", 8, 15, "Title is $n characters — about 70 shows fully in search.")
            n == 0 -> Check("Title length", 0, 15, "Add a title.")
            n < 20 -> Check("Title length", 0, 15, "Title is only $n characters — aim for 30–70.")
            else -> Check("Title length", 0, 15, "Title is over 100 characters.")
        }

        // 2. not spammy (10)
        val letters = t.filter { it.isLetter() }
        val upper = if (letters.length > 5) letters.count { it.isUpperCase() }.toDouble() / letters.length else 0.0
        val bangs = t.count { it == '!' }
        val emojis = t.count { Character.isHighSurrogate(it) } + t.count { it in '\u2600'..'\u27BF' }
        val problems = ArrayList<String>()
        var spam = 10
        if (upper > 0.6) { spam -= 5; problems += "too many CAPITALS" }
        if (bangs > 1) { spam -= 3; problems += "too many !" }
        if (emojis > 2) { spam -= 3; problems += "too many emojis" }
        checks += Check("Not spammy", maxOf(0, spam), 10, if (problems.isEmpty()) "" else "Title has " + problems.joinToString(", ") + ".")

        // 3. hook (5)
        val hook = t.any { it.isDigit() } || t.contains('?') || t.contains('؟') || t.contains(':') || t.contains('|')
        checks += Check("Title hook", if (hook) 5 else 0, 5, if (hook) "" else "Add a number, a question, or a ':' / '|' to make a hook.")

        // 4. description length (15)
        val dn = d.length
        checks += when {
            dn >= 250 -> Check("Description length", 15, 15, "")
            dn >= 100 -> Check("Description length", 8, 15, "Description is $dn characters — aim for 250 or more.")
            else -> Check("Description length", 0, 15, "Description is $dn characters — aim for 250 or more.")
        }

        // 5. title words in the first 150 characters of the description (10)
        val first = d.take(150).lowercase()
        val early = if (tw.isEmpty()) 0.0 else tw.count { it in first }.toDouble() / tw.size
        checks += when {
            early >= 0.5 -> Check("Keywords early", 10, 10, "")
            early >= 0.25 -> Check("Keywords early", 5, 10, "Use more of the title's words in the first 150 characters.")
            else -> Check("Keywords early", 0, 10, "Put the main title words in the first 150 characters of the description.")
        }

        // 6. hashtags (5)
        val hashtags = Regex("#[\\p{L}\\p{N}_]+").findAll(d).count()
        checks += when {
            hashtags in 1..5 -> Check("Hashtags", 5, 5, "")
            hashtags in 6..15 -> Check("Hashtags", 3, 5, "Use 3–5 hashtags.")
            hashtags > 15 -> Check("Hashtags", 0, 5, "YouTube ignores all hashtags when there are more than 15.")
            else -> Check("Hashtags", 0, 5, "Add 3–5 hashtags in the description.")
        }

        // 7. call to action or link (5)
        val dl = d.lowercase()
        val cta = listOf("subscribe", "http", "www.", "follow", "comment", "like", "سبسکرائب").any { it in dl }
        checks += Check("Call to action", if (cta) 5 else 0, 5, if (cta) "" else "Add a subscribe line or a link.")

        // 8. number of tags (10)
        val clean = tags.map { it.trim() }.filter { it.isNotEmpty() }
        checks += when (clean.size) {
            in 8..15 -> Check("Tags", 10, 10, "")
            in 4..7, in 16..25 -> Check("Tags", 5, 10, "Aim for 8–15 tags (now ${clean.size}).")
            else -> Check("Tags", 0, 10, "Aim for 8–15 tags (now ${clean.size}).")
        }

        // 9. tags match the title (10)
        val joined = clean.joinToString(" ").lowercase()
        val tagHits = tw.count { it in joined }
        checks += when {
            tagHits >= 2 || (tw.size < 2 && tagHits >= 1) -> Check("Tags match title", 10, 10, "")
            tagHits == 1 -> Check("Tags match title", 5, 10, "Add more of the title's words as tags.")
            else -> Check("Tags match title", 0, 10, "Add the title's main words as tags.")
        }

        // 10. tags are clean (5)
        val total = clean.sumOf { it.length } + maxOf(0, clean.size - 1)
        val duplicates = clean.size != clean.map { it.lowercase() }.distinct().size
        checks += Check(
            "Tags clean", if (total <= 500 && !duplicates) 5 else 0, 5,
            if (duplicates) "Remove duplicate tags." else if (total > 500) "Tags are over 500 characters." else ""
        )

        // 11. title words appear in the description (10)
        val inDesc = if (tw.isEmpty()) 0.0 else tw.count { it in dl }.toDouble() / tw.size
        checks += when {
            inDesc >= 0.5 -> Check("Title words in description", 10, 10, "")
            inDesc >= 0.25 -> Check("Title words in description", 5, 10, "Repeat more of the title's words in the description.")
            else -> Check("Title words in description", 0, 10, "The description does not use the title's words.")
        }

        return Report(checks.sumOf { it.points }, checks)
    }

    fun label(score: Int): String = when {
        score >= 80 -> "Strong"
        score >= 60 -> "Good"
        score >= 40 -> "Needs work"
        else -> "Weak"
    }

    fun color(score: Int): Color = when {
        score >= 80 -> Color(0xFF4CAF50)
        score >= 60 -> Color(0xFFFFC107)
        score >= 40 -> Color(0xFFFF9800)
        else -> Color(0xFFFF6B6B)
    }
}

/** The score with every check and what to fix, for the edit screen. */
@Composable
fun YtiqSeoCard(report: YtiqSeo.Report) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(YtCard)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "SEO score", color = YtMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(
                text = "${report.score}/100 · ${YtiqSeo.label(report.score)}",
                color = YtiqSeo.color(report.score), fontSize = 15.sp, fontWeight = FontWeight.Bold
            )
        }
        report.checks.forEach { c ->
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = if (c.points >= c.max) "✓" else if (c.points > 0) "•" else "✗",
                    color = if (c.points >= c.max) Color(0xFF4CAF50) else if (c.points > 0) Color(0xFFFFC107) else Color(0xFFFF6B6B),
                    fontSize = 13.sp, modifier = Modifier.width(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "${c.name}  ${c.points}/${c.max}", color = YtText, fontSize = 12.sp)
                    if (c.tip.isNotBlank()) Text(text = c.tip, color = YtMuted, fontSize = 11.sp)
                }
            }
        }
    }
}
