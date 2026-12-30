package io.nekohasekai.sfa.compose.util

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

object AnsiColorUtils {
    private val ansiRegex = Regex("\u001B\\[[;\\d]*m")

    private val logRed = Color(0xFFFF2158)
    private val logGreen = Color(0xFF2ECC71)
    private val logYellow = Color(0xFFE5E500)
    private val logBlue = Color(0xFF3498DB)
    private val logPurple = Color(0xFF9B59B6)
    private val logBlueLight = Color(0xFF5DADE2)
    private val logWhite = Color(0xFFECF0F1)

    private val basicColors =
        listOf(Color.Black, logRed, logGreen, logYellow, logBlue, logPurple, logBlueLight, logWhite)

    fun ansiToAnnotatedString(text: String): AnnotatedString {
        val cleanText = stripAnsi(text)
        val matches = ansiRegex.findAll(text).toList()

        if (matches.isEmpty()) {
            return AnnotatedString(cleanText)
        }

        return buildAnnotatedString {
            append(cleanText)

            var currentStyle: SpanStyle? = null
            var currentStart = 0
            var offset = 0

            matches.forEach { match ->
                val code = match.value
                val codeStart = match.range.first - offset
                val decoration = parseAnsiCode(code)

                if (decoration == null) {
                    // Reset code
                    if (currentStyle != null && currentStart < codeStart) {
                        addStyle(currentStyle!!, currentStart, codeStart)
                    }
                    currentStyle = null
                    currentStart = codeStart
                } else {
                    // Apply previous style if exists
                    if (currentStyle != null && currentStart < codeStart) {
                        addStyle(currentStyle!!, currentStart, codeStart)
                    }
                    currentStyle = decoration
                    currentStart = codeStart
                }

                offset += code.length
            }

            // Apply remaining style
            if (currentStyle != null && currentStart < cleanText.length) {
                addStyle(currentStyle!!, currentStart, cleanText.length)
            }
        }
    }

    fun stripAnsi(text: String): String = text.replace(ansiRegex, "")

    private fun parseAnsiCode(code: String): SpanStyle? {
        val colorCodes = code.substringAfter('[').substringBefore('m').split(';')

        var color: Color? = null
        var fontWeight: FontWeight? = null
        var fontStyle: FontStyle? = null
        var textDecoration: TextDecoration? = null

        var index = 0
        while (index < colorCodes.size) {
            when (val codeStr = colorCodes[index]) {
                "0" -> return null // Reset
                "1" -> fontWeight = FontWeight.Bold
                "3" -> fontStyle = FontStyle.Italic
                "4" -> textDecoration = TextDecoration.Underline
                "30", "31", "32", "33", "34", "35", "36", "37" -> color = basicColors[codeStr.toInt() - 30]
                "38" -> if (index + 2 < colorCodes.size && colorCodes[index + 1] == "5") {
                    colorCodes[index + 2].toUByteOrNull()?.let { color = indexedColor(it.toInt()) }
                    index += 2
                }
            }
            index++
        }

        return if (color != null || fontWeight != null || fontStyle != null || textDecoration != null) {
            SpanStyle(
                color = color ?: Color.Unspecified,
                fontWeight = fontWeight,
                fontStyle = fontStyle,
                textDecoration = textDecoration,
            )
        } else {
            null
        }
    }

    private fun indexedColor(index: Int): Color = when (index) {
        in 0..15 -> basicColors[index % 8]
        in 16..231 -> {
            val value = index - 16
            Color(
                red = value / 36 * 51,
                green = value / 6 % 6 * 51,
                blue = value % 6 * 51,
            )
        }
        else -> {
            val gray = 8 + (index - 232) * 10
            Color(red = gray, green = gray, blue = gray)
        }
    }
}
