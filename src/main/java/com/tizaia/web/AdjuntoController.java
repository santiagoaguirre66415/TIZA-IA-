package com.tizaia.web;

import com.tizaia.security.AuthUser;
import com.tizaia.security.RateLimiter;
import com.tizaia.service.AttachmentService;
import com.tizaia.service.Dto.AttachmentView;
import java.io.IOException;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Soportes cifrados de una consulta: subir, descargar y quitar (RF-14, RF-15). */
@RestController
@RequestMapping("/api/adjuntos")
public class AdjuntoController {

    private final AttachmentService attachments;
    private final RateLimiter limiter;

    public AdjuntoController(AttachmentService attachments, RateLimiter limiter) {
        this.attachments = attachments;
        this.limiter = limiter;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public AttachmentView subir(@AuthenticationPrincipal AuthUser user, @RequestParam("file") MultipartFile file) throws IOException {
        limiter.check("upload:" + user.id(), 10, Duration.ofMinutes(1));
        return attachments.upload(user.id(), file.getBytes(), file.getOriginalFilename());
    }

    @GetMapping("/{id}")
    public ResponseEntity<byte[]> bajar(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        AttachmentService.Content c = attachments.download(user.id(), id);
        return Requests.download(c.mime(), c.name(), c.bytes());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void quitar(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) { attachments.delete(user.id(), id); }
}
