package com.wellsey.burrow.data

import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalSortTest {
    @Test
    fun numbersSortAsNumbers() {
        val names = listOf("Episode 10.mkv", "episode 2.mkv", "Episode 1.mkv", "Episode 02b.mkv", "Album", "album 3", "Zed", "123", "45")
        assertEquals(
            listOf("45", "123", "Album", "album 3", "Episode 1.mkv", "episode 2.mkv", "Episode 02b.mkv", "Episode 10.mkv", "Zed"),
            names.sortedWith { a, b -> naturalCompare(a, b) },
        )
    }

    @Test
    fun sameNameDifferentCaseIsStable() {
        assertEquals(0, naturalCompare("a", "a"))
        assertEquals(true, naturalCompare("A", "a") != 0)
    }
}
