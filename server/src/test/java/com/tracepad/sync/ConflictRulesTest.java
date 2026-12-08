package com.tracepad.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.tracepad.sync.ConflictRules.Arrival;

/** The conflict rules on their own, with a version tree held in a map. */
class ConflictRulesTest {
    private final UUID v1 = UUID.randomUUID();
    private final UUID v2 = UUID.randomUUID();
    private final UUID v3 = UUID.randomUUID();
    private final UUID v4 = UUID.randomUUID();
    private final UUID v5 = UUID.randomUUID();
    private final Map<UUID, UUID> parents = new HashMap<>();
    private final Function<UUID, Optional<UUID>> parentOf = id -> Optional.ofNullable(parents.get(id));

    /** v1 is the first version. Laptop: v1 -> v2 -> v4. Phone: v1 -> v3 -> v5. */
    ConflictRulesTest() {
        parents.put(v2, v1);
        parents.put(v3, v1);
        parents.put(v4, v2);
        parents.put(v5, v3);
    }

    @Test
    void anEditOfTheCurrentVersionMovesThePointer() {
        assertThat(ConflictRules.arrive(v2, v1, v1, false, parentOf)).isEqualTo(Arrival.FAST_FORWARD);
    }

    @Test
    void anEditWhoseParentIsNoLongerCurrentIsAConflict() {
        // The laptop's v2 arrived first and is current. The phone's v3 was also built
        // on v1.
        assertThat(ConflictRules.arrive(v3, v1, v2, false, parentOf)).isEqualTo(Arrival.CONFLICT);
    }

    @Test
    void aThirdDeviceOnTheSameParentIsAnotherConflict() {
        UUID v6 = UUID.randomUUID();
        parents.put(v6, v1);
        assertThat(ConflictRules.arrive(v6, v1, v2, false, parentOf)).isEqualTo(Arrival.CONFLICT);
    }

    @Test
    void moreEditsOnTheBadgedSideMoveTheBadge() {
        assertThat(ConflictRules.arrive(v5, v3, v2, true, parentOf)).isEqualTo(Arrival.EXTENDS_CONFLICT);
    }

    @Test
    void aVersionThePointerAlreadyPassedChangesNothing() {
        assertThat(ConflictRules.arrive(v2, v1, v4, false, parentOf)).isEqualTo(Arrival.ALREADY_CURRENT);
        assertThat(ConflictRules.arrive(v4, v2, v4, false, parentOf)).isEqualTo(Arrival.ALREADY_CURRENT);
    }

    @Test
    void anEditAheadOfTheCurrentVersionMovesThePointer() {
        // v2 is stored but the pointer still says v1, for example when a push was
        // split.
        assertThat(ConflictRules.arrive(v4, v2, v1, false, parentOf)).isEqualTo(Arrival.FAST_FORWARD);
    }

    @Test
    void theFirstVersionOfANoteIsNeverAConflict() {
        assertThat(ConflictRules.arrive(v1, null, null, false, parentOf)).isEqualTo(Arrival.FAST_FORWARD);
    }

    @Test
    void aNoteRowOnlyMovesThePointerForward() {
        assertThat(ConflictRules.pointerAfterNoteRow(v2, v1, parentOf)).isEqualTo(v2);
        // A pin sent with an older pointer keeps the newer text.
        assertThat(ConflictRules.pointerAfterNoteRow(v1, v2, parentOf)).isEqualTo(v2);
        // A row from the badged side keeps the merged text.
        assertThat(ConflictRules.pointerAfterNoteRow(v3, v2, parentOf)).isEqualTo(v2);
        assertThat(ConflictRules.pointerAfterNoteRow(v1, null, parentOf)).isEqualTo(v1);
    }

    @Test
    void aPickMovesThePointerUnlessTheNoteMovedPastIt() {
        assertThat(ConflictRules.pointerAfterPick(v3, v2, parentOf)).isEqualTo(v3);
        assertThat(ConflictRules.pointerAfterPick(v2, v3, parentOf)).isEqualTo(v2);
        // The laptop kept editing after the merge: picking the merged side keeps that
        // edit.
        assertThat(ConflictRules.pointerAfterPick(v2, v4, parentOf)).isEqualTo(v4);
    }

    @Test
    void aLoopInTheTreeEnds() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        parents.put(a, b);
        parents.put(b, a);
        assertThat(ConflictRules.descendsFrom(a, v1, parentOf)).isFalse();
    }
}
