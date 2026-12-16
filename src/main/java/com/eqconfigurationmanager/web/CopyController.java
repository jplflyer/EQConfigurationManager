package com.eqconfigurationmanager.web;

import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

import com.eqconfigurationmanager.transfer.RemoteCopies;
import com.eqconfigurationmanager.transfer.RemoteCopies.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CopyController {

    private final RemoteCopies copies;

    CopyController(RemoteCopies copies) {
        this.copies = copies;
    }

    @GetMapping(path = RemoteCopies.API_PATH + "/identity", produces = MediaType.APPLICATION_JSON_VALUE)
    RemoteCopies.CopyIdentity copyIdentity() throws IOException {
        return copies.identity();
    }

    @PostMapping(path = RemoteCopies.API_PATH + "/{operation}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE,
            produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<byte[]> request(@PathVariable String operation,
            @RequestHeader(RemoteCopies.MACHINE_HEADER) UUID sender, HttpServletRequest request) throws IOException {
        Operation action;
        try {
            action = Operation.valueOf(operation.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
        byte[] encrypted = request.getInputStream().readNBytes(RemoteCopies.MAX_REQUEST_BYTES + 1);
        if (encrypted.length > RemoteCopies.MAX_REQUEST_BYTES) {
            return ResponseEntity.status(413).build();
        }
        try {
            return ResponseEntity.ok(copies.receive(action, sender, encrypted));
        } catch (RemoteCopies.Unauthorized e) {
            return ResponseEntity.status(403).build();
        }
    }
}
