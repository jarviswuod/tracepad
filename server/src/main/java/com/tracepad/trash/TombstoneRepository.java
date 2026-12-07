package com.tracepad.trash;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TombstoneRepository extends JpaRepository<Tombstone, UUID> {
}
