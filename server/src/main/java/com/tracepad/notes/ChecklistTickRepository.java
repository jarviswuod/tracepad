package com.tracepad.notes;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ChecklistTickRepository extends JpaRepository<ChecklistTick, TickId> {
}
