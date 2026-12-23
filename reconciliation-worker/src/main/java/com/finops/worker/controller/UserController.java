package com.finops.worker.controller;

import com.finops.worker.service.UserDirectory;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Names for the user ids in all other answers. */
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
class UserController {

    private final UserDirectory users;

    @GetMapping
    List<UserDirectory.User> list() {
        return users.all();
    }
}
