package com.clickwheel.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

/** Texture painted over the body gradient. */
enum class Pattern { NONE, BRUSHED, WOOD, CIRCUIT, WAVES, LICHEN, CRACKS, DUNES, VEINS, CARBON, GRID, HEX }

/** Everything the little screen needs to know about colours and type. */
data class LcdPalette(
    val bg: Color,
    val text: Color,
    val sub: Color,
    val headTop: Color,
    val headBottom: Color,
    val headLine: Color,
    val headText: Color,
    val selTop: Color,
    val selBottom: Color,
    val selText: Color,
    val section: Color,
    val barTrack: Color,
    val barTop: Color,
    val barBottom: Color,
    val link: Color,
    val battery: Color,
    val font: FontFamily = FontFamily.Default,
    val scanlines: Boolean = false,
)

/** A complete player finish: body, wheel and screen. */
data class Skin(
    val id: String,
    val name: String,
    val blurb: String,
    val bodyTop: Color,
    val bodyBottom: Color,
    val pattern: Pattern,
    val patternColor: Color,
    val wheelTop: Color,
    val wheelBottom: Color,
    val wheelBorder: Color,
    val label: Color,
    val centerTop: Color,
    val centerBottom: Color,
    val centerBorder: Color,
    val bezel: Color,
    /** Dark bodies get light status-bar icons. */
    val darkBody: Boolean,
    val lcd: LcdPalette,
    val shell: Shell = Shell.WHEEL,
)

private val ClassicLcd = LcdPalette(
    bg = Color(0xFFFFFFFF), text = Color(0xFF111111), sub = Color(0xFF6E6E73),
    headTop = Color(0xFFFAFAFA), headBottom = Color(0xFFCDD0D5), headLine = Color(0xFF8A8D93), headText = Color(0xFF111111),
    selTop = Color(0xFF7DB9F6), selBottom = Color(0xFF2565CC), selText = Color.White,
    section = Color(0xFFE9EBEF), barTrack = Color(0xFFDADBDF), barTop = Color(0xFF93C8FA), barBottom = Color(0xFF2E74D4),
    link = Color(0xFF1E5FC2), battery = Color(0xFF4CBB47),
)

private fun classicWith(selTop: Color, selBottom: Color, link: Color) =
    ClassicLcd.copy(selTop = selTop, selBottom = selBottom, barTop = selTop, barBottom = selBottom, link = link)

private val AmberLcd = LcdPalette(
    bg = Color(0xFF120C05), text = Color(0xFFFFB547), sub = Color(0xFFB07A2A),
    headTop = Color(0xFF2A1C0C), headBottom = Color(0xFF1A1006), headLine = Color(0xFF5A3A12), headText = Color(0xFFFFB547),
    selTop = Color(0xFFFFC566), selBottom = Color(0xFFE08E16), selText = Color(0xFF1A0F00),
    section = Color(0xFF2A1C0C), barTrack = Color(0xFF2A1C0C), barTop = Color(0xFFFFC966), barBottom = Color(0xFFE08E16),
    link = Color(0xFFFFC566), battery = Color(0xFFFFB547), font = FontFamily.Monospace,
)

private val PocketLcd = LcdPalette(
    bg = Color(0xFF9BBC0F), text = Color(0xFF0F380F), sub = Color(0xFF306230),
    headTop = Color(0xFF8BAC0F), headBottom = Color(0xFF7C9C0F), headLine = Color(0xFF306230), headText = Color(0xFF0F380F),
    selTop = Color(0xFF306230), selBottom = Color(0xFF0F380F), selText = Color(0xFF9BBC0F),
    section = Color(0xFF8BAC0F), barTrack = Color(0xFF8BAC0F), barTop = Color(0xFF306230), barBottom = Color(0xFF0F380F),
    link = Color(0xFF0F380F), battery = Color(0xFF306230), font = FontFamily.Monospace,
)

private val PhosphorLcd = LcdPalette(
    bg = Color(0xFF031A0C), text = Color(0xFF39FF88), sub = Color(0xFF1FA35A),
    headTop = Color(0xFF062B15), headBottom = Color(0xFF031A0C), headLine = Color(0xFF0E5C2E), headText = Color(0xFF39FF88),
    selTop = Color(0xFF5CFFA0), selBottom = Color(0xFF1FCB6A), selText = Color(0xFF021108),
    section = Color(0xFF062B15), barTrack = Color(0xFF062B15), barTop = Color(0xFF5CFFA0), barBottom = Color(0xFF1FCB6A),
    link = Color(0xFF5CFFA0), battery = Color(0xFF39FF88), font = FontFamily.Monospace, scanlines = true,
)

private val VfdLcd = LcdPalette(
    bg = Color(0xFF04121A), text = Color(0xFF5FE3FF), sub = Color(0xFF2A9BB8),
    headTop = Color(0xFF082331), headBottom = Color(0xFF04121A), headLine = Color(0xFF13506A), headText = Color(0xFF5FE3FF),
    selTop = Color(0xFF8BEEFF), selBottom = Color(0xFF1FA8D0), selText = Color(0xFF001018),
    section = Color(0xFF082331), barTrack = Color(0xFF082331), barTop = Color(0xFF8BEEFF), barBottom = Color(0xFF1FA8D0),
    link = Color(0xFF8BEEFF), battery = Color(0xFF5FE3FF), font = FontFamily.Monospace,
)

private val SageLcd = LcdPalette(
    bg = Color(0xFFD7E8D0), text = Color(0xFF22331E), sub = Color(0xFF4C6446),
    headTop = Color(0xFFC9DCC1), headBottom = Color(0xFFB7CDAE), headLine = Color(0xFF4C6446), headText = Color(0xFF22331E),
    selTop = Color(0xFF4F7246), selBottom = Color(0xFF22331E), selText = Color(0xFFD7E8D0),
    section = Color(0xFFC9DCC1), barTrack = Color(0xFFC9DCC1), barTop = Color(0xFF4F7246), barBottom = Color(0xFF22331E),
    link = Color(0xFF22331E), battery = Color(0xFF4F7246), font = FontFamily.Monospace,
)

private val PaperLcd = LcdPalette(
    bg = Color(0xFFF2EAD3), text = Color(0xFF2A2418), sub = Color(0xFF7A6E58),
    headTop = Color(0xFFE7DCC0), headBottom = Color(0xFFD8CBA8), headLine = Color(0xFFA89A7A), headText = Color(0xFF2A2418),
    selTop = Color(0xFFF07C46), selBottom = Color(0xFFB8461A), selText = Color(0xFFFFF8EC),
    section = Color(0xFFE7DCC0), barTrack = Color(0xFFE0D5B8), barTop = Color(0xFFF07C46), barBottom = Color(0xFFB8461A),
    link = Color(0xFFB8461A), battery = Color(0xFF4E8F3A), font = FontFamily.Monospace,
)

private fun screen(
    bg: Long, text: Long, sub: Long, head: Long, line: Long, selTop: Long, selBottom: Long, selText: Long,
    font: FontFamily = FontFamily.Default,
) = LcdPalette(
    bg = Color(bg), text = Color(text), sub = Color(sub),
    headTop = Color(head), headBottom = Color(bg), headLine = Color(line), headText = Color(text),
    selTop = Color(selTop), selBottom = Color(selBottom), selText = Color(selText),
    section = Color(head), barTrack = Color(head), barTop = Color(selTop), barBottom = Color(selBottom),
    link = Color(selTop), battery = Color(text), font = font,
)

private val LagoonLcd = screen(0xFF04232B, 0xFFBDF4EC, 0xFF5FB3AA, 0xFF0A3540, 0xFF1C6670, 0xFF8FF0E0, 0xFF2FB8A6, 0xFF02171C)
private val FernLcd = screen(0xFFEEF2E2, 0xFF223018, 0xFF5D6E4E, 0xFFDDE5CC, 0xFF8EA078, 0xFF7FA35A, 0xFF4A6B30, 0xFFF4F8EA, FontFamily.Serif)
private val SlateLcd = screen(0xFFE6E4DE, 0xFF2A2B2C, 0xFF6C6A66, 0xFFD6D3CB, 0xFF9C9890, 0xFF7C8A96, 0xFF4E5C68, 0xFFF2F1EE)
private val EmberLcd = screen(0xFF120706, 0xFFFFB27A, 0xFFB0603A, 0xFF22100C, 0xFF5A2414, 0xFFFF9A4D, 0xFFD2451C, 0xFF1A0702, FontFamily.Monospace)
private val SandLcd = screen(0xFFF7EEDC, 0xFF3B2A18, 0xFF8A7256, 0xFFEEDFC2, 0xFFC2A67E, 0xFFE3A25C, 0xFFB86B2E, 0xFFFFF8EC, FontFamily.Serif)

// ---- high tech ----
private val IceLcd = screen(0xFF050B10, 0xFFD8F3FF, 0xFF6F93A6, 0xFF0B1820, 0xFF1D3644, 0xFF7FD8FF, 0xFF1E8FD0, 0xFF02121C)
private val ConsoleLcd = screen(0xFF0E0F11, 0xFFF2F2F0, 0xFF8C8F94, 0xFF1A1C1F, 0xFF34373C, 0xFFFFA43A, 0xFFE26A0E, 0xFF140A02)
private val NeonLcd = screen(0xFF07040E, 0xFFE9DCFF, 0xFF8C78B8, 0xFF130B24, 0xFF2E1D52, 0xFFC08BFF, 0xFF7A3CE8, 0xFF0A0418)

val SKINS = listOf(
    // ---- high tech ----
    Skin(
        "carbon", "Carbon", "Carbon-fibre weave, black knob, ice-blue display",
        Color(0xFF26292D), Color(0xFF0F1113), Pattern.CARBON, Color(0x22FFFFFF),
        Color(0xFF3A3E44), Color(0xFF0D0E10), Color(0xFF59C8FF), Color(0xFF9FB4C2),
        Color(0xFF30343A), Color(0xFF15171A), Color(0xFF59C8FF), Color(0xFF020304), true, IceLcd, Shell.KNOB,
    ),
    Skin(
        "studio", "Studio Rack", "Anodised gunmetal, fine grid, amber meters",
        Color(0xFF3B3E43), Color(0xFF1C1E21), Pattern.GRID, Color(0x14FFFFFF),
        Color(0xFFD9DBDE), Color(0xFF7A7D82), Color(0xFF2A2C30), Color(0xFFB8BBC0),
        Color(0xFFE4E6E9), Color(0xFFA5A8AD), Color(0xFF55585D), Color(0xFF08090A), true, ConsoleLcd, Shell.KNOB,
    ),
    Skin(
        "obsidian", "Obsidian", "Black glass, faint hex mesh, violet glow",
        Color(0xFF15121C), Color(0xFF050407), Pattern.HEX, Color(0x1FB48CFF),
        Color(0xFF2A2433), Color(0xFF0B090F), Color(0xFFA66CFF), Color(0xFFB9A8D6),
        Color(0xFF221D2A), Color(0xFF0E0B13), Color(0xFFA66CFF), Color(0xFF020104), true, NeonLcd, Shell.KNOB,
    ),
    // ---- organic ----
    Skin(
        "fern", "Fiddlehead", "Turn a curled fern; seed-pod keys",
        Color(0xFFD9DEC4), Color(0xFFA9B58E), Pattern.VEINS, Color(0x2A3E5A2A),
        Color(0xFFF3F1E2), Color(0xFFCCD2B4), Color(0xFF7D8C62), Color(0xFF2C3A20),
        Color(0xFF8DB462), Color(0xFF3F6528), Color(0xFF2B4519), Color(0xFF2C3A20), false, FernLcd, Shell.FERN,
    ),
)

fun skinById(id: String): Skin = SKINS.firstOrNull { it.id == id } ?: SKINS[0]

/** The current screen palette. Backed by Compose state, so changing skins recomposes the screen. */
object Lcd {
    var palette by mutableStateOf(ClassicLcd)
    val bg get() = palette.bg
    val text get() = palette.text
    val sub get() = palette.sub
    val headTop get() = palette.headTop
    val headBottom get() = palette.headBottom
    val headLine get() = palette.headLine
    val headText get() = palette.headText
    val selTop get() = palette.selTop
    val selBottom get() = palette.selBottom
    val selText get() = palette.selText
    val section get() = palette.section
    val barTrack get() = palette.barTrack
    val barTop get() = palette.barTop
    val barBottom get() = palette.barBottom
    val link get() = palette.link
    val battery get() = palette.battery
    val font get() = palette.font
    val scanlines get() = palette.scanlines
}
