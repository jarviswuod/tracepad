package com.tracepad.labels;

import org.springframework.data.jpa.repository.JpaRepository;

public interface NoteLabelRepository extends JpaRepository<NoteLabel, NoteLabelId> {
}
