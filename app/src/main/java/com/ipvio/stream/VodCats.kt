package com.ipvio.stream

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * MR TV 2 (2.0.7): clean Movies and Series categories, the same idea as [LiveCats] for Live TV.
 *
 * The panel names them "VOD - NETFLIX [MULTISUB]", "SRS - COMEDIE [FR]", Arabic names without a tag, and so on. Each
 * raw category gets a country (or region), a clean English label, a section (New, the country's main lists, Streaming,
 * Genres, By year, Collections, 4K, Kids, Other) and an optional service mark (Netflix, Disney+ …). The list then reads
 * "United States › Streaming › Netflix" with flags instead of tags: United States first, other countries A–Z, Adults last.
 * Turkish series (also the ones tagged [EN], [GR], [ALB], [SO] or Arabic) belong to Turkey, not to the United States.
 *
 * The table below covers every category of the MR TV panel (Nov 2026); a category added later is sorted in by its tag
 * and words ([fallback]). Display only: the raw category name stays the key everywhere (favorites, hidden, history).
 * Android-free and unit tested.
 */
object VodCats {
    const val US = "US"
    const val ADULT = "ADULT"
    const val TR = "TR"

    /** Sections inside a country, in display order. */
    val SECTIONS = listOf("new", "main", "streaming", "genres", "years", "collections", "uhd", "kids", "other")
    val SECTION_LABEL = mapOf(
        "new" to "New", "main" to "All", "streaming" to "Streaming", "genres" to "Genres", "years" to "By year", "collections" to "Collections",
        "uhd" to "4K", "kids" to "Kids", "other" to "Other"
    )

    /** [mark] = service badge id (netflix, apple, disney …) or null; [order] inside the section. */
    class Info(val raw: String, val country: String, val label: String, val section: String, val mark: String?, val order: Int)

    private class E(val c: String, val n: String, val s: String, val m: String? = null, val o: Int = 50)

    fun norm(raw: String): String = raw.replace('\u00a0', ' ').replace(WS, " ").trim().uppercase(Locale.ROOT)
    private val WS = Regex("""\s+""")

    // ───────── the MR TV panel (movies "VOD - …", series "SRS - …", Arabic without prefix) ─────────
    private val TABLE: Map<String, E> = buildMap {
        fun p(raw: String, e: E) = put(norm(raw), e)
        // United States / English (movies)
        p("VOD - NEW ADDED [EN]", E(US, "New added", "new"))
        p("VOD - NETFLIX [MULTISUB]", E(US, "Netflix", "streaming", "netflix", 1))
        p("VOD - NETFLIX KIDS [MULTISUB]", E(US, "Netflix Kids", "streaming", "netflix", 2))
        p("VOD - NETFLIX ASIA [MULTISUB]", E(US, "Netflix Asia", "streaming", "netflix", 3))
        p("VOD - NETFLIX HEVC [MULTISUB]", E(US, "Netflix HEVC", "streaming", "netflix", 4))
        p("VOD - APPLE+ [MULTISUB]", E(US, "Apple TV+", "streaming", "apple", 5))
        p("VOD - APPLE+ KIDS", E(US, "Apple TV+ Kids", "streaming", "apple", 6))
        p("VOD - DISNEY+ [MULTISUB]", E(US, "Disney+", "streaming", "disney", 7))
        p("VOD - DISNEY+ KIDS", E(US, "Disney+ Kids", "streaming", "disney", 8))
        p("VOD - ACTION [EN]", E(US, "Action", "genres", o = 1))
        p("VOD - DOCUMENTARY [EN]", E(US, "Documentary", "genres", o = 2))
        p("VOD - SPORT [EN]", E(US, "Sports", "genres", o = 3))
        p("VOD - ENGLISH SUB [EN]", E(US, "English subtitles", "genres", o = 4))
        p("VOD - OTHERS [EN]", E(US, "Others", "genres", o = 9))
        p("VOD - CHRISTMAS MOVIES [EN]", E(US, "Christmas movies", "collections", o = 1))
        p("VOD - TOP 500 IMDB", E(US, "Top 500 IMDb", "collections", o = 2))
        p("VOD - ENGLISH 4K", E(US, "4K", "uhd"))
        p("VOD - KIDS [EN]", E(US, "Kids", "kids"))
        p("VOD - ADULT +18", E(ADULT, "Adults", "other"))
        // United States / English (series)
        p("SRS - NEW ADDED [EN]", E(US, "New added", "new"))
        p("SRS - NETFLIX [MULTISUB]", E(US, "Netflix", "streaming", "netflix", 1))
        p("SRS - NETFLIX KIDS", E(US, "Netflix Kids", "streaming", "netflix", 2))
        p("SRS - APPLE+ [MULTISUB]", E(US, "Apple TV+", "streaming", "apple", 3))
        p("SRS - APPLE+ KIDS", E(US, "Apple TV+ Kids", "streaming", "apple", 4))
        p("SRS - DISNEY+ [MULTISUB]", E(US, "Disney+", "streaming", "disney", 5))
        p("SRS - DISNEY+ KIDS", E(US, "Disney+ Kids", "streaming", "disney", 6))
        p("SRS - HULU [EN]", E(US, "Hulu", "streaming", "hulu", 7))
        p("SRS - REALITY SHOWS [EN]", E(US, "Reality shows", "genres", o = 1))
        p("SRS - DOCUMENTARY [EN]", E(US, "Documentary", "genres", o = 2))
        p("SRS - KIDS [EN]", E(US, "Kids", "kids"))
        // Turkey: every Turkish series list, whatever language its subtitles are in
        p("SRS - TURKISH SERIES SUB [EN]", E(TR, "English subtitles", "main", o = 1))
        p("SRS - TURKISH SERIES [GR]", E(TR, "Greek", "main", o = 2))
        p("SRS - TURKISH ALBANIAN SUB [ALB]", E(TR, "Albanian subtitles", "main", o = 3))
        p("SRS - SOMALIA TURKISH SERIES [SO]", E(TR, "Somali", "main", o = 4))
        p("مسلسلات تركيه مترجم", E(TR, "Arabic subtitles", "main", o = 5))
        p("مسلسلات تركيه مدبلج", E(TR, "Arabic dubbed", "main", o = 6))
        p("يعرض الأن تركي", E(TR, "Now airing", "new"))
        p("4K مسلسلات تركية", E(TR, "4K", "uhd"))
        p("TABII | تابي", E(TR, "Tabii", "streaming", "tabii"))
        p("VOD - TURKEY [TR]", E(TR, "Turkish movies", "main", o = 1))
        p("VOD - أفلام تركية", E(TR, "Arabic subtitles", "main", o = 2))
        // France (movies)
        p("VOD - RÉCEMMENT AJOUTER [FR]", E("FR", "New added", "new"))
        p("VOD - NETFLIX [FR]", E("FR", "Netflix", "streaming", "netflix", 1))
        p("VOD - APPLE TV [FR]", E("FR", "Apple TV+", "streaming", "apple", 2))
        p("VOD - DISNEY+ [FR]", E("FR", "Disney+", "streaming", "disney", 3))
        p("VOD - PRIME+ [FR]", E("FR", "Prime Video", "streaming", "prime", 4))
        p("VOD - ACTION [FR]", E("FR", "Action", "genres", o = 1))
        p("VOD - ANIME [FR]", E("FR", "Anime", "genres", o = 2))
        p("VOD - COMEDIE [FR]", E("FR", "Comedy", "genres", o = 3))
        p("VOD - CRIME-THRILLER [FR]", E("FR", "Crime & thriller", "genres", o = 4))
        p("VOD - DOCUMENTAIRE [FR]", E("FR", "Documentary", "genres", o = 5))
        p("VOD - DRAME [FR]", E("FR", "Drama", "genres", o = 6))
        p("VOD - HORREUR [FR]", E("FR", "Horror", "genres", o = 7))
        p("VOD - ROMANCE [FR]", E("FR", "Romance", "genres", o = 8))
        p("VOD - SCIENCE-FICTION [FR]", E("FR", "Science fiction", "genres", o = 9))
        p("VOD - OTHERS [FR]", E("FR", "Others", "genres", o = 20))
        p("VOD - FILMOGRAPHIE LOUIS DE FUNES [FR]", E("FR", "Louis de Funès", "collections"))
        p("VOD - FRENCH 4K", E("FR", "4K", "uhd"))
        // France (series)
        p("SRS - SERIES 2026 [FR]", E("FR", "2026", "new"))
        p("SRS - NETFLIX [FR]", E("FR", "Netflix", "streaming", "netflix", 1))
        p("SRS - NETFLIX KIDS [FR]", E("FR", "Netflix Kids", "streaming", "netflix", 2))
        p("SRS - APPLE TV [FR]", E("FR", "Apple TV+", "streaming", "apple", 3))
        p("SRS - DISNEY+ SERIES [FR]", E("FR", "Disney+", "streaming", "disney", 4))
        p("SRS - DISNEY+ KIDS [FR]", E("FR", "Disney+ Kids", "streaming", "disney", 5))
        p("SRS - PRIME+ [FR]", E("FR", "Prime Video", "streaming", "prime", 6))
        p("SRS - MAX [FR]", E("FR", "Max", "streaming", "max", 7))
        p("SRS - HULU [FR]", E("FR", "Hulu", "streaming", "hulu", 8))
        p("SRS - PARAMOUNT+ [FR]", E("FR", "Paramount+", "streaming", "paramount", 9))
        p("SRS - CANAL+/TF1 [FR]", E("FR", "Canal+ & TF1", "streaming", "canal", 10))
        p("SRS - ACTION [FR]", E("FR", "Action", "genres", o = 1))
        p("SRS - COMEDIE [FR]", E("FR", "Comedy", "genres", o = 2))
        p("SRS - CRIME/MYSTERE [FR]", E("FR", "Crime & mystery", "genres", o = 3))
        p("SRS - DOCUMENTAIRES [FR]", E("FR", "Documentary", "genres", o = 4))
        p("SRS - DRAME [FR]", E("FR", "Drama", "genres", o = 5))
        p("SRS - GUERRE/POLITIQUE [FR]", E("FR", "War & politics", "genres", o = 6))
        p("SRS - MANGA [FR]", E("FR", "Manga", "genres", o = 7))
        p("SRS - REALITY [FR]", E("FR", "Reality shows", "genres", o = 8))
        p("SRS - SCIENCE-FICTION [FR]", E("FR", "Science fiction", "genres", o = 9))
        p("SRS - ENFANTS [FR]", E("FR", "Kids", "kids"))
        // Netherlands
        p("VOD - NETFLIX [NL]", E("NL", "Netflix", "streaming", "netflix", 1))
        p("VOD - DISNEY+ [NL]", E("NL", "Disney+", "streaming", "disney", 2))
        p("VOD - APPLE TV+ [NL]", E("NL", "Apple TV+", "streaming", "apple", 3))
        p("VOD - AMAZON PRIME [NL]", E("NL", "Prime Video", "streaming", "prime", 4))
        p("VOD - HBO MAX [NL]", E("NL", "Max", "streaming", "max", 5))
        p("VOD - VIDEOLAND [NL]", E("NL", "Videoland", "streaming", "videoland", 6))
        p("VOD - BIOSCOOP 2023/2024 [NL]", E("NL", "In cinemas 2023–2024", "new"))
        p("VOD - ACTIE [NL]", E("NL", "Action", "genres", o = 1))
        p("VOD - KOMEDIE [NL]", E("NL", "Comedy", "genres", o = 2))
        p("VOD - DOCUMENTAIRE [NL]", E("NL", "Documentary", "genres", o = 3))
        p("VOD - DRAMA-FILMS [NL]", E("NL", "Drama", "genres", o = 4))
        p("VOD - FANTASIE-FILMS [NL]", E("NL", "Fantasy", "genres", o = 5))
        p("VOD - GRIEZELFILMS [NL]", E("NL", "Horror", "genres", o = 6))
        p("VOD - BIOSCOOP KIDS [NL]", E("NL", "Kids in cinemas", "kids"))
        p("VOD - NETHERLAND [NL]", E("NL", "Dutch movies", "main"))
        p("SRS - NETHERLAND [NL]", E("NL", "Dutch series", "main"))
        // Germany
        p("VOD - GERMANY NETFLIX", E("DE", "Netflix", "streaming", "netflix", 1))
        p("VOD - NETFLIX PRODUKTION [DE]", E("DE", "Netflix productions", "streaming", "netflix", 2))
        p("VOD - APPLE TV [DE]", E("DE", "Apple TV+", "streaming", "apple", 3))
        p("VOD - GERMANY ANIME", E("DE", "Anime", "genres", o = 1))
        p("VOD - GERMANY DOKUS", E("DE", "Documentary", "genres", o = 2))
        p("VOD - GERMANY HORROR/THRILLER [DE]", E("DE", "Horror & thriller", "genres", o = 3))
        p("VOD - GERMANY 2024-2026 [DE]", E("DE", "2024–2026", "years", o = 1))
        p("VOD - GERMANY 1990-2023 [DE]", E("DE", "1990–2023", "years", o = 2))
        p("VOD - GERMANY 1980 & ÄLTER [DE]", E("DE", "1980 and older", "years", o = 3))
        p("VOD - TOP 100 IMDB [DE]", E("DE", "Top 100 IMDb", "collections", o = 1))
        p("VOD - DC/MARVEL [DE]", E("DE", "DC & Marvel", "collections", o = 2))
        p("VOD - COLLECTION [DE]", E("DE", "Collections", "collections", o = 3))
        p("VOD - GERMANY 4K [DE]", E("DE", "4K", "uhd"))
        p("VOD - GERMANY KINDER [DE]", E("DE", "Kids", "kids"))
        p("SRS - GERMANY [DE]", E("DE", "German series", "main"))
        p("SRS - GERMANY 4K [DE]", E("DE", "4K", "uhd"))
        p("SRS - KINDER SERIEN [DE]", E("DE", "Kids", "kids"))
        // Spain and Latin America
        p("VOD - NUEVO 2024/2026 [ES]", E("ES", "New 2024–2026", "new"))
        p("VOD - NETFLIX [ES]", E("ES", "Netflix", "streaming", "netflix", 1))
        p("VOD - PRIME+ [ES]", E("ES", "Prime Video", "streaming", "prime", 2))
        p("VOD - PELICULAS 2020/2023 [ES]", E("ES", "2020–2023", "years"))
        p("VOD - SAGA [ES]", E("ES", "Sagas", "collections"))
        p("VOD - NIÑOS Y FAMILIA [ES]", E("ES", "Kids & family", "kids"))
        p("VOD - SPAIN [ES]", E("ES", "Spanish movies", "main"))
        p("VOD - LATINO [ES]", E("LATAM", "Latino movies", "main"))
        p("SRS - NETFLIX [ES]", E("ES", "Netflix", "streaming", "netflix", 1))
        p("SRS - DISNEY+ [ES]", E("ES", "Disney+", "streaming", "disney", 2))
        p("SRS - APPLE [ES]", E("ES", "Apple TV+", "streaming", "apple", 3))
        p("SRS - PRIME+ [ES]", E("ES", "Prime Video", "streaming", "prime", 4))
        p("SRS - HBO [ES]", E("ES", "HBO", "streaming", "max", 5))
        p("SRS - MOVISTAR+ [ES]", E("ES", "Movistar+", "streaming", "movistar", 6))
        p("SRS - DOCUMENTAL [ES]", E("ES", "Documentary", "genres"))
        p("SRS - SPAIN [ES]", E("ES", "Spanish series", "main"))
        p("SRS - LATINO [ES]", E("LATAM", "Latino series", "main"))
        // Italy
        p("VOD - FILM 2025/2026 [IT]", E("IT", "2025–2026", "years", o = 1))
        p("VOD - FILM 1990/2024 [IT]", E("IT", "1990–2024", "years", o = 2))
        p("VOD - FILM 1940/1980 [IT]", E("IT", "1940–1980", "years", o = 3))
        p("VOD - ANIMAZIONE [IT]", E("IT", "Animation", "genres", o = 1))
        p("VOD - HORROR/THRILLER [IT]", E("IT", "Horror & thriller", "genres", o = 2))
        p("VOD - ITALY 4K [IT]", E("IT", "4K", "uhd"))
        p("VOD - ITALY [IT]", E("IT", "Italian movies", "main"))
        p("SRS - ITALY 4K [IT]", E("IT", "4K", "uhd"))
        p("SRS - ITALY [IT]", E("IT", "Italian series", "main"))
        // Poland
        p("VOD - POLSKIE FILMY [PL]", E("PL", "Polish movies", "main", o = 1))
        p("VOD - LEKTOR / DUBBING / NAPISY [PL]", E("PL", "Voice-over, dubbing, subtitles", "other", o = 2))
        p("VOD - TEATR [PL]", E("PL", "Theater", "other", o = 3))
        p("VOD - DOKUMENTALNE [PL]", E("PL", "Documentary", "genres", o = 1))
        p("VOD - WALKI PPV [PL]", E("PL", "Fights (PPV)", "genres", o = 2))
        p("VOD - NA ŚWIĄTECZNIE [PL]", E("PL", "Christmas", "collections"))
        p("VOD - FAMILIJNE [PL]", E("PL", "Family", "kids", o = 1))
        p("VOD - BAJKI [PL]", E("PL", "Cartoons", "kids", o = 2))
        p("SRS - POLISH", E("PL", "Polish series", "main", o = 1))
        p("SRS - POLSKIE SERIALE / PROGRAMY", E("PL", "Series & shows", "main", o = 2))
        p("SRS - POLISH KIDS", E("PL", "Kids", "kids"))
        // Nordics
        p("VOD - DANMARK [DK]", E("DK", "Danish movies", "main"))
        p("VOD - DANMARK 1900-2000 [DK]", E("DK", "1900–2000", "years"))
        p("VOD - BØRNEFILM [DK]", E("DK", "Kids", "kids"))
        p("SRS - DANMARK [DK]", E("DK", "Danish series", "main"))
        p("VOD - NORWAY [NO]", E("NO", "Norwegian movies", "main"))
        p("VOD - BARNEFILMER [NO]", E("NO", "Kids", "kids"))
        p("VOD - FINLAND [FI]", E("FI", "Finnish movies", "main"))
        p("VOD - LASTEN ELOKUVIA [FI]", E("FI", "Kids", "kids"))
        p("VOD - ICELAND [IS]", E("IS", "Icelandic movies", "main"))
        p("VOD - KRAKKABÍÓ [IS]", E("IS", "Kids", "kids"))
        p("VOD - SCANDINAVIA MULTISUB [MU]", E("SCAND", "Scandinavian movies", "main"))
        // Balkans and the rest of Europe
        p("VOD - FILMOVI [EXYU]", E("BALKANS", "Movies", "main", o = 1))
        p("VOD - DOMACI FILMOVI [EXYU]", E("BALKANS", "Domestic movies", "main", o = 2))
        p("VOD - FILMOVI CRTANI [EXYU]", E("BALKANS", "Cartoons", "kids"))
        p("SRS - SERIJE [EXYU]", E("BALKANS", "Domestic series", "main", o = 1))
        p("SRS - STRANE SERIJE [EXYU]", E("BALKANS", "Foreign series", "main", o = 2))
        p("SRS - CRTANE SERIJE [EXYU]", E("BALKANS", "Cartoons", "kids"))
        p("VOD - BULGARIA FILM [BG]", E("BG", "Bulgarian movies", "main"))
        p("VOD - BULGARIA DETSA [BG]", E("BG", "Kids", "kids"))
        p("SRS - BULGARIA SERIES [BG]", E("BG", "Bulgarian series", "main"))
        p("VOD - ALBANIA [AL]", E("AL", "Albanian movies", "main"))
        p("SRS - ALBANIAN SERIES [ALB]", E("AL", "Albanian series", "main"))
        p("VOD - ROMANIA [RO]", E("RO", "Romanian movies", "main"))
        p("VOD - HUNGARIA [HU]", E("HU", "Hungarian movies", "main"))
        p("SRS - HUNGARIA SOROZAT", E("HU", "Hungarian series", "main"))
        p("VOD - GREECE [GR]", E("GR", "Greek movies", "main"))
        p("SRS - GREECE [GR]", E("GR", "Greek series", "main"))
        p("VOD - PORTUGAL [PT]", E("PT", "Portuguese movies", "main"))
        p("SRS - PORTUGAL [PT]", E("PT", "Portuguese series", "main"))
        p("VOD - RUSSIA [RU]", E("RU", "Russian movies", "main"))
        p("SRS - RUSSIA [RU]", E("RU", "Russian series", "main"))
        // Canada, Asia, Africa
        p("SRS - QUEBEC SERIES [QC]", E("CA", "Quebec series", "main"))
        p("VOD - INDIA", E("IN", "Indian movies", "main", o = 1))
        p("VOD - PUNJABI", E("IN", "Punjabi", "main", o = 2))
        p("SRS - INDIA", E("IN", "Indian series", "main"))
        p("VOD - PAKISTAN", E("PK", "Pakistani movies", "main"))
        p("SRS - PAKISTAN", E("PK", "Pakistani series", "main"))
        p("VOD - IRAN [IR]", E("IR", "Iranian movies", "main"))
        p("SRS - IRAN [IR]", E("IR", "Iranian series", "main"))
        p("VOD - AFRICAN [AF]", E("AFRICA", "African movies", "main"))
        p("SRS - AFRICA [AF]", E("AFRICA", "African series", "main"))
        p("VOD - SOMALIA", E("SO", "Somali movies", "main"))
        // Arabic / Middle East (movies)
        p("VOD - افلام جديدة", E("ARAB", "New movies", "new", o = 1))
        p("VOD - أفلام أجنبية 2025/2026", E("ARAB", "Foreign movies 2025–2026", "new", o = 2))
        p("VOD - SHAHID-VIP [AR]", E("ARAB", "Shahid VIP", "streaming", "shahid", 1))
        p("VOD - أفلام نيتفليكس", E("ARAB", "Netflix", "streaming", "netflix", 2))
        p("VOD - أفلام عربية", E("ARAB", "Arabic movies", "genres", o = 1))
        p("VOD - أفلام عربية كلاسيكية", E("ARAB", "Classic Arabic movies", "genres", o = 2))
        p("VOD - أفلام أجنبية", E("ARAB", "Foreign movies", "genres", o = 3))
        p("VOD - أفلام آسيوية", E("ARAB", "Asian movies", "genres", o = 4))
        p("VOD - أفلام هندية", E("ARAB", "Indian movies", "genres", o = 5))
        p("VOD - أفلام إيرانية", E("ARAB", "Iranian movies", "genres", o = 6))
        p("VOD - أفلام مغربية", E("ARAB", "Moroccan movies", "genres", o = 7))
        p("VOD - أفلام تونسية", E("ARAB", "Tunisian movies", "genres", o = 8))
        p("VOD - أفلام أمازيغية", E("ARAB", "Amazigh movies", "genres", o = 9))
        p("VOD - أفلام وثائقية", E("ARAB", "Documentary", "genres", o = 10))
        p("VOD - أفلام مانجا", E("ARAB", "Manga", "genres", o = 11))
        p("VOD - أفلام فرجة", E("ARAB", "Furja movies", "genres", o = 12))
        p("VOD - أفلام عادل إمام", E("ARAB", "Adel Emam", "collections", o = 1))
        p("VOD - أفلام جيمس بوند", E("ARAB", "James Bond", "collections", o = 2))
        p("VOD - أفلام جيتلي", E("ARAB", "Jet Li", "collections", o = 3))
        p("VOD - 4K أفلام أجنبي", E("ARAB", "4K foreign movies", "uhd", o = 1))
        p("VOD - HDCAM عربية/أفلام أجنبية", E("ARAB", "HDCAM", "uhd", o = 2))
        p("VOD - أفلام اطفال", E("ARAB", "Kids", "kids", o = 1))
        p("VOD - أفلام كرتون زمان", E("ARAB", "Classic cartoons", "kids", o = 2))
        p("VOD - مسرحيات عربية", E("ARAB", "Arabic plays", "other", o = 1))
        p("VOD - أغاني طرب كلاسيك", E("ARAB", "Classic Tarab songs", "other", o = 2))
        p("القرآن الكريم - THE HOLY QUR'AN", E("ARAB", "The Holy Qur'an", "other", o = 3))
        // Arabic / Middle East (series)
        p("يعرض الأن عربي", E("ARAB", "Now airing", "new", o = 1))
        p("2026 رمضانك مصري", E("ARAB", "Ramadan 2026: Egypt", "new", o = 2))
        p("2026 رمضانك سوري لبناني", E("ARAB", "Ramadan 2026: Syria & Lebanon", "new", o = 3))
        p("2026 رمضانك عراقي خليجي", E("ARAB", "Ramadan 2026: Iraq & Gulf", "new", o = 4))
        p("2026 رمضانك مغربي", E("ARAB", "Ramadan 2026: Morocco", "new", o = 5))
        p("2026 رمضانك تونسي جزائري", E("ARAB", "Ramadan 2026: Tunisia & Algeria", "new", o = 6))
        p("2026 برامج رمضان", E("ARAB", "Ramadan 2026: Shows", "new", o = 7))
        p("مسلسلات مصريه", E("ARAB", "Egyptian series", "genres", o = 1))
        p("مسلسلات سورية لبنانية", E("ARAB", "Syrian & Lebanese series", "genres", o = 2))
        p("مسلسلات خليجيه", E("ARAB", "Gulf series", "genres", o = 3))
        p("مسلسلات عراقيه", E("ARAB", "Iraqi series", "genres", o = 4))
        p("مسلسلات مغربية", E("ARAB", "Moroccan series", "genres", o = 5))
        p("مسلسلات تونسية", E("ARAB", "Tunisian series", "genres", o = 6))
        p("مسلسلات جزائرية", E("ARAB", "Algerian series", "genres", o = 7))
        p("مسلسلات أجنبيه", E("ARAB", "Foreign series", "genres", o = 8))
        p("مسلسلات آسيوية", E("ARAB", "Asian series", "genres", o = 9))
        p("مسلسلات أسيوية مدبلجة", E("ARAB", "Asian series (dubbed)", "genres", o = 10))
        p("مسلسلات دينية", E("ARAB", "Religious series", "genres", o = 11))
        p("مسلسلات وثائقية", E("ARAB", "Documentary", "genres", o = 12))
        p("مسلسلات مانجا", E("ARAB", "Manga", "genres", o = 13))
        p("برامج منوعه", E("ARAB", "Variety shows", "genres", o = 14))
        p("مسلسلات أطفال", E("ARAB", "Kids", "kids", o = 1))
        p("رمضان أطفال 2026", E("ARAB", "Ramadan 2026: Kids", "kids", o = 2))
    }

    private val EXTRA_COUNTRIES = mapOf(
        "ARAB" to LiveCats.Country("ARAB", "Arabic / Middle East", null),
        "SCAND" to LiveCats.Country("SCAND", "Scandinavia", null),
        "IS" to LiveCats.Country("IS", "Iceland", null),
        "LATAM" to LiveCats.Country("LATAM", "Latin America", null),
        "AFRICA" to LiveCats.Country("AFRICA", "Africa", null),
        "BALKANS" to LiveCats.Country("BALKANS", "Balkans", null),
        "WORLD" to LiveCats.Country("WORLD", "International", null),
        ADULT to LiveCats.Country(ADULT, "Adults", null),
        US to LiveCats.Country(US, "United States", "us"),
        TR to LiveCats.Country(TR, "Turkey", "tr")
    )
    private val FALLBACK_NAMES = mapOf(
        "FR" to "France", "NL" to "Netherlands", "DE" to "Germany", "ES" to "Spain", "IT" to "Italy", "PL" to "Poland",
        "DK" to "Denmark", "NO" to "Norway", "FI" to "Finland", "BG" to "Bulgaria", "AL" to "Albania", "RO" to "Romania",
        "HU" to "Hungary", "GR" to "Greece", "PT" to "Portugal", "RU" to "Russia", "IR" to "Iran", "SO" to "Somalia",
        "CA" to "Canada", "IN" to "India", "PK" to "Pakistan", "SE" to "Sweden", "BR" to "Brazil", "GB" to "United Kingdom"
    )

    /** Country (name and flag) of an id: the Live TV table's country when it knows it, else the names above. */
    fun country(id: String): LiveCats.Country {
        EXTRA_COUNTRIES[id]?.let { return it }
        val live = LiveCats.current()?.countries?.get(id)
        if (live != null) return live
        return LiveCats.Country(id, FALLBACK_NAMES[id] ?: id, FALLBACK_NAMES[id]?.let { id.lowercase(Locale.ROOT) })
    }

    // ───────── categories the table does not know ─────────

    private val PREFIX = Regex("""^(?:VOD|SRS)\s*-\s*""", RegexOption.IGNORE_CASE)
    private val TAG = Regex("""\s*\[([^\]]+)]\s*$""")
    private val ARABIC = Regex("""[\u0600-\u06FF]""")
    private val TAGS = mapOf(
        "EN" to US, "MULTISUB" to US, "US" to US, "USA" to US, "FR" to "FR", "NL" to "NL", "DE" to "DE", "ES" to "ES", "IT" to "IT",
        "PL" to "PL", "DK" to "DK", "NO" to "NO", "FI" to "FI", "IS" to "IS", "BG" to "BG", "EXYU" to "BALKANS", "AL" to "AL",
        "ALB" to "AL", "RO" to "RO", "HU" to "HU", "GR" to "GR", "PT" to "PT", "RU" to "RU", "TR" to TR, "IR" to "IR",
        "AF" to "AFRICA", "AR" to "ARAB", "SO" to "SO", "QC" to "CA", "MU" to "SCAND", "IN" to "IN", "PK" to "PK",
        "SE" to "SE", "BR" to "BR", "UK" to "GB", "GB" to "GB"
    )
    private val WORDS = listOf(
        "UNITED STATES" to US, "ENGLISH" to US, "GERMANY" to "DE", "FRENCH" to "FR", "FRANCE" to "FR", "ITALY" to "IT",
        "SPAIN" to "ES", "NETHERLAND" to "NL", "POLISH" to "PL", "POLSKIE" to "PL", "DANMARK" to "DK", "NORWAY" to "NO",
        "FINLAND" to "FI", "ICELAND" to "IS", "BULGARIA" to "BG", "ALBANIA" to "AL", "ROMANIA" to "RO", "HUNGARIA" to "HU",
        "GREECE" to "GR", "PORTUGAL" to "PT", "RUSSIA" to "RU", "TURKEY" to TR, "IRAN" to "IR", "INDIA" to "IN",
        "PUNJABI" to "IN", "PAKISTAN" to "PK", "SOMALIA" to "SO", "AFRICA" to "AFRICA", "LATINO" to "LATAM", "QUEBEC" to "CA",
        "SCANDINAVIA" to "SCAND"
    )
    private val TURKISH = Regex("""TURKISH|TURKEY|تركي""")
    private val ADULT_RE = Regex("""\b(ADULTS?|XXX)\b|\+18|18\+""")
    private val SERVICES = listOf(
        Regex("""NETFLIX|نيتفليكس""") to ("netflix" to "Netflix"), Regex("""APPLE""") to ("apple" to "Apple TV+"),
        Regex("""DISNEY""") to ("disney" to "Disney+"), Regex("""HULU""") to ("hulu" to "Hulu"),
        Regex("""PRIME|AMAZON""") to ("prime" to "Prime Video"), Regex("""HBO|\bMAX\b""") to ("max" to "Max"),
        Regex("""PARAMOUNT""") to ("paramount" to "Paramount+"), Regex("""CANAL\+""") to ("canal" to "Canal+"),
        Regex("""MOVISTAR""") to ("movistar" to "Movistar+"), Regex("""VIDEOLAND""") to ("videoland" to "Videoland"),
        Regex("""SHAHID""") to ("shahid" to "Shahid"), Regex("""TABII|تابي""") to ("tabii" to "Tabii")
    )
    private val KIDS = Regex("""KIDS|KINDER|ENFANTS|NIÑOS|NINOS|BAJKI|BARNE|BØRNE|DETSA|LASTEN|KRAKKA|CRTAN|FAMILIJ|أطفال|اطفال|كرتون""")
    private val NEW = Regex("""NEW ADDED|RÉCEMMENT|RECEMMENT|NUEVO|جديدة|يعرض""")
    private val UHD = Regex("""\b4K\b|UHD""")
    private val YEARS = Regex("""\b(19|20)\d\d\s*[-/]\s*(19|20)\d\d\b""")
    private val GENRES = listOf(
        "ACTION" to "Action", "ACTIE" to "Action", "COMED" to "Comedy", "KOMED" to "Comedy", "DRAM" to "Drama",
        "DOCU" to "Documentary", "DOKU" to "Documentary", "DOKUMENT" to "Documentary", "HORR" to "Horror",
        "THRILLER" to "Thriller", "ROMANCE" to "Romance", "SCIENCE" to "Science fiction", "FANTAS" to "Fantasy",
        "ANIME" to "Anime", "MANGA" to "Manga", "ANIMA" to "Animation", "REALITY" to "Reality shows", "SPORT" to "Sports",
        "CRIME" to "Crime"
    )

    /** Parses a category the table does not know: tag, country word, service, section. */
    fun fallback(raw: String): Info {
        val n = norm(raw)
        var core = PREFIX.replace(n, "")
        var tag = ""
        TAG.find(core)?.let { tag = it.groupValues[1].trim(); core = core.substring(0, it.range.first).trim() }
        var country: String? = null
        var rest = core
        for ((w, c) in WORDS) if (core.startsWith("$w ") || core == w) { country = c; rest = core.removePrefix(w).trim(); break }
        if (country == null) country = TAGS[tag]
        if (country == null && ARABIC.containsMatchIn(core)) country = "ARAB"
        if (TURKISH.containsMatchIn(core) && country != TR) {
            country = TR
            rest = ""
        }
        if (ADULT_RE.containsMatchIn(core)) return Info(raw, ADULT, "Adults", "other", null, 50)
        // nothing known about it: keep the provider's own name (only the "VOD - " / "SRS - " prefix goes)
        if (country == null) {
            val own = PREFIX.replace(raw.replace('\u00a0', ' ').replace(WS, " ").trim(), "").ifEmpty { raw.trim() }
            return Info(raw, "WORLD", own, "main", null, 50)
        }
        val cid = country
        val svc = SERVICES.firstOrNull { it.first.containsMatchIn(core) }?.second
        val section = when {
            svc != null -> "streaming"
            NEW.containsMatchIn(core) -> "new"
            KIDS.containsMatchIn(core) -> "kids"
            UHD.containsMatchIn(core) -> "uhd"
            YEARS.containsMatchIn(core) -> "years"
            GENRES.any { core.contains(it.first) } -> "genres"
            else -> "main"
        }
        val label = when {
            section == "uhd" && (rest.isEmpty() || UHD.matches(rest.trim())) -> "4K"
            svc != null && !KIDS.containsMatchIn(core) -> svc.second
            section == "genres" -> GENRES.first { core.contains(it.first) }.second
            cid == TR && rest.isEmpty() -> if (tag.isNotEmpty()) "Turkish ($tag)" else "Turkish"
            else -> nice(if (rest.isNotEmpty()) rest else core)
        }
        return Info(raw, cid, label, section, svc?.first, 50)
    }

    private val KEEP = setOf("TV", "HD", "4K", "8K", "HEVC", "IMDB", "PPV", "VIP", "HBO", "DC")
    private fun nice(s: String): String {
        val t = s.trim(' ', '-', '|', ':')
        if (t.isEmpty()) return "General"
        if (t.any { it.code > 0x24F }) return t
        return t.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w ->
            if (w in KEEP || w.any { it.isDigit() }) w else w.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
        }
    }

    private val memo = ConcurrentHashMap<String, Info>()

    /** Country, label, section, service mark and order of a raw movie or series category. */
    fun info(raw: String): Info {
        memo[raw]?.let { return it }
        val e = TABLE[norm(raw)]
        val r = if (e != null) Info(raw, e.c, e.n, e.s, e.m, e.o) else fallback(raw)
        if (memo.size > 5000) memo.clear()
        memo[raw] = r
        return r
    }

    fun known(raw: String): Boolean = TABLE.containsKey(norm(raw))

    /** Short display text: "Netflix" for the United States, "France · Netflix" otherwise, "Adults" for adults. */
    fun title(raw: String): String {
        val i = info(raw)
        return when (i.country) {
            US, "WORLD" -> i.label
            ADULT -> "Adults"
            else -> country(i.country).name + " · " + i.label
        }
    }

    // ───────── grouping for the category list ─────────

    class Row(val key: String, val label: String, val section: String, val mark: String?, val count: Int, val order: Int)
    class Section(val country: LiveCats.Country, val rows: List<Row>) {
        val total: Int get() = rows.sumOf { it.count }
        val key: String get() = HEADER_PREFIX + country.id
    }
    const val HEADER_PREFIX = "H:"
    const val LABEL_PREFIX = "L:"

    private fun rowSort(): Comparator<Row> = compareBy<Row>({ SECTIONS.indexOf(it.section).let { s -> if (s < 0) 99 else s } }, { it.order }, { it.label.lowercase(Locale.ROOT) })

    /** Countries in display order: United States first, then A–Z, Adults last. [groups] = raw category -> titles. */
    fun sections(groups: Map<String, List<Item>>): List<Section> {
        val by = LinkedHashMap<String, ArrayList<Row>>()
        for ((raw, l) in groups) {
            val i = info(raw)
            by.getOrPut(i.country) { ArrayList() }.add(Row(raw, i.label, i.section, i.mark, l.size, i.order))
        }
        val ids = by.keys.sortedWith(compareBy<String>({ if (it == US) 0 else if (it == ADULT) 2 else 1 }, { country(it).name.lowercase(Locale.ROOT) }))
        return ids.map { id -> Section(country(id), by.getValue(id).sortedWith(rowSort())) }
    }

    /** The categories in list order (for the rows on the Movies and Series pages and the tile view). */
    fun ordered(groups: Map<String, List<Item>>): LinkedHashMap<String, List<Item>> {
        val out = LinkedHashMap<String, List<Item>>()
        for (s in sections(groups)) for (r in s.rows) out[r.key] = groups.getValue(r.key)
        return out
    }

    /**
     * List keys: a one-category country is one row; bigger countries are a header plus (when open) their rows, with a
     * section label ("L:US|streaming") before each section when the country has more than one section.
     */
    fun flatten(sections: List<Section>, expanded: Set<String>): List<String> {
        val out = ArrayList<String>()
        for (sec in sections) {
            if (sec.rows.size == 1) { out.add(sec.rows[0].key); continue }
            out.add(sec.key)
            if (sec.country.id !in expanded) continue
            val multi = sec.rows.map { it.section }.distinct().size > 1
            var last: String? = null
            for (r in sec.rows) {
                if (multi && r.section != last) { out.add(LABEL_PREFIX + sec.country.id + "|" + r.section); last = r.section }
                out.add(r.key)
            }
        }
        return out
    }

    fun isHeader(k: String) = k.startsWith(HEADER_PREFIX)
    fun isLabel(k: String) = k.startsWith(LABEL_PREFIX)
    /** Section label of a list key; the country's main lists read "Movies" or "Series". */
    fun labelText(k: String, kind: Kind? = null): String {
        val s = k.substringAfter('|')
        if (s == "main") return when (kind) { Kind.MOVIE -> "Movies"; Kind.SERIES -> "Series"; else -> "All" }
        return SECTION_LABEL[s] ?: s
    }

    /** Open at the start: the United States and the country holding [sel]. */
    fun initialExpanded(sections: List<Section>, sel: String?): Set<String> {
        val s = HashSet<String>()
        s.add(US)
        if (sections.count { it.rows.size > 1 } <= 2) sections.forEach { s.add(it.country.id) }
        if (sel != null) sections.firstOrNull { sec -> sec.rows.any { it.key == sel } }?.let { s.add(it.country.id) }
        return s
    }

    /** Row of [key]: (label, mark/section, country for one-row countries). */
    fun rowOf(sections: List<Section>, key: String): Triple<Row, LiveCats.Country, Boolean>? {
        for (sec in sections) {
            val r = sec.rows.firstOrNull { it.key == key } ?: continue
            return Triple(r, sec.country, sec.rows.size == 1)
        }
        return null
    }

    /** Countries of the movies or series of a list with their title count, in list order (for the hide switches). */
    fun countries(items: List<Item>, kind: Kind): List<Pair<LiveCats.Country, Int>> {
        val groups = LinkedHashMap<String, MutableList<Item>>()
        for (i in items) if (i.kind == kind) groups.getOrPut(i.group) { ArrayList() }.add(i)
        return sections(groups).map { it.country to it.total }
    }
}
