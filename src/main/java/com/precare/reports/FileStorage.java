package com.precare.reports;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.precare.config.PreCareProperties;

/**
 * Where uploaded report files live. This implementation uses a local directory (mount a volume in
 * containers). To use S3 / GCS / Azure Blob, replace this class; callers only see storage keys,
 * never filesystem paths, and files are served only through the authenticated API.
 */
@Component
public class FileStorage {

    private final Path root;

    public FileStorage(PreCareProperties props) throws IOException {
        this.root = Path.of(props.storage().localDir()).toAbsolutePath().normalize();
        Files.createDirectories(root);
    }

    /** Stores the stream and returns an opaque key such as {@code 3f2a...e1.pdf}. */
    public String store(InputStream in, String extension) throws IOException {
        String key = UUID.randomUUID().toString().replace("-", "") + extension;
        Files.copy(in, resolve(key), StandardCopyOption.REPLACE_EXISTING);
        return key;
    }

    public Path resolve(String key) {
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return p;
    }

    public void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException ignored) {
            // best effort
        }
    }
}
