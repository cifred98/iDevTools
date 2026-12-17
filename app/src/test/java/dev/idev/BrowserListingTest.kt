package dev.idev

import org.junit.Assert.*
import org.junit.Test

class BrowserListingTest {
    private val names = listOf("foo.JPG", "Beta.txt", "Alpha.PNG", "alpha.png", "Folder",
        "Alpha.PNG", ".", "..", " ", "not/an/entry", "bad\u0000name")

    @Test
    fun sortedSearchIsStableAndMediaFilterKeepsOrder() {
        val alpha = BrowserListing(names, 0)
        assertEquals(listOf("Alpha.PNG", "alpha.png", "Beta.txt", "Folder", "foo.JPG"),
            alpha.matching("", false))
        assertEquals(listOf("Alpha.PNG", "alpha.png"), alpha.matching("ALPHA", true))
        assertEquals(listOf("Folder", "foo.JPG"), alpha.matching("FO", false))
        assertEquals(listOf("foo.JPG"), alpha.matching("fo", true))
        assertTrue(alpha.matching("Beta", true).isEmpty())
        assertEquals(alpha.matching("", false).reversed(), BrowserListing(names, 1).matching("", false))
        assertEquals(listOf("Folder", "foo.JPG", "Alpha.PNG", "alpha.png", "Beta.txt"),
            BrowserListing(names, 2).matching("", false))
    }

    @Test
    fun unfilteredResultIsReusedAcrossSearches() {
        val indexed = BrowserListing(names, 0)
        val before = indexed.matching("", false)
        indexed.matching("anything", false)
        assertSame(before, indexed.matching("", false))
    }
}
