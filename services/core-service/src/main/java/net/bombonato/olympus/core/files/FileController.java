package net.bombonato.olympus.core.files;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.web.ApiException;

@RestController
@RequestMapping("/files")
public class FileController {

    private final FileService files;

    public FileController(FileService files) {
        this.files = files;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<FileMetaResponse> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("entity") String entity,
            @RequestParam("entityId") String entityId,
            @RequestParam(value = "publicRead", defaultValue = "false") boolean publicRead) {
        FileMetaResponse meta = files.upload(CurrentUser.get(), file, entity, entityId, publicRead);
        return ResponseEntity.status(HttpStatus.CREATED).body(meta);
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<FileMetaResponse> list(@RequestParam String entity, @RequestParam String entityId) {
        return files.list(CurrentUser.get(), entity, entityId);
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public FileMetaResponse get(@PathVariable UUID id) {
        return files.get(CurrentUser.get(), id);
    }

    /**
     * Public at the filter ({@code olympus.public-paths}). A bearer token, when present, is still
     * parsed, so {@link CurrentUser#find()} sees the principal; anonymous callers are allowed only
     * when the file is marked {@code publicRead}.
     */
    @GetMapping("/{id}/content")
    public ResponseEntity<FileSystemResource> content(@PathVariable UUID id) throws IOException {
        StoredFileContent content = files.open(CurrentUser.find().orElse(null), id);
        if (!Files.exists(content.path()) || !Files.isRegularFile(content.path())) {
            throw ApiException.notFound("File");
        }
        CacheControl cache = content.publicRead()
                ? CacheControl.maxAge(Duration.ofDays(1)).cachePublic()
                : CacheControl.noStore().cachePrivate();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.contentType()))
                .contentLength(Files.size(content.path()))
                .header(HttpHeaders.CONTENT_DISPOSITION, FileStoragePaths.inlineDisposition(content.originalName()))
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(cache)
                .body(new FileSystemResource(content.path()));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        files.delete(CurrentUser.get(), id);
        return ResponseEntity.noContent().build();
    }
}
