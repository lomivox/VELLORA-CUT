package com.vellora.cut.autogen.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vellora.cut.autogen.memory.ChannelMemory

/** Subscribers and views over time. The app saves one snapshot a day, so the graph grows from the day you connect. */
@Composable
fun YtiqGrowthScreen() {
    var days by remember { mutableStateOf(30) }
    val points = remember(days) { ChannelMemory.growth(days) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(text = "Growth", color = YtText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(7, 30, 90).forEach { d ->
                val selected = d == days
                Text(
                    text = "$d days",
                    color = YtText,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (selected) YtAccent else YtCard)
                        .clickable { days = d }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        if (points.size < 2) {
            Text(
                text = "Not enough data yet. The app saves your numbers once a day — the graph appears after the second day.",
                color = YtMuted, fontSize = 14.sp
            )
        } else {
            val subs = points.filter { it.subs >= 0 }
            if (subs.size >= 2) {
                MetricCard("Subscribers", subs.map { it.subs }, subs.first().date, Color(0xFF4CAF50))
                Spacer(modifier = Modifier.height(14.dp))
            }
            MetricCard("Views", points.map { it.views }, points.first().date, Color(0xFF64B5F6))
            Spacer(modifier = Modifier.height(14.dp))
            MetricCard("Videos", points.map { it.videos }, points.first().date, Color(0xFFFFC107))
        }
    }
}

@Composable
private fun MetricCard(title: String, values: List<Long>, startDate: String, color: Color) {
    val first = values.first()
    val last = values.last()
    val delta = last - first
    val percent = if (first > 0) delta * 100.0 / first else null
    val deltaColor = if (delta >= 0) Color(0xFF4CAF50) else Color(0xFFFF6B6B)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(YtCard)
            .padding(16.dp)
    ) {
        Text(text = title, color = YtMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text(text = formatCount(last), color = YtText, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        val change = (if (delta >= 0) "+" else "") + formatCount(delta) +
            (percent?.let { " (" + (if (it >= 0) "+" else "") + String.format(java.util.Locale.US, "%.1f", it) + "%)" } ?: "")
        Text(text = "$change since ${startDate.drop(5)}", color = deltaColor, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(10.dp))
        LineChart(values, color, Modifier.fillMaxWidth().height(110.dp))
    }
}

@Composable
private fun LineChart(values: List<Long>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (values.size < 2) return@Canvas
        val min = values.minOrNull() ?: 0L
        val max = values.maxOrNull() ?: 0L
        val span = (max - min).toFloat()
        val pad = 8f
        val w = size.width
        val h = size.height
        fun x(i: Int) = pad + (w - 2 * pad) * i / (values.size - 1)
        fun y(v: Long) = if (span <= 0f) h / 2 else pad + (h - 2 * pad) * (1f - (v - min).toFloat() / span)

        val line = Path()
        values.forEachIndexed { i, v -> if (i == 0) line.moveTo(x(i), y(v)) else line.lineTo(x(i), y(v)) }
        val area = Path().apply {
            addPath(line)
            lineTo(x(values.lastIndex), h)
            lineTo(x(0), h)
            close()
        }
        drawPath(area, color.copy(alpha = 0.12f))
        drawPath(line, color, style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, 7f, Offset(x(values.lastIndex), y(values.last())))
    }
}
