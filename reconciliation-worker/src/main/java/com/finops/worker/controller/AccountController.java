package com.finops.worker.controller;

import com.finops.worker.domain.entity.Account;
import com.finops.worker.domain.repository.AccountRepository;
import com.finops.worker.service.ConflictException;
import com.finops.worker.service.EventPublisher;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/accounts")
@RequiredArgsConstructor
class AccountController {

    private final AccountRepository accounts;
    private final EventPublisher events;

    @GetMapping
    List<Account> list() {
        return accounts.findAll(Sort.by("name"));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Account create(@Valid @RequestBody NewAccount request, @CurrentUser String user) {
        if (accounts.existsByNameIgnoreCase(request.name())) {
            throw new ConflictException("There is already an account with this name");
        }
        Account account = accounts.save(Account.builder().name(request.name().strip()).number(request.number())
                .currency(request.currency()).createdBy(user).build());
        events.audit("ACCOUNT_CREATED", EventPublisher.Action.CREATE, "Account", account.getId(), user, null,
                Map.of("name", account.getName(), "currency", account.getCurrency()));
        return account;
    }

    record NewAccount(@NotBlank @Size(max = 100) String name, @Size(max = 50) String number,
                      @NotNull @Pattern(regexp = "[A-Z]{3}", message = "must be a code like EUR") String currency) {
    }
}
