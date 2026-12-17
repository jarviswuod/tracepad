package com.tracepad.notes;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface HistoryEventRepository extends JpaRepository<HistoryEvent, UUID> {
}
