package app.pixie.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Eigene Linien-Icons im 24er-Raster, damit die App überall gleich aussieht. */
enum class PIcon(val d: String) {
    Chat("M21 12a8 8 0 0 1-11.6 7.1L4 20.5l1.4-4.7A8 8 0 1 1 21 12Z"),
    List("M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01"),
    Sparkles("M12 3c.6 4.8 3.8 8.4 9 9-5.2.6-8.4 4.2-9 9-.6-4.8-3.8-8.4-9-9 5.2-.6 8.4-4.2 9-9Z"),
    Sliders("M3 6h9M16 6h5M3 12h3M10 12h11M3 18h13M20 18h1M14 4a2 2 0 1 0 0 4 2 2 0 1 0 0-4ZM8 10a2 2 0 1 0 0 4 2 2 0 1 0 0-4ZM18 16a2 2 0 1 0 0 4 2 2 0 1 0 0-4Z"),
    Plus("M12 5v14M5 12h14"),
    Mic("M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3ZM5 11a7 7 0 0 0 14 0M12 18v3"),
    ArrowUp("M12 19V5M5 12l7-7 7 7"),
    ArrowDown("M12 5v14M5 12l7 7 7-7"),
    Stop("M8 8h8v8H8Z"),
    Check("M5 12.5l4.5 4.5L19 7.5"),
    ChevronRight("M9 5l7 7-7 7"),
    ChevronLeft("M15 5l-7 7 7 7"),
    ChevronDown("M5 9l7 7 7-7"),
    Close("M6 6l12 12M18 6L6 18"),
    Copy("M9 9h11v11H9ZM5 15V4h11"),
    Trash("M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"),
    Lock("M6 11h12v9H6ZM8 11V8a4 4 0 0 1 8 0v3"),
    Edit("M4 20h4L19 9l-4-4L4 16v4ZM13.5 6.5l4 4"),
    Download("M12 4v11M7 10l5 5 5-5M5 20h14"),
    Upload("M12 15V4M7 9l5-5 5 5M5 20h14"),
    Bulb("M9 18h6M10 21h4M12 3a6 6 0 0 0-3.5 10.9c.6.5 1 1.2 1 2.1h5c0-.9.4-1.6 1-2.1A6 6 0 0 0 12 3Z"),
    Cloud("M7 18a4 4 0 0 1-.6-7.9 6 6 0 0 1 11.5 1.4A3.3 3.3 0 0 1 17.5 18Z"),
    Phone("M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1ZM11 18h2"),
    Refresh("M20 11a8 8 0 1 0-2.3 5.7M20 5v6h-6"),
    More("M5 12h.01M12 12h.01M19 12h.01"),
    Link("M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1"),
    Tasks("M4 6.5l1.8 1.8L9 5M4 14l1.8 1.8L9 12.5M13 7h8M13 14h8"),
    Grid("M4 4h6v6H4ZM14 4h6v6h-6ZM4 14h6v6H4ZM14 14h6v6h-6Z"),
    Heart("M12 21s-7-4.4-9-9a5 5 0 0 1 9-3 5 5 0 0 1 9 3c-2 4.6-9 9-9 9Z"),
    Folder("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2Z"),
    Note("M6 3h9l4 4v14H6ZM14 3v5h5M9 13h7M9 17h5"),
    Search("M11 4a7 7 0 1 0 0 14 7 7 0 1 0 0-14ZM20 20l-4-4"),
    Calc("M6 3h12v18H6ZM9 7h6M9 12h.01M12 12h.01M15 12h.01M9 16h.01M12 16h.01M15 16h.01"),
    Clock("M12 4a8 8 0 1 0 0 16 8 8 0 1 0 0-16ZM12 8v4l3 2"),
    Repeat("M17 2l3 3-3 3M4 11V9a4 4 0 0 1 4-4h12M7 22l-3-3 3-3M20 13v2a4 4 0 0 1-4 4H4"),
    Shield("M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6ZM8.5 12l2.5 2.5L16 9.5"),
    Camera("M4 8h3l2-3h6l2 3h3v11H4ZM12 11a3.5 3.5 0 1 0 0 7 3.5 3.5 0 1 0 0-7Z"),
    Image("M4 5h16v14H4ZM4 16l5-5 4 4 3-3 4 4M15 9h.01"),
    File("M6 3h9l4 4v14H6ZM14 3v5h5"),
    Speaker("M4 10v4h4l5 4V6L8 10ZM16 9a4 4 0 0 1 0 6M18.5 6.5a8 8 0 0 1 0 11"),
    Eye("M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12ZM12 9a3 3 0 1 0 0 6 3 3 0 1 0 0-6Z"),
    Info("M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18ZM12 11v5M12 8h.01"),
}

@Composable
fun PIconView(icon: PIcon, tint: Color, modifier: Modifier = Modifier, size: Dp = 22.dp, strokeWidth: Float = 1.75f) {
    val path = remember(icon) { PathParser().parsePathString(icon.d).toPath() }
    Canvas(modifier.size(size)) {
        val s = this.size.width / 24f
        val p = androidx.compose.ui.graphics.Path().apply {
            addPath(path)
            transform(Matrix().apply { scale(s, s) })
        }
        drawPath(
            p, tint,
            style = Stroke(width = strokeWidth * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}


