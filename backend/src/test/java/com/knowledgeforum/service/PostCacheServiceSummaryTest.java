package com.knowledgeforum.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 列表摘要是用户第一眼看到的纯文本，不能直接暴露 Markdown 标记或整段代码。 */
class PostCacheServiceSummaryTest {

    @Test
    void plainTextFallbackKeepsExistingBehavior() {
        assertEquals("原始正文", PostCacheService.resolveSummary("", "  原始正文  "));
        assertEquals("原始正文", PostCacheService.resolveSummary(null, "原始正文", "PLAIN"));
    }

    @Test
    void markdownFallbackProducesReadablePlainTextWithoutCodeFences() {
        String markdown = """
                # Redis 缓存一致性

                **先更新数据库**，再[删除缓存](https://example.com/invalidation)。

                ```java
                cache.delete(key);
                ```

                - 极端情况下允许短暂不一致
                """;

        String summary = PostCacheService.resolveSummary("", markdown, "MARKDOWN");

        assertTrue(summary.startsWith("Redis 缓存一致性 先更新数据库，再删除缓存。"));
        assertTrue(summary.contains("极端情况下允许短暂不一致"));
        assertFalse(summary.contains("cache.delete"));
        assertFalse(summary.contains("#"));
        assertFalse(summary.contains("**"));
        assertFalse(summary.contains("```"));
    }

    @Test
    void explicitSummaryIsNeverRewrittenAndFallbackIsBounded() {
        assertEquals("  作者写的摘要  ", PostCacheService.resolveSummary("  作者写的摘要  ", "# ignored", "MARKDOWN"));
        assertEquals(120, PostCacheService.resolveSummary("", "字".repeat(300), "PLAIN").length());
        assertEquals("", PostCacheService.resolveSummary("", null, "MARKDOWN"));
    }
}
