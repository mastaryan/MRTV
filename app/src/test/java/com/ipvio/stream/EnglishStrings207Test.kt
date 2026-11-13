package com.ipvio.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * MR TV 2 (2.0.7): MR TV users run the app in English, so every German UI text must come out in English.
 *  1. The UI texts added in 2.0.7 (phases 1–3) and the texts built at runtime are checked one by one.
 *  2. Every row of DictMrtv has an English column and matching placeholders.
 *  3. Guard for the future: the app code is scanned for German-looking string literals without an English
 *     translation; anything not in the known list (old upstream fragments, regex words, mostly not UI) fails.
 */
class EnglishStrings207Test {
    private val en = 1
    /** Letters/quotes that only German uses (“ alone is also an English quote). */
    private val german = Regex("[äöüßÄÖÜ„]")

    @Before fun load() {
        I18nCore.load(DictA, DictB, DictC, DictD, DictE, DictF, DictG, DictH, DictI, DictJ, DictK, DictMrtv, com.ipvio.stream.locals.DictLocals)
    }

    private fun english(s: String): String = I18nCore.translate(s, en)

    private val phaseTexts = listOf(
        "Zusatzbild nicht abspielbar",
        "Dein Zugang erlaubt nicht so viele Sender gleichzeitig. Schließe ein Bild oder wähle die Ansicht mit zwei Bildern.",
        "Was läuft gerade",
        "Die laufenden Sendungen deiner Lieblingssender mit Fortschritt",
        "Serien",
        "Filme",
        "Sender ausgeblendet",
        "Sender wieder eingeblendet",
        "Sender einblenden",
        "Sender ausblenden",
        "Diesen Sender ausblenden?",
        "Er verschwindet aus „Alle Sender“, dem TV-Guide und der Suche. In seiner Kategorie bleibt er abgeblendet und lässt sich dort oder in den Einstellungen wieder einblenden.",
        "Zwei gleich groß",
        "Einer groß, einer klein",
        "Vier (2 × 2)",
        "Alle Sender",
        "Das Portal hat keine Abspiel-Adresse geliefert. Später erneut versuchen.",
        "Verbindung unterbrochen. Bitte erneut versuchen.",
        "Kategorien",
        "Zurück",
        "Folge",
        "Karte „Als Nächstes“",
        "Zeigt in den letzten 30 Sekunden einer Folge die nächste Folge mit Countdown. Aus: nur der kleine Knopf „Nächste Folge“.",
        "Ausgeblendete Sender",
        "Ausgeblendete Sender fehlen in „Alle Sender“, im TV-Guide und in der Suche. In ihrer Kategorie bleiben sie abgeblendet sichtbar. Gilt nur für dieses Gerät.",
        "Noch keine Sender ausgeblendet. Auf einem Sender OK gedrückt halten (am Handy: lange tippen) und „Sender ausblenden“ wählen.",
        "Wieder einblenden",
        "Alle einblenden",
        "Dein Team spielt gleich",
        "Du hast noch keine Teams gemerkt. Unter „Meine Teams“ kannst du Teams merken.",
        "Teamsender",
        "Als Nächstes",
        "OK = Jetzt ansehen · Zurück = Ausblenden",
        "Dein Spiel beginnt",
        "Kein passender Sender gefunden",
        "Ansehen",
        "Schließen",
        "Verbindungslimit erreicht",
        "Mehrfachansicht",
        "OK = Ton hierher, OK lange = Sender wechseln"
    )

    @Test fun phaseTextsAreEnglish() {
        val bad = phaseTexts.filter { val e = english(it); e == it || german.containsMatchIn(e) }.map { it + "  →  " + english(it) }
        assertTrue("untranslated:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun exampleSettingReadsUpNextCard() {
        assertEquals("Up next card", english("Karte „Als Nächstes“"))
        assertEquals("What's on now", english("Was läuft gerade"))
        assertEquals("Hide channel", english("Sender ausblenden"))
    }

    @Test fun runtimeTextsAreEnglish() {
        val samples = listOf(
            "Verbindung unterbrochen – neuer Versuch (2/3)",
            "Verbindung hängt – neuer Versuch (1/2)",
            "Filme · Kategorien",
            "Serien · Kategorien",
            "Als Nächstes · 12 s",
        )
        val bad = samples.filter { val e = english(it); e == it || german.containsMatchIn(e) }.map { it + "  →  " + english(it) }
        assertTrue("untranslated:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun dictMrtvRowsHaveEnglishAndPlaceholders() {
        val ph = Regex("""\{#?(\d)\}""")
        val bad = ArrayList<String>()
        for (line in DictMrtv.lineSequence()) {
            if (line.isBlank() || line.startsWith("#") || !line.contains('¦')) continue
            val c = line.split('¦')
            if (c.size < 2 || c[1].isBlank()) { bad.add("no English: " + c[0]); continue }
            val de = ph.findAll(c[0]).map { it.groupValues[1] }.toSet()
            c.drop(1).filter { it.isNotBlank() }.forEach { t -> if (ph.findAll(t).map { it.groupValues[1] }.toSet() != de) bad.add("placeholders: " + c[0]) }
            if (german.containsMatchIn(c[1])) bad.add("German left in English: " + c[0])
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    // ── 3. scan ──
    private val lit = Regex(""""((?:[^"\\$]|\\.)*)"""")
    private val words = Regex("""(?i)\b(der|die|das|und|nicht|mit|für|auf|ein|eine|keine?|wird|ist|sind|oder|zum|zur|bitte|alle|jetzt|noch|hier|aus|an|sender|folge|kanal|sendung|zurück|schließen|einstellungen|ansehen|wählen|gerade)\b""")

    @Test fun noNewUntranslatedGermanInTheAppCode() {
        val known = javaClass.getResource("/i18n/english-baseline.txt")!!.readText().lines().filter { it.isNotBlank() }.toSet()
        val src = File("src/main/java/com/ipvio/stream")
        val found = LinkedHashSet<String>()
        src.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") && !it.name.startsWith("Dict") }.forEach { f ->
            f.readLines().forEach { line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.contains("Log.") || t.contains("Regex(") || t.contains("@Suppress")) return@forEach
                for (m in lit.findAll(line)) {
                    val s = m.groupValues[1].replace("\\n", "\n").replace("\\\"", "\"")
                    if (!(german.containsMatchIn(s) || s.contains('“') || words.containsMatchIn(s))) continue
                    if (english(s) == s) found.add(s)
                }
            }
        }
        val fresh = found - known
        assertTrue("German UI text without English (add a row to DictMrtv):\n" + fresh.joinToString("\n"), fresh.isEmpty())
    }
}
