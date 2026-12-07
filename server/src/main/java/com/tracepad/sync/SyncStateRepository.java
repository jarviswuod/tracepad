package com.tracepad.sync;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SyncStateRepository extends JpaRepository<SyncState, UUID> {
}
