package io.github.kabrapratik28.thumbfree.core.text

/** The Backspace button's word: what deleting one word before the cursor removes. */
object WordDelete {
    /**
     * How many characters before the cursor make up the last word of [before] and the spaces after it: "see you " gives
     * 4, "see you" gives 3. Punctuation counts as part of the word; an all-space text gives its length.
     */
    fun lengthOfLastWord(before: String): Int {
        var i = before.length
        while (i > 0 && before[i - 1].isWhitespace()) i--
        while (i > 0 && !before[i - 1].isWhitespace()) i--
        return before.length - i
    }
}
