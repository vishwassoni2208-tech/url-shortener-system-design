package dev.linksmith;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
class LinkController {
    private final LinkService service;
    private final String origin;

    LinkController(LinkService service, @Value("${links.origin}") String origin) {
        this.service = service;
        this.origin = origin.replaceFirst("/+$", "");
    }

    record Request(String url, String alias, Integer expiresInDays) {}
    record Created(String code, String shortUrl, String destination, Instant expiresAt) {}

    @PostMapping(value = "/api/links", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Created> create(@RequestBody Request request) {
        var link = service.create(request.url(), request.alias(), request.expiresInDays());
        String shortUrl = origin + "/" + link.code();
        return ResponseEntity.created(URI.create(shortUrl))
                .body(new Created(link.code(), shortUrl, link.destination(), link.expiresAt()));
    }

    @GetMapping("/{code:" + LinkService.CODE + "}")
    ResponseEntity<?> redirect(@PathVariable String code) {
        var result = service.lookup(code);
        if (result.isEmpty()) {
            return ResponseEntity.status(404).contentType(MediaType.TEXT_HTML)
                    .body(new ClassPathResource("static/missing.html"));
        }
        return ResponseEntity.status(302).location(URI.create(result.get().destination())).build();
    }

    @GetMapping(value = "/api/links/{code:" + LinkService.CODE + "}/qr", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> qr(@PathVariable String code) throws WriterException, IOException {
        if (service.lookup(code).isEmpty()) return ResponseEntity.notFound().build();
        BitMatrix matrix = new QRCodeWriter().encode(origin + "/" + code, BarcodeFormat.QR_CODE, 512, 512);
        BufferedImage image = new BufferedImage(512, 512, BufferedImage.TYPE_BYTE_BINARY);
        for (int y = 0; y < 512; y++) {
            for (int x = 0; x < 512; x++) image.setRGB(x, y, matrix.get(x, y) ? 0 : 0xffffff);
        }
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(bytes.toByteArray());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<?> invalid(IllegalArgumentException e) {
        return error(400, e.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> malformed() {
        return error(400, "Check the URL and link options.");
    }

    @ExceptionHandler(LinkService.Taken.class)
    ResponseEntity<?> unavailable() {
        return error(409, "That alias is taken. Try another one.");
    }

    @ExceptionHandler({DataAccessException.class, LinkService.Busy.class})
    ResponseEntity<?> temporary() {
        return error(503, "Links are temporarily unavailable. Please try again shortly.");
    }

    private ResponseEntity<?> error(int status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message));
    }
}
