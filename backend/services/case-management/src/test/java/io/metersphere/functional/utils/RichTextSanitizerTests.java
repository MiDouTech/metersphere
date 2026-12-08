package io.metersphere.functional.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RichTextSanitizerTests {

    @Test
    void removesActiveMarkupAndScriptableUrls() {
        String malicious = """
                <script>alert(1)</script>
                <p style="background:url(javascript:alert(1))" onclick="alert(1)">review</p>
                <a href="jav&#x09;ascript:alert(1)" target="_blank">link</a>
                <img src="data:text/html;base64,PHNjcmlwdD4=" onerror="alert(1)">
                <svg onload="alert(1)"><a href="javascript:alert(1)">svg</a></svg>
                <iframe srcdoc="<script>alert(1)</script>"></iframe>
                <object data="https://example.test/payload"></object>
                <embed src="https://example.test/payload">
                """;

        String sanitized = RichTextSanitizer.sanitize(malicious);

        assertAll(
                () -> assertFalse(sanitized.contains("<script")),
                () -> assertFalse(sanitized.contains("onclick")),
                () -> assertFalse(sanitized.contains("onerror")),
                () -> assertFalse(sanitized.contains("style=")),
                () -> assertFalse(sanitized.contains("javascript:")),
                () -> assertFalse(sanitized.contains("data:text/html")),
                () -> assertFalse(sanitized.contains("<svg")),
                () -> assertFalse(sanitized.contains("<iframe")),
                () -> assertFalse(sanitized.contains("<object")),
                () -> assertFalse(sanitized.contains("<embed")),
                () -> assertTrue(sanitized.contains("<p>review</p>")));
    }

    @Test
    void preservesSupportedEditorFormatting() {
        String richText = """
                <h2>Review title</h2>
                <p><strong>bold</strong> <em>emphasis</em> <u>underline</u></p>
                <ol start="2"><li>first</li><li>second</li></ol>
                <table><tbody><tr><th>name</th><td>value</td></tr></tbody></table>
                <a href="https://example.test/docs" title="docs">documentation</a>
                <img src="/api/review/image/1" alt="evidence" width="320" height="180">
                """;

        String sanitized = RichTextSanitizer.sanitize(richText);

        assertAll(
                () -> assertTrue(sanitized.contains("<h2>Review title</h2>")),
                () -> assertTrue(sanitized.contains("<strong>bold</strong>")),
                () -> assertTrue(sanitized.contains("<em>emphasis</em>")),
                () -> assertTrue(sanitized.contains("<u>underline</u>")),
                () -> assertTrue(sanitized.contains("<ol start=\"2\">")),
                () -> assertTrue(sanitized.contains("<table>")),
                () -> assertTrue(sanitized.contains("href=\"https://example.test/docs\"")),
                () -> assertTrue(sanitized.contains("target=\"_blank\"")),
                () -> assertTrue(sanitized.contains("rel=\"noopener noreferrer nofollow\"")),
                () -> assertTrue(sanitized.contains("src=\"/api/review/image/1\"")),
                () -> assertTrue(sanitized.contains("alt=\"evidence\"")));
    }
}
