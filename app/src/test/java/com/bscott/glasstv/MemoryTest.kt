package com.bscott.glasstv

import com.bscott.glasstv.data.Catalogue
import com.bscott.glasstv.data.IndexCache
import com.bscott.glasstv.data.LibraryMatcher
import com.bscott.glasstv.data.StreamSource
import com.bscott.glasstv.data.TmdbListItem
import com.bscott.glasstv.data.VodItem
import com.bscott.glasstv.data.reuseItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.lang.ref.WeakReference

/** Guards against the library leak that filled the Fire Stick's memory (fixed in build 130). */
class MemoryTest {
    private fun film(i: Int, name: String = "Film $i", year: String? = "2020", tmdb: Int? = null) = VodItem(
        key = "k$i", providerId = "p", name = name, poster = null, category = "EN", rating = null, year = year,
        added = 0, streamId = "$i", sources = listOf(StreamSource("p", "P", "http://x/$i", "")), tmdbId = tmdb,
    )

    /** In its own function so the test's own variables don't keep the library alive. */
    private fun showLibrary(): WeakReference<VodItem> =
        WeakReference(Catalogue(movies = List(2_000) { film(it) }).warm().movies[0])

    @Test fun replacedLibraryIsReleased() {
        val old = showLibrary()
        val next = Catalogue(movies = List(2_000) { film(it) }).warm()
        IndexCache.keepOnly(next)
        repeat(20) { if (old.get() != null) { System.gc(); Thread.sleep(50) } }
        assertNull("the replaced library is still in memory", old.get())
        assertEquals(2_000, next.movieByKey.size)
    }

    @Test fun unchangedRefreshKeepsTheSameItems() {
        val old = List(50) { film(it) }
        val byKey = old.associateBy { it.key }
        assertSame(old, reuseItems(old, byKey, List(50) { film(it) }) { it.key })
        val changed = reuseItems(old, byKey, List(51) { if (it == 3) film(3, "New name") else film(it) }) { it.key }
        assertEquals(51, changed.size)
        assertSame(old[2], changed[2])
        assertEquals("New name", changed[3].name)
    }

    @Test fun matcherFindsByIdTitleAndYear() {
        val m = LibraryMatcher(Catalogue(movies = listOf(
            film(1, "Dune", "1984"), film(2, "Dune", "2021"), film(3, "The Matrix", "1999", tmdb = 603), film(4, "Untagged", null),
        )))
        fun t(id: Int, title: String, year: String?) = TmdbListItem(id, false, title, title, year, null, null, null)
        assertEquals("k2", m.movie(t(9, "Dune", "2021"))?.key)
        assertEquals("k1", m.movieStrict(t(9, "Dune", "1985"))?.key)
        assertEquals("k3", m.movie(t(603, "Something else", "2000"))?.key)
        assertEquals("k4", m.movie(t(9, "Untagged", "2010"))?.key)
        assertNull(m.movieStrict(t(9, "Untagged", "2010")))
        assertNull(m.movie(t(9, "Not here", "2010")))
    }
}
