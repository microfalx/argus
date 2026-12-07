package net.microfalx.argus.spring.deploy;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A lightweight endpoint, accessible without authentication, which can be used to validate that the application
 * is up and serving requests (load balancers, container health checks, smoke tests, etc).
 */
@RestController
@RequestMapping(StatusController.PATH)
public class StatusController {

    static final String PATH = "/status";

    @GetMapping(produces = MediaType.TEXT_PLAIN_VALUE)
    public String get() {
        return "Ready!";
    }
}
