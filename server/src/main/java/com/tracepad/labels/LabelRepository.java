package com.tracepad.labels;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LabelRepository extends JpaRepository<Label, UUID> {
    /** The owner of a label, whoever it is. Empty when there is no such label. */
    @Query("select l.userId from Label l where l.id = :id")
    Optional<UUID> findOwnerId(@Param("id") UUID id);

    /** True when the user has another label with this name, ignoring case. The unique index forbids two. */
    @Query("select count(l) > 0 from Label l where l.userId = :userId and lower(l.name) = lower(:name) and l.id <> :id")
    boolean nameTakenByAnother(@Param("userId") UUID userId, @Param("name") String name, @Param("id") UUID id);
}
