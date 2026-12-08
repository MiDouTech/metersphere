package io.metersphere.project.service;


import io.metersphere.project.dto.environment.ssl.KeyStoreEntry;
import io.metersphere.sdk.constants.LocalRepositoryDir;
import io.metersphere.sdk.exception.MSException;
import io.metersphere.sdk.util.JSON;
import io.metersphere.sdk.util.LogUtils;
import io.metersphere.sdk.util.MsFileUtils;
import io.metersphere.sdk.util.Translator;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
@Transactional(rollbackFor = Exception.class)
public class CommandService {

    public static final long MAX_KEYSTORE_FILE_SIZE_MB = 10L;
    public static final String KEYSTORE_TEMP_FILE_PREFIX = "metersphere-keystore-";
    private static final long MAX_KEYSTORE_FILE_SIZE_BYTES = MAX_KEYSTORE_FILE_SIZE_MB * 1024 * 1024;
    private static final long KEYTOOL_TIMEOUT_SECONDS = 15L;
    private static final long KEYTOOL_TERMINATION_TIMEOUT_SECONDS = 1L;
    private static final int COPY_BUFFER_SIZE = 8192;

    public static String createFile(MultipartFile bodyFile) {
        if (bodyFile == null || bodyFile.isEmpty()) {
            throw new MSException(Translator.get("upload_fail"));
        }
        if (bodyFile.getSize() > MAX_KEYSTORE_FILE_SIZE_BYTES) {
            throw new MSException(Translator.get("file_upload.size_limit"));
        }
        MsFileUtils.validateFileName(bodyFile.getOriginalFilename());
        Path file = null;
        try {
            Path directory = Path.of(LocalRepositoryDir.getSystemTempDir()).toAbsolutePath().normalize();
            Files.createDirectories(directory);
            file = Files.createTempFile(directory, KEYSTORE_TEMP_FILE_PREFIX, ".tmp");
            try (InputStream in = bodyFile.getInputStream(); OutputStream out = Files.newOutputStream(file)) {
                copyWithinLimit(in, out);
            }
            return file.toString();
        } catch (IOException | RuntimeException e) {
            deleteTempFile(file);
            if (e instanceof MSException msException) {
                throw msException;
            }
            LogUtils.error("Keystore upload failed, category={}", "temp_file_io_failure");
            throw new MSException(Translator.get("upload_fail"));
        }
    }

    public List<KeyStoreEntry> getEntry(String password, MultipartFile file) {
        Path path = null;
        Process process = null;
        FutureTask<List<KeyStoreEntry>> outputTask = null;
        Thread outputReader = null;
        try {
            path = Path.of(createFile(file));
            // 执行验证指令
            if (StringUtils.isNotEmpty(password)) {
                password = JSON.parseObject(password, String.class);
            }
            if (password == null) {
                password = StringUtils.EMPTY;
            }
            String[] args = {"keytool", "-rfc", "-list", "-keystore", path.toString(), "-storepass", password};
            process = new ProcessBuilder(args).redirectErrorStream(true).start();
            process.getOutputStream().close();
            Process startedProcess = process;
            outputTask = new FutureTask<>(() -> readKeyStoreEntries(startedProcess.getInputStream()));
            outputReader = Thread.ofVirtual().name("keystore-keytool-output").start(outputTask);
            if (!process.waitFor(KEYTOOL_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new TimeoutException("Keytool inspection exceeded deadline");
            }
            return outputTask.get(KEYTOOL_TERMINATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LogUtils.warn("Keystore inspection failed, category={}", failureCategory(e));
            return null;
        } finally {
            terminateProcess(process);
            if (outputTask != null && !outputTask.isDone()) {
                outputTask.cancel(true);
            }
            if (outputReader != null && outputReader.isAlive()) {
                outputReader.interrupt();
            }
            deleteTempFile(path);
        }
    }

    private static void copyWithinLimit(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        long copied = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            copied += read;
            if (copied > MAX_KEYSTORE_FILE_SIZE_BYTES) {
                throw new MSException(Translator.get("file_upload.size_limit"));
            }
            out.write(buffer, 0, read);
        }
    }

    private static List<KeyStoreEntry> readKeyStoreEntries(InputStream inputStream) throws IOException {
        List<KeyStoreEntry> dtoList = new LinkedList<>();
        boolean passwordError = false;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream))) {
            String line;
            KeyStoreEntry dto = null;
            while ((line = reader.readLine()) != null) {
                if (line.contains("keystore password was incorrect")) {
                    passwordError = true;
                }
                if (line.startsWith("别名") || line.startsWith("Alias name")) {
                    if (dto != null) {
                        dtoList.add(dto);
                    }
                    dto = new KeyStoreEntry();
                    dto.setOriginalAsName(valueAfterSeparator(line));
                }
                if ((line.startsWith("条目类型") || line.startsWith("Entry type")) && dto != null) {
                    dto.setType(valueAfterSeparator(line));
                }
            }
            if (dto != null) {
                dtoList.add(dto);
            }
        }
        if (passwordError) {
            throw new MSException(Translator.get("ssl_password_error"));
        }
        return dtoList;
    }

    private static String valueAfterSeparator(String line) {
        int separator = line.indexOf(':');
        return separator < 0 ? StringUtils.EMPTY : line.substring(separator + 1);
    }

    private static void terminateProcess(Process process) {
        if (process == null || !process.isAlive()) {
            return;
        }
        process.destroy();
        try {
            if (!process.waitFor(KEYTOOL_TERMINATION_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(KEYTOOL_TERMINATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private static void deleteTempFile(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            LogUtils.warn("Keystore temporary cleanup failed, category={}", "temp_file_io_failure");
        }
    }

    private static String failureCategory(Exception exception) {
        Throwable cause = exception instanceof ExecutionException && exception.getCause() != null
                ? exception.getCause() : exception;
        if (cause instanceof TimeoutException) {
            return "timeout";
        }
        if (cause instanceof InterruptedException) {
            return "interrupted";
        }
        if (cause instanceof MSException) {
            return "keytool_rejected";
        }
        if (cause instanceof IOException) {
            return "process_io_failure";
        }
        return "processing_failure";
    }
}
