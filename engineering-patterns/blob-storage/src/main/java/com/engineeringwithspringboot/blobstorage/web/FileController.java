package com.engineeringwithspringboot.blobstorage.web;

import com.engineeringwithspringboot.blobstorage.CompletedPart;
import com.engineeringwithspringboot.blobstorage.FileService;
import com.engineeringwithspringboot.blobstorage.UploadInstruction;
import com.engineeringwithspringboot.blobstorage.UploadResult;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/files")
public class FileController {

    static final int MAX_DOWNLOAD_TTL_MINUTES = 60;

    private final FileService fileService;

    public FileController(FileService fileService) {
        this.fileService = fileService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> proxyUpload(@RequestParam String strategy,
                                         @RequestParam String userId,
                                         @RequestPart MultipartFile file) throws IOException {
        var fileName = file.getOriginalFilename();
        var contentType = file.getContentType();
        if (file.isEmpty() || fileName == null || fileName.isBlank() || contentType == null) {
            throw new IllegalArgumentException("file must be non-empty with a name and content type");
        }
        var instruction = fileService.initiateUpload(strategy, userId,
                fileName, contentType, file.getSize());
        if (!(instruction instanceof UploadInstruction.ProxyUpload)) {
            throw new IllegalArgumentException("Strategy '" + strategy + "' uses POST /files/initiate");
        }
        fileService.uploadBytes(instruction.fileId(), file.getInputStream(), file.getSize());
        return toResponse(fileService.completeUpload(instruction.fileId()));
    }

    @PostMapping("/initiate")
    public InitiateResponse initiate(@RequestParam String strategy,
                                     @RequestParam String userId,
                                     @RequestParam String fileName,
                                     @RequestParam String contentType,
                                     @RequestParam long sizeBytes) {
        if (fileName.isBlank() || contentType.isBlank() || sizeBytes <= 0) {
            throw new IllegalArgumentException("fileName, contentType and a positive sizeBytes are required");
        }
        return InitiateResponse.from(fileService.initiateUpload(strategy, userId,
                fileName, contentType, sizeBytes));
    }

    @PutMapping("/{fileId}/complete")
    public ResponseEntity<?> complete(@PathVariable UUID fileId) {
        return toResponse(fileService.completeUpload(fileId));
    }

    public record CompleteMultipartRequest(String uploadId, List<CompletedPart> parts) {}

    @PutMapping("/{fileId}/multipart/complete")
    public ResponseEntity<?> completeMultipart(@PathVariable UUID fileId,
                                               @RequestBody CompleteMultipartRequest request) {
        fileService.completeMultipartUpload(fileId, request.uploadId(), request.parts());
        return toResponse(fileService.completeUpload(fileId));
    }

    @GetMapping("/{fileId}")
    public FileResponse getFile(@PathVariable UUID fileId) {
        return FileResponse.from(fileService.getFile(fileId));
    }

    @GetMapping("/{fileId}/download")
    public Map<String, String> download(@PathVariable UUID fileId,
                                        @RequestParam(defaultValue = "15") int ttlMinutes) {
        if (ttlMinutes < 1 || ttlMinutes > MAX_DOWNLOAD_TTL_MINUTES) {
            throw new IllegalArgumentException(
                    "ttlMinutes must be between 1 and " + MAX_DOWNLOAD_TTL_MINUTES);
        }
        var url = fileService.downloadUrl(fileId, Duration.ofMinutes(ttlMinutes));
        return Map.of("downloadUrl", url);
    }

    private static ResponseEntity<?> toResponse(UploadResult result) {
        return switch (result) {
            case UploadResult.Completed c -> ResponseEntity.ok(FileResponse.from(c.metadata()));
            case UploadResult.AlreadyCompleted c -> ResponseEntity.ok(FileResponse.from(c.metadata()));
            case UploadResult.NotYetUploaded n -> ResponseEntity.accepted().body(
                    Map.of("fileId", n.fileId(), "status", "PENDING"));
            case UploadResult.Failed f -> ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(
                    Map.of("fileId", f.fileId(), "reason", f.reason()));
        };
    }
}
