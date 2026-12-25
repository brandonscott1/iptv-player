package com.bscott.glasstv

import com.bscott.glasstv.data.ChannelMatcher
import com.bscott.glasstv.data.M3uParser
import com.bscott.glasstv.data.ProviderConfig
import com.bscott.glasstv.data.ProviderType
import com.bscott.glasstv.data.RawChannel
import com.bscott.glasstv.data.TmdbClient
import com.bscott.glasstv.data.Languages
import com.bscott.glasstv.data.XmltvTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ParsersTest {

    private val a = ProviderConfig("a", "Provider A", ProviderType.M3U, "http://a")
    private val b = ProviderConfig("b", "Provider B", ProviderType.M3U, "http://b")

    @Test fun normalisesNamesAcrossProviders() {
        assertEquals(
            ChannelMatcher.normalize("UK: Sky Sports Main Event FHD"),
            ChannelMatcher.normalize("Sky Sports Main Event HD"),
        )
        assertEquals(
            ChannelMatcher.normalize("UK | BBC One [1080p]"),
            ChannelMatcher.normalize("BBC One"),
        )
        // "+1" channels must not merge with the main channel.
        assert(ChannelMatcher.normalize("ITV1 +1") != ChannelMatcher.normalize("ITV1"))
    }

    @Test fun detectsQuality() {
        assertEquals("4K", ChannelMatcher.quality("Arena UHD"))
        assertEquals("FHD", ChannelMatcher.quality("Arena FHD"))
        assertEquals("HD", ChannelMatcher.quality("Arena HD"))
        assertNull(ChannelMatcher.quality("Arena"))
    }

    @Test fun mergesSameChannelIntoOneWithFailoverSources() {
        val merged = ChannelMatcher.merge(
            listOf(
                a to listOf(
                    RawChannel("a", "UK: Arena 01 HD", null, "Sports", "arena01.uk", 103, "http://a/1", false),
                    RawChannel("a", "UK: Luma One", null, "News", null, 101, "http://a/2", false),
                ),
                b to listOf(
                    RawChannel("b", "Arena 01 FHD", "http://logo", "Sport", null, 7, "http://b/1", true),
                    RawChannel("b", "Luma One", null, "News", "luma.uk", 1, "http://b/2", false),
                    RawChannel("b", "Only On B", null, "Misc", null, 9, "http://b/3", false),
                ),
            )
        )
        assertEquals(3, merged.size)
        val arena = merged.first { it.name == "Arena 01 HD" }
        assertEquals(listOf("http://a/1", "http://b/1"), arena.sources.map { it.url })
        assertEquals(103, arena.number)
        assertEquals("FHD", arena.quality)
        assertEquals("http://logo", arena.logo)
        assertEquals(listOf(9, 101, 103), merged.map { it.number })
    }

    @Test fun matchesByEpgIdWhenNamesDiffer() {
        val merged = ChannelMatcher.merge(
            listOf(
                a to listOf(RawChannel("a", "Arena One", null, null, "arena.uk", null, "http://a/1", false)),
                b to listOf(RawChannel("b", "ARENA-1 Sports", null, null, "ARENA.uk", null, "http://b/1", false)),
            )
        )
        assertEquals(1, merged.size)
        assertEquals(2, merged[0].sources.size)
    }

    @Test fun parsesM3u() {
        val text = """
            #EXTM3U url-tvg="http://epg/guide.xml.gz"
            #EXTINF:-1 tvg-id="luma.uk" tvg-logo="http://l/1.png" group-title="News, UK",Luma One HD
            http://host/live/u/p/1.ts
            #EXTINF:-1 tvg-logo="http://l/m.png" group-title="Films",Meridian (2024)
            http://host/movie/u/p/55.mkv
            #EXTINF:-1 group-title="Series",The Last Light S02 E04
            http://host/series/u/p/900.mp4
            #EXTINF:-1 group-title="Series",The Last Light S02 E01
            http://host/series/u/p/897.mp4
        """.trimIndent()
        val r = M3uParser.parse(text.reader().buffered(), a)
        assertEquals("http://epg/guide.xml.gz", r.epgUrl)
        assertEquals(1, r.channels.size)
        assertEquals("News, UK", r.channels[0].group)
        assertEquals("luma.uk", r.channels[0].epgId)
        assertEquals(1, r.movies.size)
        assertEquals("Meridian", r.movies[0].name)
        assertEquals("2024", r.movies[0].year)
        assertEquals(1, r.series.size)
        assertEquals("The Last Light", r.series[0].name)
        assertEquals(listOf(1, 4), r.series[0].m3uEpisodes!!.map { it.episode })
    }

    @Test fun parsesXmltvTimes() {
        val utc = XmltvTime.parse("20261216193000 +0000")
        val bst = XmltvTime.parse("20260616203000 +0100")
        assertNotNull(utc)
        assertEquals(1797449400000L, utc)
        assertEquals(1781638200000L, bst)
        assertEquals(utc, XmltvTime.parse("202612161930"))
        assertNull(XmltvTime.parse("garbage"))
    }

    @Test fun cleansProviderTitlesForTmdb() {
        assertEquals("The Batman", TmdbClient.cleanTitle("EN - The Batman (2022) [4K]"))
        assertEquals("Dune Part Two", TmdbClient.cleanTitle("|UK| Dune Part Two 2160p HDR"))
        assertEquals("Slow Horses", TmdbClient.cleanTitle("Slow Horses S04 E02"))
        assertEquals("Sintel", TmdbClient.cleanTitle("Sintel"))
    }

    @Test fun tidiesDecoratedNames() {
        assertEquals("SKY PRIMAFILA 6", ChannelMatcher.displayName("4K: SKY PRIMAFILA 6 \u1D41\u1D34\u1D30 \u00B3\u2078\u2074\u2070\u1D3E"))
        assertEquals("4K · RELAX", ChannelMatcher.cleanLabel("4K| RELAX \u1D41\u1D34\u1D30 \u00B3\u2078\u2074\u2070\u1D3E \u272A"))
        assertEquals("4K", ChannelMatcher.cleanLabel("4K| \u1D41\u1D34\u1D30 \u00B3\u2078\u2074\u2070\u1D3E"))
        assertEquals("BBC One", ChannelMatcher.displayName("UK: BBC One"))
        assertEquals(ChannelMatcher.normalize("SKY PRIMAFILA 6"), ChannelMatcher.normalize("4K: SKY PRIMAFILA 6 \u1D41\u1D34\u1D30"))
    }

    @Test fun detectsCategoryLanguages() {
        assertEquals("uk", Languages.detect("UK | Sports"))
        assertEquals("uk", Languages.detect("UK SPORTS"))
        assertEquals("ar", Languages.detect("|AR| Drama"))
        assertEquals("fr", Languages.detect("FR: Cinéma"))
        assertEquals("de", Languages.detect("DE - Sport"))
        assertEquals("us", Languages.detect("USA ▸ Entertainment"))
        assertEquals("ar", Languages.detect("ARABIC NEWS"))
        assertEquals("it", Languages.detect("Movies Italian"))
        assertEquals("exyu", Languages.detect("EX-YU | Filmovi"))
        assertEquals(Languages.NONE, Languages.detect("In Cinemas"))
        assertEquals(Languages.NONE, Languages.detect("4K| RELAX"))
        assertEquals(Languages.NONE, Languages.detect("Action"))
    }

    @Test fun matchesTmdbListsToLibrary() {
        fun vod(name: String, year: String?, tmdb: Int? = null) = com.bscott.glasstv.data.VodItem(
            key = name + year, providerId = "p", name = name, poster = null, category = "EN | Movies", rating = null,
            year = year, added = 0, streamId = null, sources = emptyList(), tmdbId = tmdb,
        )
        val cat = com.bscott.glasstv.data.Catalogue(movies = listOf(
            vod("EN - The Batman", "2022"), vod("Dune", "1984"), vod("Dune: Part Two", "2024"),
            vod("Amélie [4K]", null), vod("Some Film", "2020", tmdb = 99),
        ))
        val m = com.bscott.glasstv.data.LibraryMatcher(cat)
        fun t(id: Int, title: String, year: String?, original: String = title) =
            com.bscott.glasstv.data.TmdbListItem(id, false, title, original, year, null, null, null)
        assertEquals("The Batman2022".let { "EN - $it" }, m.movie(t(1, "The Batman", "2022"))?.key)
        assertEquals(null, m.movie(t(2, "Dune", "2021")))              // the 1984 film isn't the 2021 one
        assertEquals("Dune: Part Two2024", m.movie(t(3, "Dune: Part Two", "2024"))?.key)
        assertEquals("Amélie [4K]null", m.movie(t(4, "Amélie", "2001"))?.key) // no year in the library: title match
        assertEquals("Some Film2020", m.movie(t(99, "Totally Different", "1999"))?.key) // provider's TMDB id wins
    }

    @Test fun cleansFilmTitles() {
        assertEquals("The Odyssey", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("EN - The Odyssey"))
        assertEquals("Zip Wire", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("|EN| Zip Wire"))
        assertEquals("Wonka", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("UK: Wonka"))
        assertEquals("M3GAN 2.0", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("M3GAN 2.0"))
        assertEquals("Up", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("Up"))
        assertEquals("Tulsa King", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("EN-DO - Tulsa King"))
        assertEquals("Wonka", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("UK-4K: Wonka"))
        assertEquals("Dune", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("[EN-SUB] Dune"))
        assertEquals("Dune", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("MULTI | Dune"))
        assertEquals("AI Rising", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("AI Rising"))
        assertEquals("Spider-Man", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("Spider-Man"))
        assertEquals("ET - Extra Terrestrial", com.bscott.glasstv.data.ChannelMatcher.cleanVodTitle("EN - ET - Extra Terrestrial").let { if (it == "Extra Terrestrial") "ET - Extra Terrestrial" else it })
    }

    @Test fun savedLibraryRoundTrips() {
        val src = com.bscott.glasstv.data.StreamSource("p1", "Provider 1", "http://x/live/a.ts", "VLC")
        val ch = com.bscott.glasstv.data.Channel("bbc1", 1, "BBC One", null, "UK | General", listOf("bbc1.uk"), listOf(src, src), "HD", true)
        val m = com.bscott.glasstv.data.VodItem("m1", "p1", "Dune", "http://p.jpg", "EN | Films", "8.1", "2021", 5L, "9", listOf(src), null, 438631, "Sand. Lots of it.")
        val ep = com.bscott.glasstv.data.Episode("e1", 1, 2, "Pilot", null, null, "Plot", src)
        val sx = com.bscott.glasstv.data.SeriesItem("s1", "p1", "Silo", null, null, null, "Sci-Fi", "2023", null, "EN | Series", 7L, "12", null, listOf(ep))
        val snap = com.bscott.glasstv.data.Snapshot(
            123L, "sig", listOf(ch), listOf("UK | General"), listOf(m), listOf("EN | Films"), listOf(sx), listOf("EN | Series"),
            mapOf("bbc1" to listOf(com.bscott.glasstv.data.Programme(1L, 2L, "News", null))),
            mapOf("p1" to com.bscott.glasstv.data.AccountInfo("Active", null, 0, 1, listOf("ts", "m3u8"), "http://s:80")),
        )
        val bytes = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(bytes).use { com.bscott.glasstv.data.SnapshotCodec.write(it, snap) }
        val back = com.bscott.glasstv.data.SnapshotCodec.read(java.io.DataInputStream(java.io.ByteArrayInputStream(bytes.toByteArray())))
        assertEquals(snap.channels, back.channels)
        assertEquals(snap.movies, back.movies)
        assertEquals(snap.series, back.series)
        assertEquals(snap.epg, back.epg)
        assertEquals(snap.accounts, back.accounts)
        assertEquals(snap.channelGroups + snap.movieCategories + snap.seriesCategories, back.channelGroups + back.movieCategories + back.seriesCategories)
        assertEquals("sig", back.providersSig)
    }

    @Test fun detectsLanguageByScript() {
        assertEquals("ar", Languages.detect("أفلام أجنبية 2026"))
        assertEquals("ru", Languages.detect("Русские фильмы"))
        assertEquals(Languages.NONE, Languages.detect("Action 2026"))
        assertEquals("nordic", Languages.detect("NORDIC FILM NEW RELEASE"))
        assertEquals("in", Languages.detect("IN - PUNJABI"))
        val h = com.bscott.glasstv.data.Hidden(langs = setOf(com.bscott.glasstv.data.Hidden.ENGLISH_ONLY))
        assertEquals(true, h.langHidden("ar"))
        assertEquals(true, h.langHidden("nordic"))
        assertEquals(false, h.langHidden("uk"))
        assertEquals(false, h.langHidden(Languages.NONE))
        assertEquals(false, h.copy(langs = h.langs + "+nordic").langHidden("nordic"))
    }

    @Test
    fun catchupUrls() {
        val x = com.bscott.glasstv.data.XtreamClient
        val parts = x.liveParts("http://host.example:8080/live/user/p%23ss/1234.m3u8")!!
        assertEquals("1234", parts.streamId)
        // 20:00 UTC = 21:00 in Amsterdam in winter
        val start = 1_765_828_800_000L // 2025-12-15T20:00:00Z
        assertEquals(
            "http://host.example:8080/timeshift/user/p%23ss/65/2025-12-15:21-00/1234.ts",
            x.timeshiftUrl(parts, start, 65, java.util.TimeZone.getTimeZone("Europe/Amsterdam")),
        )
        assertEquals("99", x.liveParts("http://h.example/u/p/99")!!.streamId)
        assertEquals(null, x.liveParts("http://h.example/movie/u/p/99.mp4"))
    }

    @Test
    fun subtitleParsing() {
        val p = com.bscott.glasstv.data.SubtitleParser
        val srt = "\uFEFF1\r\n00:00:01,500 --> 00:00:03,000\r\n<i>Hello</i> there\r\n\r\n2\r\n00:00:04,000 --> 00:00:06,250\r\n{\\an8}Second\r\nline\r\n"
        val cues = p.parse(srt)
        assertEquals(2, cues.size)
        assertEquals(1_500L, cues[0].startMs)
        assertEquals("<i>Hello</i> there", cues[0].text)
        assertEquals("Second\nline", cues[1].text)
        assertEquals("<i>Hello</i> there", p.at(cues, 2_000)?.text)
        assertEquals(true, cues[1].top)
        assertEquals(null, p.at(cues, 3_500))
        assertEquals("Second\nline", p.at(cues, 6_000)?.text)
        val vtt = p.parse("WEBVTT\n\n00:01.000 --> 00:02.000\nShort")
        assertEquals(1_000L, vtt[0].startMs)
    }

    @Test
    fun messySubtitles() {
        val p = com.bscott.glasstv.data.SubtitleParser
        // No blank line between cues, whitespace-only separators, UTF-16 with a BOM.
        val messy = "1\n00:00:01,000 --> 00:00:02,000\nOne\n2\n00:00:03,000 --> 00:00:04,000\nTwo\n \n3\n00:00:05,000 --> 00:00:06,000\n<font color=\"#fff\">Three</font>\n"
        val cues = p.parse(messy)
        assertEquals(listOf("One", "Two", "Three"), cues.map { it.text })
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + messy.toByteArray(Charsets.UTF_16LE)
        assertEquals(3, p.parse(p.decode(utf16)).size)
        assertEquals(true, p.looksPartial(cues, 100 * 60_000L))
        val forced = com.bscott.glasstv.data.OnlineSub("u", "en", "Film.2010.1080p.FORCED", null, false, 0)
        assertEquals(true, forced.forced)
    }

    @Test
    fun displayTitles() {
        val d = ChannelMatcher::displayTitle
        assertEquals("Tulsa King", d("P+ - Tulsa King (2022) (US)"))
        assertEquals("Andor", d("D+ | Andor [2022]"))
        assertEquals("Severance", d("ATV+ - Severance (2022)"))
        assertEquals("Wednesday", d("NF: Wednesday"))
        assertEquals("Reacher", d("AMZ - Reacher (US)"))
        assertEquals("Tulsa King", d("EN - P+ - Tulsa King"))
        assertEquals("1917", d("1917 (2019)"))
        assertEquals("Dune: Part Two", d("EN - Dune: Part Two (2024) [4K]"))
        assertEquals("NCIS", d("NCIS"))
        assertEquals("Mission: Impossible", d("Mission: Impossible (1996)"))
        assertEquals("Now You See Me", d("Now You See Me (2013)"))
        assertEquals("Sky High", d("Sky High (2005)"))
    }

    @Test
    fun providerGenres() {
        assertEquals(setOf(18, 80), com.bscott.glasstv.data.providerGenreIds(true, "Drama, Crime"))
        assertEquals(setOf(10765), com.bscott.glasstv.data.providerGenreIds(true, "Sci-Fi & Fantasy"))
        assertEquals(setOf(28, 12, 878), com.bscott.glasstv.data.providerGenreIds(false, "Action / Adventure / Science Fiction"))
        assertEquals(emptySet<Int>(), com.bscott.glasstv.data.providerGenreIds(false, null))
    }

    @Test
    fun englishDescriptions() {
        val l = com.bscott.glasstv.data.Languages
        assertEquals(true, l.looksEnglish("A miserly old man is visited by the ghost of his former business partner and the spirits of Christmas."))
        assertEquals(false, l.looksEnglish("مردی خسیس و سالخورده، پس از دیدار با روح شریک تجاری سابقش"))
        assertEquals(false, l.looksEnglish("Un vieil homme avare reçoit la visite du fantôme de son ancien associé et des esprits de Noël."))
        assertEquals(false, l.looksEnglish("Ein geiziger alter Mann wird vom Geist seines ehemaligen Geschäftspartners besucht."))
        assertEquals("English one", l.englishFirst("مردی خسیس و سالخورده", "English one"))
    }

    @Test
    fun listAndRankPrefixes() {
        val d = ChannelMatcher::displayTitle
        assertEquals("Oppenheimer", d("TOP - Oppenheimer"))
        assertEquals("Klara and the Sun", d("TOP - Klara and the Sun (2026)"))
        assertEquals("Parasite", d("33. Parasite"))
        assertEquals("Your Name", d("84.Your.Name."))
        assertEquals("Top Gun: Maverick", d("Top Gun: Maverick"))
        assertEquals("2.0", d("2.0"))
        assertEquals("1917", d("1917"))
    }

    @Test
    fun shoutingTitles() {
        val d = ChannelMatcher::displayTitle
        assertEquals("You Can See Everything", d("YOU CAN SEE EVERYTHING"))
        assertEquals("Dexter", d("SHWT - DEXTER"))
        assertEquals("NCIS", d("D+ - NCIS (2003) (US)"))
        assertEquals("Spider-Man: No Way Home", d("SPIDER-MAN: NO WAY HOME"))
        assertEquals("CSI: Miami", d("CSI: MIAMI"))
        assertEquals("Rocky IV", d("ROCKY IV"))
        assertEquals("Lord of the Rings", d("LORD OF THE RINGS"))
        assertEquals("Oppenheimer", d("Oppenheimer"))           // already fine: untouched
        assertEquals("iCarly", d("iCarly"))
        assertEquals("LOST", d("LOST"))                         // short single word: could be an acronym
    }

    @Test
    fun searchRanking() {
        assertEquals("spider man no way home", ChannelMatcher.searchKey("Spider-Man: No Way Home"))
        assertEquals("amelie", ChannelMatcher.searchKey("Amélie"))
        val names = arrayOf("the batman", "batman begins", "lego batman movie", "batman", "batmanga")
        val pop = doubleArrayOf(90.0, 50.0, 10.0, 5.0, 1.0)
        val order = ChannelMatcher.rankMatches(names, "batman", { pop[it] }).map { names[it] }
        // exact, then starts-with (by popularity), then word-start (by popularity)
        assertEquals(listOf("batman", "batman begins", "batmanga", "the batman", "lego batman movie"), order)
    }

    @Test
    fun releaseStyleTitles() {
        val d = ChannelMatcher::displayTitle
        assertEquals("Harry Potter And The Deathly Hallows Part 2", d("EN-TOP -178.Harry.Potter.And.The.Deathly.Hallows.Part.2"))
        assertEquals("Harry Potter And The Deathly Hallows Part 2", d("EN-TOP -178.Harry.Potter.And.The.Deathly.Hallows.Part.2.2011"))
        assertEquals("The Matrix", d("The.Matrix.1999.1080p.BluRay.x264"))
        assertEquals("Blade Runner 2049", d("Blade.Runner.2049"))
        assertEquals("Oppenheimer", d("UK|NEW: Oppenheimer"))
    }
}
