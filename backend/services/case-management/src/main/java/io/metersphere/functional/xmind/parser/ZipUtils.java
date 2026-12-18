package io.metersphere.functional.xmind.parser;

import org.apache.commons.compress.archivers.zip.UnixStat;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * Reads the bounded set of metadata files used by the XMind parser.
 */
public class ZipUtils {
    private static final List<String> CONTENT_FILES = List.of(
            XMindParser.CONTENT_JSON,
            XMindParser.CONTENT_XML,
            XMindParser.COMMENTS_XML
    );
    private static final ArchiveLimits DEFAULT_LIMITS = new ArchiveLimits(
            20L * 1024 * 1024,
            1024,
            16L * 1024 * 1024,
            64L * 1024 * 1024,
            100,
            1024L * 1024,
            8,
            10L * 1_000_000_000
    );
    private static final int BUFFER_SIZE = 8192;
    private static final int UNIX_FILE_TYPE_MASK = 0170000;
    private static final int MAX_ENTRY_NAME_LENGTH = 512;
    private static final int END_OF_CENTRAL_DIRECTORY_SIGNATURE = 0x06054b50;
    private static final int CENTRAL_DIRECTORY_ENTRY_SIGNATURE = 0x02014b50;
    private static final int END_OF_CENTRAL_DIRECTORY_SIZE = 22;
    private static final int MAX_ZIP_COMMENT_LENGTH = 65535;
    private static final Charset ZIP_LEGACY_CHARSET = Charset.forName("Cp437");

    private ZipUtils() {
    }

    /**
     * Copies a compressed upload into a small temporary file so the central directory can be
     * inspected for links and declared sizes. Only selected metadata is decompressed afterward.
     */
    public static Map<String, String> getContents(InputStream input, long compressedSize) throws IOException {
        return getContents(input, compressedSize, DEFAULT_LIMITS, System::nanoTime);
    }

    public static Map<String, String> getContents(File file) throws IOException {
        return getContents(file, DEFAULT_LIMITS, System::nanoTime);
    }

    static Map<String, String> getContents(InputStream input, long compressedSize,
                                           ArchiveLimits limits, LongSupplier nanoTime) throws IOException {
        long startedAt = nanoTime.getAsLong();
        checkCompressedSize(compressedSize, limits);
        Path temporaryArchive = Files.createTempFile("XMind-", ".zip");
        try {
            long copied = 0;
            byte[] buffer = new byte[BUFFER_SIZE];
            try (OutputStream output = Files.newOutputStream(temporaryArchive)) {
                int read;
                while ((read = input.read(buffer)) != -1) {
                    checkDeadline(startedAt, limits, nanoTime);
                    copied = addWithinLimit(copied, read, limits.maxArchiveBytes(), "compressed_size");
                    output.write(buffer, 0, read);
                }
            }
            if (copied != compressedSize) {
                throw rejected("compressed_size_mismatch");
            }
            return readArchive(temporaryArchive.toFile(), limits, nanoTime, startedAt);
        } finally {
            Files.deleteIfExists(temporaryArchive);
        }
    }

    static Map<String, String> getContents(File file, ArchiveLimits limits,
                                           LongSupplier nanoTime) throws IOException {
        if (file == null || !file.isFile()) {
            throw rejected("invalid_file");
        }
        checkCompressedSize(file.length(), limits);
        long startedAt = nanoTime.getAsLong();
        return readArchive(file, limits, nanoTime, startedAt);
    }

    private static Map<String, String> readArchive(File file, ArchiveLimits limits,
                                                    LongSupplier nanoTime, long startedAt) throws IOException {
        preflightCentralDirectory(file, limits, nanoTime, startedAt);
        Map<String, ZipArchiveEntry> selectedEntries = new HashMap<>();
        Set<String> names = new HashSet<>();
        long declaredExpanded = 0;
        int entryCount = 0;

        try (ZipFile archive = new ZipFile(file)) {
            Enumeration<ZipArchiveEntry> entries = archive.getEntries();
            while (entries.hasMoreElements()) {
                checkDeadline(startedAt, limits, nanoTime);
                ZipArchiveEntry entry = entries.nextElement();
                entryCount++;
                if (entryCount > limits.maxEntries()) {
                    throw rejected("entry_count");
                }
                validateEntry(entry, archive, names, limits);

                long expandedSize = entry.getSize();
                if (expandedSize > limits.maxEntryBytes()) {
                    throw rejected("entry_size");
                }
                declaredExpanded = addWithinLimit(
                        declaredExpanded, expandedSize, limits.maxExpandedBytes(), "expanded_size");
                checkCompressionRatio(expandedSize, entry.getCompressedSize(), limits);

                if (CONTENT_FILES.contains(entry.getName())) {
                    selectedEntries.put(entry.getName(), entry);
                }
            }

            Map<String, String> contents = new HashMap<>(CONTENT_FILES.size());
            long actualExpanded = 0;
            byte[] buffer = new byte[BUFFER_SIZE];
            for (String contentFile : CONTENT_FILES) {
                ZipArchiveEntry entry = selectedEntries.get(contentFile);
                if (entry == null) {
                    continue;
                }
                ByteArrayOutputStream content = new ByteArrayOutputStream((int) Math.min(entry.getSize(), BUFFER_SIZE));
                long entryExpanded = 0;
                try (InputStream entryInput = archive.getInputStream(entry)) {
                    int read;
                    while ((read = entryInput.read(buffer)) != -1) {
                        checkDeadline(startedAt, limits, nanoTime);
                        entryExpanded = addWithinLimit(
                                entryExpanded, read, limits.maxEntryBytes(), "entry_size");
                        actualExpanded = addWithinLimit(
                                actualExpanded, read, limits.maxExpandedBytes(), "expanded_size");
                        content.write(buffer, 0, read);
                    }
                }
                if (entryExpanded != entry.getSize()) {
                    throw rejected("entry_size_mismatch");
                }
                contents.put(contentFile, content.toString(StandardCharsets.UTF_8));
            }
            return contents;
        }
    }

    private static void validateEntry(ZipArchiveEntry entry, ZipFile archive, Set<String> names,
                                      ArchiveLimits limits) throws IOException {
        String name = entry.getName();
        validateEntryName(name, entry.isDirectory(), names, limits);

        int fileType = entry.getUnixMode() & UNIX_FILE_TYPE_MASK;
        boolean regularFile = fileType == 0 || fileType == UnixStat.FILE_FLAG;
        boolean directory = entry.isDirectory() && (fileType == 0 || fileType == UnixStat.DIR_FLAG);
        boolean validType = entry.isDirectory() ? directory : regularFile;
        if (entry.isUnixSymlink() || !validType || !archive.canReadEntryData(entry)
                || entry.getSize() < 0 || entry.getCompressedSize() < 0
                || (entry.isDirectory() && entry.getSize() != 0)) {
            throw rejected("entry_type");
        }
    }

    /**
     * Validates the bounded central directory before ZipFile creates an in-memory entry index.
     * ZIP64 and split archives are unnecessary within the compressed-size budget and are rejected.
     */
    private static void preflightCentralDirectory(File file, ArchiveLimits limits,
                                                  LongSupplier nanoTime, long startedAt) throws IOException {
        try (RandomAccessFile archive = new RandomAccessFile(file, "r")) {
            long endRecordOffset = findEndRecord(archive, limits, nanoTime, startedAt);
            archive.seek(endRecordOffset + 4);
            int diskNumber = readUnsignedShort(archive);
            int centralDirectoryDisk = readUnsignedShort(archive);
            int entriesOnDisk = readUnsignedShort(archive);
            int entryCount = readUnsignedShort(archive);
            long centralDirectorySize = readUnsignedInt(archive);
            long centralDirectoryOffset = readUnsignedInt(archive);
            int commentLength = readUnsignedShort(archive);

            if (diskNumber != 0 || centralDirectoryDisk != 0 || entriesOnDisk != entryCount
                    || entryCount == 0xffff || centralDirectorySize == 0xffffffffL
                    || centralDirectoryOffset == 0xffffffffL
                    || endRecordOffset + END_OF_CENTRAL_DIRECTORY_SIZE + commentLength != archive.length()
                    || centralDirectoryOffset > endRecordOffset
                    || centralDirectorySize != endRecordOffset - centralDirectoryOffset) {
                throw rejected("central_directory");
            }

            if (entryCount > limits.maxEntries()) {
                throw rejected("entry_count");
            }
            archive.seek(centralDirectoryOffset);
            Set<String> names = new HashSet<>();
            long declaredExpanded = 0;
            for (int index = 0; index < entryCount; index++) {
                checkDeadline(startedAt, limits, nanoTime);
                if (archive.getFilePointer() > endRecordOffset - 46
                        || readLittleEndianInt(archive) != CENTRAL_DIRECTORY_ENTRY_SIGNATURE) {
                    throw rejected("central_directory");
                }
                int versionMadeBy = readUnsignedShort(archive);
                readUnsignedShort(archive); // minimum version
                int flags = readUnsignedShort(archive);
                readUnsignedShort(archive); // compression method
                readUnsignedShort(archive); // modification time
                readUnsignedShort(archive); // modification date
                readUnsignedInt(archive); // CRC-32
                long compressedSize = readUnsignedInt(archive);
                long expandedSize = readUnsignedInt(archive);
                int nameLength = readUnsignedShort(archive);
                int extraLength = readUnsignedShort(archive);
                int entryCommentLength = readUnsignedShort(archive);
                int startDisk = readUnsignedShort(archive);
                readUnsignedShort(archive); // internal attributes
                long externalAttributes = readUnsignedInt(archive);
                long localHeaderOffset = readUnsignedInt(archive);

                long variableLength = (long) nameLength + extraLength + entryCommentLength;
                if (nameLength == 0 || nameLength > MAX_ENTRY_NAME_LENGTH || startDisk != 0
                        || compressedSize == 0xffffffffL || expandedSize == 0xffffffffL
                        || localHeaderOffset == 0xffffffffL || localHeaderOffset >= centralDirectoryOffset
                        || archive.getFilePointer() > endRecordOffset - variableLength) {
                    throw rejected("central_directory");
                }
                byte[] encodedName = new byte[nameLength];
                archive.readFully(encodedName);
                archive.seek(archive.getFilePointer() + extraLength + entryCommentLength);

                Charset nameCharset = (flags & (1 << 11)) != 0 ? StandardCharsets.UTF_8 : ZIP_LEGACY_CHARSET;
                String name = new String(encodedName, nameCharset);
                boolean directory = name.endsWith("/");
                validateEntryName(name, directory, names, limits);
                validateCentralEntryType(versionMadeBy, externalAttributes, directory, expandedSize);
                if ((flags & 1) != 0) {
                    throw rejected("entry_type");
                }
                if (expandedSize > limits.maxEntryBytes()) {
                    throw rejected("entry_size");
                }
                declaredExpanded = addWithinLimit(
                        declaredExpanded, expandedSize, limits.maxExpandedBytes(), "expanded_size");
                checkCompressionRatio(expandedSize, compressedSize, limits);
            }
            if (archive.getFilePointer() != endRecordOffset) {
                throw rejected("central_directory");
            }
        }
    }

    private static long findEndRecord(RandomAccessFile archive, ArchiveLimits limits,
                                      LongSupplier nanoTime, long startedAt) throws IOException {
        long firstCandidate = archive.length() - END_OF_CENTRAL_DIRECTORY_SIZE;
        long lastCandidate = Math.max(0,
                archive.length() - END_OF_CENTRAL_DIRECTORY_SIZE - MAX_ZIP_COMMENT_LENGTH);
        for (long offset = firstCandidate; offset >= lastCandidate; offset--) {
            if ((offset & 1023) == 0) {
                checkDeadline(startedAt, limits, nanoTime);
            }
            archive.seek(offset);
            if (readLittleEndianInt(archive) == END_OF_CENTRAL_DIRECTORY_SIGNATURE) {
                archive.seek(offset + 20);
                int commentLength = readUnsignedShort(archive);
                if (offset + END_OF_CENTRAL_DIRECTORY_SIZE + commentLength == archive.length()) {
                    return offset;
                }
            }
        }
        throw rejected("central_directory");
    }

    private static void validateEntryName(String name, boolean directory, Set<String> names,
                                          ArchiveLimits limits) throws IOException {
        if (name == null || name.isEmpty() || name.length() > MAX_ENTRY_NAME_LENGTH
                || name.startsWith("/") || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0
                || !names.add(name)) {
            throw rejected("entry_name");
        }
        String path = directory && name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        String[] segments = path.split("/", -1);
        if (segments.length > limits.maxPathDepth()) {
            throw rejected("path_depth");
        }
        for (int i = 0; i < segments.length; i++) {
            String segment = segments[i];
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")
                    || (i == 0 && segment.matches("[A-Za-z]:.*"))) {
                throw rejected("entry_name");
            }
        }
    }

    private static void validateCentralEntryType(int versionMadeBy, long externalAttributes,
                                                 boolean directory, long expandedSize) throws IOException {
        int platform = versionMadeBy >>> 8;
        int fileType = (int) (externalAttributes >>> 16) & UNIX_FILE_TYPE_MASK;
        boolean unixPlatform = platform == ZipArchiveEntry.PLATFORM_UNIX || platform == 19;
        boolean regularFile = !unixPlatform || fileType == 0 || fileType == UnixStat.FILE_FLAG;
        boolean regularDirectory = directory
                && (!unixPlatform || fileType == 0 || fileType == UnixStat.DIR_FLAG);
        boolean validType = directory ? regularDirectory : regularFile;
        if (!validType || (directory && expandedSize != 0)) {
            throw rejected("entry_type");
        }
    }

    private static int readUnsignedShort(RandomAccessFile archive) throws IOException {
        int first = archive.read();
        int second = archive.read();
        if ((first | second) < 0) {
            throw rejected("central_directory");
        }
        return first | (second << 8);
    }

    private static long readUnsignedInt(RandomAccessFile archive) throws IOException {
        return Integer.toUnsignedLong(readLittleEndianInt(archive));
    }

    private static int readLittleEndianInt(RandomAccessFile archive) throws IOException {
        int first = archive.read();
        int second = archive.read();
        int third = archive.read();
        int fourth = archive.read();
        if ((first | second | third | fourth) < 0) {
            throw rejected("central_directory");
        }
        return first | (second << 8) | (third << 16) | (fourth << 24);
    }

    private static void checkCompressedSize(long compressedSize, ArchiveLimits limits) throws IOException {
        if (compressedSize <= 0 || compressedSize > limits.maxArchiveBytes()) {
            throw rejected("compressed_size");
        }
    }

    private static void checkCompressionRatio(long expandedSize, long compressedSize,
                                              ArchiveLimits limits) throws IOException {
        if (expandedSize <= limits.ratioGraceBytes()) {
            return;
        }
        if (compressedSize == 0 || expandedSize > compressedSize * limits.maxCompressionRatio()) {
            throw rejected("compression_ratio");
        }
    }

    private static long addWithinLimit(long current, long increment, long limit,
                                       String reason) throws IOException {
        if (increment < 0 || current > limit - increment) {
            throw rejected(reason);
        }
        return current + increment;
    }

    private static void checkDeadline(long startedAt, ArchiveLimits limits,
                                      LongSupplier nanoTime) throws IOException {
        if (nanoTime.getAsLong() - startedAt > limits.maxProcessingNanos()) {
            throw rejected("processing_deadline");
        }
    }

    private static XMindArchiveException rejected(String reason) {
        return new XMindArchiveException(reason);
    }

    record ArchiveLimits(long maxArchiveBytes, int maxEntries, long maxEntryBytes,
                         long maxExpandedBytes, long maxCompressionRatio, long ratioGraceBytes,
                         int maxPathDepth, long maxProcessingNanos) {
    }

    static final class XMindArchiveException extends IOException {
        XMindArchiveException(String reason) {
            super("XMind archive rejected: " + reason);
        }
    }
}
