package com.tracepad.common;

import org.springframework.data.domain.Persistable;

import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;

/**
 * Base for entities whose id is made in code. It tells Spring Data a new
 * object is new, so save() inserts instead of reading the row first.
 */
@MappedSuperclass
public abstract class AssignedId implements Persistable<java.util.UUID> {

    @Transient
    private boolean isNew = true;

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        isNew = false;
    }
}
