package cn.iocoder.yudao.module.parking.image;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

@Component
public class LocalStorageProvider implements StorageProvider {
    private final Path root;

    public LocalStorageProvider(@Value("${mr.storage-directory}") String directory) {
        root = Path.of(directory).toAbsolutePath().normalize();
    }

    @Override
    public void store(String key, byte[] content) throws IOException {
        Files.createDirectories(root);
        Files.write(resolve(key), content, StandardOpenOption.CREATE_NEW);
    }

    @Override
    public Resource open(String key) throws IOException {
        Path file = resolve(key);
        if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new java.nio.file.NoSuchFileException(key);
        }
        return new FileSystemResource(file);
    }

    @Override
    public void remove(String key) throws IOException {
        Files.deleteIfExists(resolve(key));
    }

    private Path resolve(String key) {
        if (!key.matches("[a-f0-9]{32}")) {
            throw new IllegalArgumentException("Invalid image storage key");
        }
        return root.resolve(key);
    }
}
