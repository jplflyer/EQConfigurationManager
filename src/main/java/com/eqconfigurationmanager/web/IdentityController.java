package com.eqconfigurationmanager.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class IdentityController {

    private final Identity identity;

    IdentityController(
            @Value("${spring.application.name}") String name,
            @Value("${app.version}") String version) {
        this.identity = new Identity(name, version);
    }

    @GetMapping(path = "/api/identity", produces = MediaType.APPLICATION_JSON_VALUE)
    Identity identity() {
        return identity;
    }

    record Identity(String name, String version) {
    }
}
