package com.finops.worker.domain.repository;

import com.finops.worker.domain.entity.Account;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    boolean existsByNameIgnoreCase(String name);

    Optional<Account> findByName(String name);
}
