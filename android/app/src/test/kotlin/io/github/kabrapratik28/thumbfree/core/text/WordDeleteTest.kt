package io.github.kabrapratik28.thumbfree.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class WordDeleteTest {
    @Test fun wordAndTrailingSpace() = assertEquals(4, WordDelete.lengthOfLastWord("see you "))
    @Test fun wordAtCursor() = assertEquals(3, WordDelete.lengthOfLastWord("see you"))
    @Test fun punctuationIsPartOfTheWord() = assertEquals(6, WordDelete.lengthOfLastWord("hi there."))
    @Test fun empty() = assertEquals(0, WordDelete.lengthOfLastWord(""))
    @Test fun onlySpaces() = assertEquals(3, WordDelete.lengthOfLastWord("   "))
}
