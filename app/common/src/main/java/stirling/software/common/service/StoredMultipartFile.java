package stirling.software.common.service;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;

/** An upload copied to {@link FileStorage}, readable after the request that sent it has ended. */
public record StoredMultipartFile(
        String fileId, Path path, String name, String originalFilename, String contentType)
        implements MultipartFile {

    @Override
    public String getName() {
        return name;
    }

    @Override
    public String getOriginalFilename() {
        return originalFilename;
    }

    @Override
    public String getContentType() {
        return contentType;
    }

    @Override
    public boolean isEmpty() {
        return getSize() == 0;
    }

    @Override
    public long getSize() {
        return path.toFile().length();
    }

    @Override
    public byte[] getBytes() throws IOException {
        return Files.readAllBytes(path);
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return Files.newInputStream(path);
    }

    @Override
    public Resource getResource() {
        return new FileSystemResource(path);
    }

    @Override
    public void transferTo(File destination) throws IOException {
        transferTo(destination.toPath());
    }

    @Override
    public void transferTo(Path destination) throws IOException {
        Files.copy(path, destination, StandardCopyOption.REPLACE_EXISTING);
    }
}
