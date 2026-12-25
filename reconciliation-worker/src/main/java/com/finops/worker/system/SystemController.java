package com.finops.worker.system;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Reads what happens in the background. It changes nothing. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class SystemController {

    private final OwnSystem own;
    private final Timelines timelines;
    private final Platform platform;

    /** For every member of an organization, about this organization only. */
    @GetMapping("/system")
    OwnSystem.SystemView system() {
        return own.current();
    }

    @GetMapping("/runs/{id}/timeline")
    Timelines.Timeline timeline(@PathVariable UUID id) {
        return timelines.of(id);
    }

    /** About all organizations together. Only for the operator, see {@link PlatformSecurity}. */
    @GetMapping("/platform")
    Platform.PlatformView platform() {
        return platform.current();
    }
}
