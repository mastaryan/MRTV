package com.ipvio.stream

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp

/**
 * MR TV 2 (2.0.8): which sport a Live TV sports category is about, from its NAME, for the small icon in the
 * Live TV category list. Reuses the sport rules of the Sports hub ([SportLogic.CATS]); anything else gets a
 * neutral trophy instead of the American football. Only the Live TV category icon uses this.
 */
object SportCatKind {
    const val FOOTBALL = "football"      // American football (the existing football look)
    const val BASKETBALL = "basketball"
    const val HOCKEY = "hockey"
    const val BASEBALL = "baseball"
    const val SOCCER = "soccer"
    const val GOLF = "golf"
    const val TENNIS = "tennis"
    const val FIGHT = "fight"
    const val RACING = "racing"
    const val OTHER = "sports"           // neutral: trophy

    val ALL = listOf(FOOTBALL, BASKETBALL, HOCKEY, BASEBALL, SOCCER, GOLF, TENNIS, FIGHT, RACING, OTHER)

    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    // Additions to the Sports hub rules (only for category names)
    private val SOFTBALL = rx("""\b(softball|ncaa\s?baseball|college\s?baseball)\b""")
    private val EPL = rx("""\b(epl|ucl|uefa|fifa|mls\s?season\s?pass)\b""")
    private val HOCKEY_EXTRA = rx("""\b(hockey|ahl|ncaa\s?hockey)\b""")
    // A bare "Football" category from a US provider ("USA | Football") is American football
    private val US_TAG = rx("""^\s*[\[(|]?\s*(us|usa)\s*[\])|:\-–]""")
    private val SOCCER_WORDS = rx("""\b(soccer|futbol|fútbol|calcio|league|liga|lig|cup|copa|epl|uefa|fifa|premier|bundesliga|serie|ligue|mls|uk|eng|europe|euro)\b""")
    private val FOOTBALL_WORD = rx("""\bfootball\b""")

    /** Sport of a category name, one of [ALL]. */
    fun of(name: String): String {
        if (name.isBlank()) return OTHER
        if (SOFTBALL.containsMatchIn(name)) return BASEBALL
        val i = SportLogic.CATS.indexOfFirst { it.re.containsMatchIn(name) }
        val kind = when (SportLogic.catName(i)) {
            "American Football", "College Football" -> FOOTBALL
            "College-Basketball", "Basketball" -> BASKETBALL
            "Eishockey" -> HOCKEY
            "Baseball" -> BASEBALL
            "Fußball" -> if (FOOTBALL_WORD.containsMatchIn(name) && US_TAG.containsMatchIn(name) && !SOCCER_WORDS.containsMatchIn(name)) FOOTBALL else SOCCER
            "Tennis" -> TENNIS
            "Golf" -> GOLF
            "Kampfsport" -> FIGHT
            "Motorsport" -> RACING
            else -> null
        }
        return kind ?: when {
            HOCKEY_EXTRA.containsMatchIn(name) -> HOCKEY
            EPL.containsMatchIn(name) -> SOCCER
            else -> OTHER
        }
    }
}

/** Outline icon of a sport ([SportCatKind]), same line style as [CatTopicIcon]. American football = sidebar Sport icon. */
@Composable
fun SportCatIcon(kind: String, tint: Color, size: Dp) {
    if (kind == SportCatKind.FOOTBALL) { MenuIcon(10, tint, Modifier.size(size)); return }
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val sw = Stroke(width = maxOf(1.3f * density, s * 0.09f), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = sw.width
        fun o(x: Float, y: Float) = Offset(x * s, y * s)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, sw2: Float = w) = drawLine(tint, o(x1, y1), o(x2, y2), strokeWidth = sw2, cap = StrokeCap.Round)
        fun ring(cx: Float, cy: Float, r: Float) = drawCircle(tint, radius = r * s, center = o(cx, cy), style = sw)
        when (kind) {
            SportCatKind.BASKETBALL -> { // ball with the four seams
                ring(.5f, .5f, .4f)
                line(.5f, .1f, .5f, .9f); line(.1f, .5f, .9f, .5f)
                drawArc(tint, -52f, 104f, false, topLeft = o(-.54f, .06f), size = Size(.88f * s, .88f * s), style = sw)
                drawArc(tint, 128f, 104f, false, topLeft = o(.66f, .06f), size = Size(.88f * s, .88f * s), style = sw)
            }
            SportCatKind.HOCKEY -> { // stick with blade and a puck
                val p = Path().apply { moveTo(.62f * s, .1f * s); lineTo(.34f * s, .76f * s); quadraticTo(.3f * s, .84f * s, .2f * s, .84f * s); lineTo(.1f * s, .84f * s) }
                drawPath(p, tint, style = sw)
                drawOval(tint, topLeft = o(.56f, .7f), size = Size(.32f * s, .16f * s), style = sw)
            }
            SportCatKind.BASEBALL -> { // ball with two curved seams
                ring(.5f, .5f, .4f)
                drawArc(tint, -50f, 100f, false, topLeft = o(-.26f, .2f), size = Size(.6f * s, .6f * s), style = sw)
                drawArc(tint, 130f, 100f, false, topLeft = o(.66f, .2f), size = Size(.6f * s, .6f * s), style = sw)
            }
            SportCatKind.SOCCER -> { // ball with the center pentagon and spokes
                ring(.5f, .5f, .4f)
                val pts = (0 until 5).map { k -> val a = Math.toRadians(-90.0 + 72 * k); Pair(.5f + .17f * Math.cos(a).toFloat(), .5f + .17f * Math.sin(a).toFloat()) }
                val p = Path().apply { pts.forEachIndexed { k, (x, y) -> if (k == 0) moveTo(x * s, y * s) else lineTo(x * s, y * s) }; close() }
                drawPath(p, tint)
                pts.forEach { (x, y) -> line(x, y, .5f + (x - .5f) * 2.3f, .5f + (y - .5f) * 2.3f, w * .8f) }
            }
            SportCatKind.GOLF -> { // flag on the green and the ball
                line(.34f, .1f, .34f, .82f)
                val f = Path().apply { moveTo(.34f * s, .12f * s); lineTo(.8f * s, .26f * s); lineTo(.34f * s, .4f * s); close() }
                drawPath(f, tint, style = sw)
                drawOval(tint, topLeft = o(.12f, .76f), size = Size(.44f * s, .14f * s), style = sw)
                drawCircle(tint, radius = .07f * s, center = o(.74f, .78f))
            }
            SportCatKind.TENNIS -> { // racket with strings and a ball
                rotate(-35f, o(.5f, .5f)) {
                    drawOval(tint, topLeft = o(.3f, .04f), size = Size(.4f * s, .5f * s), style = sw)
                    line(.5f, .54f, .5f, .96f)
                    line(.5f, .1f, .5f, .48f, w * .6f); line(.34f, .29f, .66f, .29f, w * .6f)
                }
                drawCircle(tint, radius = .08f * s, center = o(.8f, .8f))
            }
            SportCatKind.FIGHT -> { // boxing glove
                val g = Path().apply {
                    moveTo(.3f * s, .62f * s); lineTo(.24f * s, .36f * s)
                    cubicTo(.2f * s, .1f * s, .78f * s, .06f * s, .8f * s, .34f * s)
                    cubicTo(.82f * s, .5f * s, .76f * s, .6f * s, .7f * s, .62f * s); close()
                }
                drawPath(g, tint, style = sw)
                drawRoundRect(tint, topLeft = o(.3f, .62f), size = Size(.4f * s, .24f * s), cornerRadius = CornerRadius(.04f * s), style = sw)
                val t = Path().apply { moveTo(.24f * s, .42f * s); quadraticTo(.42f * s, .4f * s, .46f * s, .52f * s) }
                drawPath(t, tint, style = sw)
            }
            SportCatKind.RACING -> { // checkered flag
                line(.18f, .1f, .18f, .92f)
                drawRect(tint, topLeft = o(.18f, .14f), size = Size(.66f * s, .44f * s), style = sw)
                val c = .22f
                for (r in 0..1) for (k in 0..2) if ((r + k) % 2 == 0) drawRect(tint, topLeft = o(.18f + k * c, .14f + r * c), size = Size(c * s, c * s))
            }
            else -> { // trophy
                val cup = Path().apply {
                    moveTo(.28f * s, .14f * s); lineTo(.72f * s, .14f * s); lineTo(.72f * s, .34f * s)
                    cubicTo(.72f * s, .58f * s, .28f * s, .58f * s, .28f * s, .34f * s); close()
                }
                drawPath(cup, tint, style = sw)
                drawArc(tint, 90f, 180f, false, topLeft = o(.12f, .2f), size = Size(.2f * s, .2f * s), style = sw)
                drawArc(tint, -90f, 180f, false, topLeft = o(.68f, .2f), size = Size(.2f * s, .2f * s), style = sw)
                line(.5f, .54f, .5f, .74f)
                line(.32f, .86f, .68f, .86f); line(.38f, .74f, .62f, .74f)
            }
        }
    }
}
