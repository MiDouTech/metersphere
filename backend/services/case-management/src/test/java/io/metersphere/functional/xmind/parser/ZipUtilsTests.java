package io.metersphere.functional.xmind.parser;

import org.apache.commons.compress.archivers.zip.UnixStat;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZipUtilsTests {
    private static final String ZEN_CONTENT = "[{\"id\":\"sheet\",\"rootTopic\":{\"id\":\"topic\",\"title\":\"Root\"}}]";
    private static final String LEGACY_CONTENT = "<xmap-content xmlns=\"urn:xmind:xmap:xmlns:content:2.0\">"
            + "<sheet id=\"sheet\"><topic id=\"topic\"><title>Root</title></topic></sheet></xmap-content>";

    @Test
    void readsOnlyRequiredMetadata() throws Exception {
        byte[] archive = zip(Map.of(
                "content.json", ZEN_CONTENT.getBytes(StandardCharsets.UTF_8),
                "content.xml", LEGACY_CONTENT.getBytes(StandardCharsets.UTF_8),
                "comments.xml", "<comments/>".getBytes(StandardCharsets.UTF_8),
                "Thumbnails/thumbnail.png", new byte[]{1, 2, 3}
        ));

        Map<String, String> contents = ZipUtils.getContents(new ByteArrayInputStream(archive), archive.length);

        assertEquals(3, contents.size());
        assertEquals(ZEN_CONTENT, contents.get("content.json"));
        assertFalse(contents.containsKey("Thumbnails/thumbnail.png"));
    }

    @Test
    void preservesZenAndLegacyParsing() throws Exception {
        byte[] zen = zip(Map.of("content.json", ZEN_CONTENT.getBytes(StandardCharsets.UTF_8)));
        byte[] legacy = zip(Map.of("content.xml", LEGACY_CONTENT.getBytes(StandardCharsets.UTF_8)));

        assertEquals(1, XMindParser.parseJson(new MockMultipartFile("file", "valid.xmind", null, zen)).size());
        assertEquals(1, XMindParser.parseJson(new MockMultipartFile("file", "legacy.xmind", null, legacy)).size());
    }

    @Test
    void rejectsCompressedSizeLimit() throws Exception {
        byte[] archive = zip(Map.of("content.json", ZEN_CONTENT.getBytes(StandardCharsets.UTF_8)));
        ZipUtils.ArchiveLimits limits = limits(archive.length - 1L, 10, 1024, 4096, 100, 1024, 8, 1_000_000_000);

        assertRejected("compressed_size", archive, limits);
    }

    @Test
    void rejectsEntryCountLimit() throws Exception {
        byte[] archive = zip(Map.of("content.json", new byte[]{1}, "metadata.json", new byte[]{2}));
        ZipUtils.ArchiveLimits limits = limits(4096, 1, 1024, 4096, 100, 1024, 8, 1_000_000_000);

        assertRejected("entry_count", archive, limits);
    }

    @Test
    void rejectsPerEntryLimit() throws Exception {
        byte[] archive = zip(Map.of("content.json", new byte[17]));
        ZipUtils.ArchiveLimits limits = limits(4096, 10, 16, 4096, 100, 1024, 8, 1_000_000_000);

        assertRejected("entry_size", archive, limits);
    }

    @Test
    void rejectsTotalExpandedLimit() throws Exception {
        byte[] archive = zip(Map.of("content.json", new byte[12], "metadata.json", new byte[12]));
        ZipUtils.ArchiveLimits limits = limits(4096, 10, 16, 20, 100, 1024, 8, 1_000_000_000);

        assertRejected("expanded_size", archive, limits);
    }

    @Test
    void rejectsCompressionRatioLimit() throws Exception {
        byte[] archive = zip(Map.of("content.json", new byte[4096]));
        ZipUtils.ArchiveLimits limits = limits(8192, 10, 8192, 8192, 2, 0, 8, 1_000_000_000);

        assertRejected("compression_ratio", archive, limits);
    }

    @Test
    void rejectsDeepPathsAndLinks() throws Exception {
        byte[] deepPath = zip(Map.of("a/b/content.json", new byte[]{1}));
        ZipUtils.ArchiveLimits shallow = limits(4096, 10, 1024, 4096, 100, 1024, 2, 1_000_000_000);
        assertRejected("path_depth", deepPath, shallow);

        byte[] link = zipLink("content.json", "target");
        assertRejected("entry_type", link, limits(4096, 10, 1024, 4096, 100, 1024, 8, 1_000_000_000));
    }

    @Test
    void rejectsExpiredProcessingDeadline() throws Exception {
        byte[] archive = zip(Map.of("content.json", new byte[]{1}));
        ZipUtils.ArchiveLimits limits = limits(4096, 10, 1024, 4096, 100, 1024, 8, 1);
        AtomicLong clock = new AtomicLong();

        IOException error = assertThrows(IOException.class, () -> ZipUtils.getContents(
                new ByteArrayInputStream(archive), archive.length, limits, () -> clock.getAndAdd(2)));

        assertTrue(error.getMessage().contains("processing_deadline"));
    }

    private static void assertRejected(String reason, byte[] archive,
                                       ZipUtils.ArchiveLimits limits) {
        IOException error = assertThrows(IOException.class, () -> ZipUtils.getContents(
                new ByteArrayInputStream(archive), archive.length, limits, System::nanoTime));
        assertTrue(error.getMessage().contains(reason));
    }

    private static ZipUtils.ArchiveLimits limits(long archiveBytes, int entries, long entryBytes,
                                                  long expandedBytes, long ratio, long ratioGrace,
                                                  int depth, long processingNanos) {
        return new ZipUtils.ArchiveLimits(archiveBytes, entries, entryBytes, expandedBytes,
                ratio, ratioGrace, depth, processingNanos);
    }

    private static byte[] zip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipArchiveOutputStream zip = new ZipArchiveOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> item : new LinkedHashMap<>(entries).entrySet()) {
                zip.putArchiveEntry(new ZipArchiveEntry(item.getKey()));
                zip.write(item.getValue());
                zip.closeArchiveEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static byte[] zipLink(String name, String target) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipArchiveOutputStream zip = new ZipArchiveOutputStream(bytes)) {
            ZipArchiveEntry link = new ZipArchiveEntry(name);
            link.setUnixMode(UnixStat.LINK_FLAG | UnixStat.DEFAULT_LINK_PERM);
            zip.putArchiveEntry(link);
            zip.write(target.getBytes(StandardCharsets.UTF_8));
            zip.closeArchiveEntry();
        }
        return bytes.toByteArray();
    }
}
