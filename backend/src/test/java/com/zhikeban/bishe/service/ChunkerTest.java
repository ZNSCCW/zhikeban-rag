package com.zhikeban.bishe.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * `Chunker` 单测——段落优先切片：段落能装就装，装不下才断，
 * 单段超长时退化为定长窗口并保留重叠。
 */
class ChunkerTest {

    @Test
    void blankOrNullTextYieldsNoChunks() {
        assertThat(Chunker.split(null, 100, 10)).isEmpty();
        assertThat(Chunker.split("   \n\n  ", 100, 10)).isEmpty();
    }

    @Test
    void nonPositiveSizeIsRejected() {
        assertThatThrownBy(() -> Chunker.split("abc", 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shortParagraphsArePackedIntoOneChunk() {
        List<String> chunks = Chunker.split("aaa\nbbb\nccc", 10, 0);

        assertThat(chunks).containsExactly("aaa\nbbb", "ccc");
    }

    @Test
    void carriageReturnsAreNormalised() {
        assertThat(Chunker.split("a\r\nb\r\nc", 100, 0)).containsExactly("a\nb\nc");
    }

    @Test
    void anOverlongParagraphIsSplitIntoWindowsWithOverlap() {
        List<String> chunks = Chunker.split("0123456789", 6, 2);

        assertThat(chunks).containsExactly("012345", "456789");
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(6));
    }

    @Test
    void everyChunkRespectsTheBudgetUnlessItIsASingleOversizedSentence() {
        String text = "第一段内容比较长需要占满预算。\n第二段也不短。\n第三段。";
        List<String> chunks = Chunker.split(text, 12, 2);

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(12));
        assertThat(String.join("", chunks)).contains("第一段").contains("第三段");
    }

    @Test
    void overlapIsCappedBelowTheChunkSize() {
        // overlap >= size 不允许 ⇒ 步长至少为 1，不能死循环
        List<String> chunks = Chunker.split("abcdefghij", 4, 99);

        assertThat(chunks).isNotEmpty();
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(4));
    }
}
