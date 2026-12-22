package io.github.kabrapratik28.thumbfree.app

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CrashGuardTest {
    // The record says where a crash was, never its message: a message can carry the text of a take.
    @Test
    fun describeKeepsTheClassAndFramesButNotTheMessage() {
        val e = IllegalStateException("secret words from a take", RuntimeException("more words"))
        val line = CrashGuard.describe(e)
        assertThat(line).contains("java.lang.IllegalStateException at ")
        assertThat(line).contains("java.lang.RuntimeException")
        assertThat(line).contains("CrashGuardTest.describeKeepsTheClassAndFramesButNotTheMessage")
        assertThat(line).doesNotContain("secret")
        assertThat(line).doesNotContain("more words")
    }
}
