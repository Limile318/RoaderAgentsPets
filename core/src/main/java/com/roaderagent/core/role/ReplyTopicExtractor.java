package com.roaderagent.core.role;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Maps a verified current-turn text field to one fixed topic label. The extractor only reads
 * already-bounded text supplied by the trusted adapter and requires an explicit, specific
 * marker; a single ambiguous keyword is not enough. The original text is never stored or sent.
 */
public final class ReplyTopicExtractor
{
    private static final int MAX_SCAN = 4000;

    private static final List<String> TEST_MARKERS = List.of(
            "测试通过", "测试失败", "单元测试", "集成测试", "测试用例",
            "tests pass", "tests passed", "test passed", "test failed",
            "test suite", "unit test", "integration test");
    private static final List<String> DOCS_MARKERS = List.of(
            "更新文档", "文档更新", "编写文档", "readme", "documentation");
    private static final List<String> BUILD_MARKERS = List.of(
            "构建通过", "构建失败", "编译通过", "编译失败", "build succeeded",
            "build failed", "compile succeeded", "compile failed");
    private static final List<String> REVIEW_MARKERS = List.of(
            "代码审查", "审查完成", "code review", "reviewed the change");

    private ReplyTopicExtractor()
    {
    }

    /**
     * Extracts one topic from a current-turn text.
     *
     * @param text bounded current-turn text, may be null
     * @return fixed topic label or empty
     */
    public static Optional<ReplyEventFacts.Topic> extract(String text)
    {
        if (text == null || text.isBlank())
        {
            return Optional.empty();
        }
        String scanned = text.length() > MAX_SCAN ? text.substring(0, MAX_SCAN) : text;
        String normalized = scanned.toLowerCase(Locale.ROOT);
        if (containsAny(normalized, TEST_MARKERS))
        {
            return Optional.of(ReplyEventFacts.Topic.TEST);
        }
        if (containsAny(normalized, DOCS_MARKERS))
        {
            return Optional.of(ReplyEventFacts.Topic.DOCS);
        }
        if (containsAny(normalized, BUILD_MARKERS))
        {
            return Optional.of(ReplyEventFacts.Topic.BUILD);
        }
        if (containsAny(normalized, REVIEW_MARKERS))
        {
            return Optional.of(ReplyEventFacts.Topic.REVIEW);
        }
        return Optional.empty();
    }

    private static boolean containsAny(String text, List<String> markers)
    {
        for (String marker : markers)
        {
            if (text.contains(marker))
            {
                return true;
            }
        }
        return false;
    }
}
