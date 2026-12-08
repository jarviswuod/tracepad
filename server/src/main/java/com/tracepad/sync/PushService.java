package com.tracepad.sync;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tracepad.auth.DeviceRepository;
import com.tracepad.common.ApiException;
import com.tracepad.labels.Label;
import com.tracepad.labels.LabelRepository;
import com.tracepad.labels.NoteLabel;
import com.tracepad.labels.NoteLabelId;
import com.tracepad.labels.NoteLabelRepository;
import com.tracepad.notes.ChecklistTick;
import com.tracepad.notes.ChecklistTickRepository;
import com.tracepad.notes.Draft;
import com.tracepad.notes.DraftId;
import com.tracepad.notes.DraftRepository;
import com.tracepad.notes.HistoryEvent;
import com.tracepad.notes.HistoryEventRepository;
import com.tracepad.notes.Note;
import com.tracepad.notes.NoteRepository;
import com.tracepad.notes.NoteVersion;
import com.tracepad.notes.NoteVersionRepository;
import com.tracepad.notes.TickId;
import com.tracepad.reminders.Reminder;
import com.tracepad.reminders.ReminderRepository;
import com.tracepad.sync.Changes.ConflictChange;
import com.tracepad.sync.Changes.DraftChange;
import com.tracepad.sync.Changes.HistoryChange;
import com.tracepad.sync.Changes.Invalid;
import com.tracepad.sync.Changes.LabelChange;
import com.tracepad.sync.Changes.NoteChange;
import com.tracepad.sync.Changes.NoteLabelChange;
import com.tracepad.sync.Changes.ReminderChange;
import com.tracepad.sync.Changes.TickChange;
import com.tracepad.sync.Changes.VersionChange;
import com.tracepad.sync.PushDtos.Accepted;
import com.tracepad.sync.PushDtos.PushRequest;
import com.tracepad.sync.PushDtos.PushResponse;
import com.tracepad.sync.PushDtos.PushRow;
import com.tracepad.sync.PushDtos.Rejected;
import com.tracepad.trash.Tombstone;
import com.tracepad.trash.TombstoneRepository;
import com.tracepad.user.UserRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Applies a batch of outbox rows for one user. The whole batch runs in one
 * transaction. A row the log already has is answered with its first seq and
 * nothing else happens. A new row gets a seq in request order, is applied to
 * its entity table, and a row that can't be applied is taken out of the log
 * again and reported as rejected.
 *
 * Within a batch the entity writes run labels, notes, versions, then the
 * rest, so a version that arrives before its note still finds the note. The
 * seq numbers still follow the request order. When two devices write the
 * same row, the push that arrives later wins ("later wins" is server receive
 * time, not the device's clock).
 *
 * Text is the exception. A version whose parent is the note's current version
 * moves the pointer forward. A version whose parent is no longer current is a
 * conflict: the version that arrived first stays merged, and this one gets a
 * {@code conflicts} row that is logged after the push's own rows. See
 * {@link ConflictRules}.
 *
 * A draft row only ever writes the pushing device's draft (key: note and
 * device), so one device can't replace or remove another device's draft.
 */
@Slf4j
@Service
public class PushService {
    private static final String REJECT_CODE = "validation_failed";
    private static final String NOTE_NOT_FOUND = "The note was not found.";

    private final ChangeLogRepository changeLog;
    private final NoteRepository notes;
    private final NoteVersionRepository versions;
    private final ChecklistTickRepository ticks;
    private final DraftRepository drafts;
    private final HistoryEventRepository history;
    private final LabelRepository labels;
    private final NoteLabelRepository noteLabels;
    private final ReminderRepository reminders;
    private final TombstoneRepository tombstones;
    private final SyncStateRepository syncStates;
    private final ConflictRepository conflicts;
    private final DeviceRepository devices;
    private final UserRepository users;
    private final Clock clock;
    private final TransactionTemplate tx;

    PushService(ChangeLogRepository changeLog, NoteRepository notes, NoteVersionRepository versions,
            ChecklistTickRepository ticks, DraftRepository drafts, HistoryEventRepository history, LabelRepository labels,
            NoteLabelRepository noteLabels, ReminderRepository reminders, TombstoneRepository tombstones,
            SyncStateRepository syncStates, ConflictRepository conflicts, DeviceRepository devices,
            UserRepository users, Clock clock, PlatformTransactionManager transactions) {
        this.changeLog = changeLog;
        this.notes = notes;
        this.versions = versions;
        this.ticks = ticks;
        this.drafts = drafts;
        this.history = history;
        this.labels = labels;
        this.noteLabels = noteLabels;
        this.reminders = reminders;
        this.tombstones = tombstones;
        this.syncStates = syncStates;
        this.conflicts = conflicts;
        this.devices = devices;
        this.users = users;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
    }

    /** One row of the request that still has to be applied. */
    private record Candidate(int index, PushRow row, Changes change) {
    }

    private record Applied(Candidate candidate, ChangeLog entry) {
    }

    /** A conflict this push created, or whose badged version it moved. */
    private record Flagged(Conflict conflict, boolean created) {
    }

    /** What every row of one push shares. */
    private final class Batch {
        final UUID userId;
        /** The device that pushed. Its drafts are the only ones this push can write. */
        final UUID deviceId;
        final OffsetDateTime now;
        /**
         * Version id to parent id, for the versions of this push that are not written
         * yet.
         */
        final Map<UUID, UUID> parents = new HashMap<>();
        final Map<UUID, Flagged> flagged = new LinkedHashMap<>();

        Batch(UUID userId, UUID deviceId, OffsetDateTime now, List<Candidate> candidates) {
            this.userId = userId;
            this.deviceId = deviceId;
            this.now = now;
            for (Candidate c : candidates) {
                if (c.change() instanceof VersionChange v) {
                    parents.put(v.id(), v.parentVersionId());
                }
            }
        }

        Optional<UUID> parentOf(UUID versionId) {
            if (parents.containsKey(versionId)) {
                return Optional.ofNullable(parents.get(versionId));
            }
            return versions.findParentId(versionId);
        }

        void flag(Conflict conflict, boolean created) {
            Flagged before = flagged.get(conflict.getId());
            flagged.put(conflict.getId(), new Flagged(conflict, created || (before != null && before.created())));
        }
    }

    public PushResponse push(UUID userId, PushRequest request) {
        try {
            return tx.execute(status -> run(userId, request));
        } catch (DataIntegrityViolationException e) {
            // Two pushes of the same row at once: the second one now finds it in the log.
            log.warn("push retried after a concurrent write");
            return tx.execute(status -> run(userId, request));
        }
    }

    private PushResponse run(UUID userId, PushRequest request) {
        if (users.findByIdAndDeletedAtIsNull(userId).isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "account_deleted",
                    "This account was deleted. Please log out.");
        }
        if (!devices.existsByIdAndUserId(request.deviceId(), userId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, REJECT_CODE, "This device is not registered.");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        List<PushRow> rows = request.rows();
        int n = rows.size();
        Long[] seqs = new Long[n];
        String[] rejections = new String[n];
        int[] sameAs = new int[n];
        java.util.Arrays.fill(sameAs, -1);

        Map<UUID, ChangeLog> known = changeLog
                .findAllByRowIdIn(rows.stream().map(PushRow::id).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(ChangeLog::getRowId, Function.identity()));
        Map<UUID, Integer> firstIndex = new HashMap<>();
        List<Candidate> candidates = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            PushRow row = rows.get(i);
            ChangeLog old = known.get(row.id());
            if (old != null) {
                if (old.getUserId().equals(userId)) {
                    seqs[i] = old.getSeq();
                } else {
                    rejections[i] = "This row can't be accepted.";
                }
                continue;
            }
            Integer earlier = firstIndex.putIfAbsent(row.id(), i);
            if (earlier != null) {
                sameAs[i] = earlier;
                continue;
            }
            try {
                candidates.add(new Candidate(i, row, Changes.parse(row)));
            } catch (Invalid e) {
                rejections[i] = e.getMessage();
            }
        }

        candidates = dropRowsWithBrokenLinks(userId, request.deviceId(), candidates, rejections);
        Batch batch = new Batch(userId, request.deviceId(), now, candidates);

        // Seq numbers follow the request order.
        List<Applied> applied = new ArrayList<>();
        for (Candidate c : candidates) {
            ChangeLog entry = changeLog.saveAndFlush(new ChangeLog(c.row().id(), userId, request.deviceId(),
                    c.row().entityType(), c.row().entityId(), c.row().op(), c.row().payload(), c.row().clientAt(),
                    now));
            applied.add(new Applied(c, entry));
        }
        // Entity writes run in dependency order, then request order.
        List<Applied> order = new ArrayList<>(applied);
        order.sort(Comparator.comparingInt((Applied a) -> rank(a.candidate().change()))
                .thenComparingInt(a -> a.candidate().index()));
        for (Applied a : order) {
            int i = a.candidate().index();
            try {
                apply(batch, a);
                seqs[i] = a.entry().getSeq();
            } catch (Invalid e) {
                changeLog.delete(a.entry());
                changeLog.flush();
                rejections[i] = e.getMessage();
            }
        }
        // Each conflict this push flagged goes in the log after the rows, so every
        // device pulls it.
        List<JsonNode> flaggedPayloads = new ArrayList<>();
        for (Flagged f : batch.flagged.values()) {
            JsonNode payload = conflictPayload(f.conflict());
            changeLog.saveAndFlush(new ChangeLog(UUID.randomUUID(), userId, request.deviceId(), "conflict",
                    f.conflict().getId(), f.created() ? "create" : "update", payload, now, now));
            flaggedPayloads.add(payload);
        }
        if (anyAccepted(seqs)) {
            SyncState state = syncStates.findById(request.deviceId())
                    .orElseGet(() -> new SyncState(request.deviceId(), userId));
            state.setLastPushAt(now);
            syncStates.save(state);
        }

        List<Accepted> accepted = new ArrayList<>();
        List<Rejected> rejected = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int source = sameAs[i] >= 0 ? sameAs[i] : i;
            UUID id = rows.get(i).id();
            if (seqs[source] != null) {
                accepted.add(new Accepted(id, seqs[source]));
            } else {
                rejected.add(new Rejected(id, REJECT_CODE, rejections[source]));
            }
        }
        if (!rejected.isEmpty()) {
            log.info("push finished with rejected rows");
        }
        if (!flaggedPayloads.isEmpty()) {
            log.info("push flagged a conflict");
        }
        return new PushResponse(accepted, rejected, flaggedPayloads);
    }

    private static boolean anyAccepted(Long[] seqs) {
        for (Long s : seqs) {
            if (s != null) {
                return true;
            }
        }
        return false;
    }

    private static int rank(Changes change) {
        if (change instanceof LabelChange l && !l.op().equals("delete")) {
            return 0;
        }
        if (change instanceof NoteChange c && !c.op().equals("purge")) {
            return 1;
        }
        if (change instanceof VersionChange) {
            return 2;
        }
        return 3;
    }

    /**
     * A note and its first version point at each other, and both may be in the
     * same batch. A note row is kept when its current version exists, or is a
     * kept row of this batch. A version row is kept when its note, its parent
     * and its device are all fine. Dropping one row can break another, so this
     * repeats until nothing changes.
     */
    private List<Candidate> dropRowsWithBrokenLinks(UUID userId, UUID deviceId, List<Candidate> all,
            String[] rejections) {
        Map<UUID, Optional<UUID>> noteOwner = new HashMap<>();
        Map<UUID, Optional<UUID>> versionNote = new HashMap<>();
        Map<UUID, Boolean> deviceOk = new HashMap<>();
        List<Candidate> kept = new ArrayList<>(all);
        boolean changed = true;
        while (changed) {
            changed = false;
            Map<UUID, Candidate> keptNotes = new HashMap<>();
            Map<UUID, Candidate> keptVersions = new HashMap<>();
            for (Candidate c : kept) {
                if (c.change() instanceof NoteChange note && !note.op().equals("purge")) {
                    keptNotes.put(note.id(), c);
                } else if (c.change() instanceof VersionChange v) {
                    keptVersions.put(v.id(), c);
                }
            }
            for (Candidate c : new ArrayList<>(kept)) {
                String problem = null;
                if (c.change() instanceof NoteChange note && !note.op().equals("purge")) {
                    Optional<UUID> owner = noteOwner.computeIfAbsent(note.id(), notes::findOwnerId);
                    if (owner.isPresent() && !owner.get().equals(userId)) {
                        problem = "note.id is not available";
                    } else if (note.currentVersionId() != null) {
                        Candidate v = keptVersions.get(note.currentVersionId());
                        Optional<UUID> inDb = versionNote.computeIfAbsent(note.currentVersionId(),
                                versions::findNoteId);
                        boolean inBatch = v != null && ((VersionChange) v.change()).noteId().equals(note.id());
                        boolean stored = inDb.isPresent() && inDb.get().equals(note.id());
                        if (!inBatch && !stored) {
                            problem = "note.current_version_id was not found";
                        }
                    }
                } else if (c.change() instanceof VersionChange v) {
                    Optional<UUID> owner = noteOwner.computeIfAbsent(v.noteId(), notes::findOwnerId);
                    Optional<UUID> existing = versionNote.computeIfAbsent(v.id(), versions::findNoteId);
                    boolean noteOk = owner.isPresent() ? owner.get().equals(userId) : keptNotes.containsKey(v.noteId());
                    if (!noteOk) {
                        problem = NOTE_NOT_FOUND;
                    } else if (existing.isPresent() && !existing.get().equals(v.noteId())) {
                        problem = "version.id is not available";
                    } else if (!deviceOk.computeIfAbsent(v.deviceId(), d -> devices.existsByIdAndUserId(d, userId))) {
                        problem = "version.device_id is not registered";
                    } else if (v.parentVersionId() != null) {
                        Candidate parent = keptVersions.get(v.parentVersionId());
                        Optional<UUID> stored = versionNote.computeIfAbsent(v.parentVersionId(), versions::findNoteId);
                        boolean inBatch = parent != null && parent.index() < c.index()
                                && ((VersionChange) parent.change()).noteId().equals(v.noteId());
                        boolean inDb = stored.isPresent() && stored.get().equals(v.noteId());
                        if (!inBatch && !inDb) {
                            problem = "version.parent_version_id was not found";
                        }
                    }
                }
                if (problem != null) {
                    rejections[c.index()] = problem;
                    kept.remove(c);
                    changed = true;
                }
            }
        }
        return kept;
    }

    /**
     * Writes one row to its table. Throws {@link Invalid} before writing anything
     * when it can't.
     */
    private void apply(Batch batch, Applied a) {
        UUID userId = batch.userId;
        Changes change = a.candidate().change();
        if (change instanceof NoteChange c) {
            applyNote(batch, c, a.entry());
        } else if (change instanceof VersionChange c) {
            applyVersion(batch, c);
        } else if (change instanceof ConflictChange c) {
            applyPick(batch, c, a.entry());
        } else if (change instanceof DraftChange c) {
            applyDraft(batch, c);
        } else if (change instanceof TickChange c) {
            requireOwnNote(userId, c.noteId());
            ChecklistTick tick = ticks.findById(new TickId(c.noteId(), c.itemId()))
                    .orElseGet(() -> new ChecklistTick(c.noteId(), c.itemId()));
            tick.setTicked(c.ticked());
            tick.setUpdatedAt(c.updatedAt());
            ticks.saveAndFlush(tick);
        } else if (change instanceof HistoryChange c) {
            applyHistory(userId, c);
        } else if (change instanceof LabelChange c) {
            applyLabel(userId, c);
        } else if (change instanceof NoteLabelChange c) {
            requireOwnNote(userId, c.noteId());
            if (labels.findOwnerId(c.labelId()).filter(userId::equals).isEmpty()) {
                throw new Invalid("The label was not found.");
            }
            NoteLabel link = noteLabels.findById(new NoteLabelId(c.noteId(), c.labelId()))
                    .orElseGet(() -> new NoteLabel(c.noteId(), c.labelId()));
            link.setRemoved(c.removed());
            link.setUpdatedAt(c.updatedAt());
            noteLabels.saveAndFlush(link);
        } else if (change instanceof ReminderChange c) {
            applyReminder(userId, c);
        }
    }

    private void requireOwnNote(UUID userId, UUID noteId) {
        if (notes.findOwnerId(noteId).filter(userId::equals).isEmpty()) {
            throw new Invalid(NOTE_NOT_FOUND);
        }
    }

    private void applyNote(Batch batch, NoteChange c, ChangeLog entry) {
        UUID userId = batch.userId;
        OffsetDateTime now = batch.now;
        long seq = entry.getSeq();
        Optional<UUID> owner = notes.findOwnerId(c.id());
        if (owner.isPresent() && !owner.get().equals(userId)) {
            throw new Invalid(NOTE_NOT_FOUND);
        }
        if (c.op().equals("purge")) {
            // Delete forever. Gone already is fine, and the tombstone is still written for
            // offline devices.
            notes.deleteOwned(c.id(), userId);
            if (!tombstones.existsById(c.id())) {
                tombstones.saveAndFlush(new Tombstone(c.id(), userId, seq, now));
            }
            return;
        }
        Optional<Note> stored = notes.findById(c.id());
        Note note = stored.orElseGet(() -> {
            Note created = new Note(c.id(), userId);
            created.setCreatedAt(c.createdAt());
            return created;
        });
        // Pin, archive, color and trash follow the later row. The text pointer only
        // moves forward:
        // a row built on an older version, or on a badged one, keeps the version that
        // merged.
        UUID pointer = stored.isEmpty() ? c.currentVersionId()
                : ConflictRules.pointerAfterNoteRow(c.currentVersionId(), note.getCurrentVersionId(), batch::parentOf);
        if (!Objects.equals(pointer, c.currentVersionId())) {
            ObjectNode applied = entry.getPayload().deepCopy();
            applied.put("current_version_id", pointer == null ? null : pointer.toString());
            entry.replacePayload(applied);
            changeLog.saveAndFlush(entry);
        }
        note.setCurrentVersionId(pointer);
        note.setPinned(c.pinned());
        note.setArchived(c.archived());
        note.setColor(c.color());
        note.setTrashedAt(c.trashedAt());
        note.setUpdatedAt(c.updatedAt());
        note.setServerUpdatedAt(now);
        notes.saveAndFlush(note);
    }

    private void applyVersion(Batch batch, VersionChange c) {
        OffsetDateTime now = batch.now;
        if (versions.existsById(c.id())) {
            return; // A version never changes.
        }
        NoteVersion v = new NoteVersion(c.id());
        v.setNoteId(c.noteId());
        v.setParentVersionId(c.parentVersionId());
        v.setDeviceId(c.deviceId());
        v.setKind(c.kind());
        v.setTitle(c.title());
        v.setBody(c.body());
        v.setChecklistItems(c.checklistItems());
        v.setCreatedAt(c.createdAt());
        v.setReceivedAt(now);
        versions.saveAndFlush(v);

        Note note = notes.findById(c.noteId()).orElse(null);
        if (note == null) {
            return;
        }
        UUID current = note.getCurrentVersionId();
        Optional<Conflict> open = c.parentVersionId() == null ? Optional.empty()
                : conflicts.findFirstByNoteIdAndConflictingVersionIdAndResolvedAtIsNull(c.noteId(),
                        c.parentVersionId());
        switch (ConflictRules.arrive(c.id(), c.parentVersionId(), current, open.isPresent(), batch::parentOf)) {
            case FAST_FORWARD -> {
                // The note stays where it is: an edit doesn't take it out of the trash or the
                // archive.
                note.setCurrentVersionId(c.id());
                if (c.createdAt().isAfter(note.getUpdatedAt())) {
                    note.setUpdatedAt(c.createdAt());
                }
                note.setServerUpdatedAt(now);
                notes.saveAndFlush(note);
            }
            case ALREADY_CURRENT -> {
                // The pointer is already here or past it.
            }
            case EXTENDS_CONFLICT -> {
                // Another edit on the badged side. The badge follows the newest text there.
                Conflict conflict = open.orElseThrow();
                conflict.setConflictingVersionId(c.id());
                conflicts.saveAndFlush(conflict);
                batch.flag(conflict, false);
            }
            case CONFLICT -> {
                Conflict conflict = new Conflict(UUID.randomUUID(), c.noteId());
                conflict.setMergedVersionId(current);
                conflict.setConflictingVersionId(c.id());
                conflict.setDetectedAt(now);
                conflicts.saveAndFlush(conflict);
                batch.flag(conflict, true);
            }
        }
    }

    /**
     * A device picked a version. The later pick wins, by server receive order. The
     * chosen
     * version becomes current unless the note has already moved past it. Both
     * versions stay.
     */
    private void applyPick(Batch batch, ConflictChange c, ChangeLog entry) {
        requireOwnNote(batch.userId, c.noteId());
        Conflict conflict = conflicts.findById(c.id()).filter(k -> k.getNoteId().equals(c.noteId()))
                .orElseThrow(() -> new Invalid("The conflict was not found."));
        if (versions.findNoteId(c.chosenVersionId()).filter(c.noteId()::equals).isEmpty()) {
            throw new Invalid("conflict.chosen_version_id was not found");
        }
        conflict.setChosenVersionId(c.chosenVersionId());
        conflict.setResolvedAt(c.resolvedAt());
        conflicts.saveAndFlush(conflict);

        Note note = notes.findById(c.noteId()).orElseThrow(() -> new Invalid(NOTE_NOT_FOUND));
        UUID pointer = ConflictRules.pointerAfterPick(c.chosenVersionId(), note.getCurrentVersionId(),
                batch::parentOf);
        if (!pointer.equals(note.getCurrentVersionId())) {
            note.setCurrentVersionId(pointer);
            note.setServerUpdatedAt(batch.now);
            notes.saveAndFlush(note);
        }
        entry.replacePayload(conflictPayload(conflict));
        changeLog.saveAndFlush(entry);
    }

    private static JsonNode conflictPayload(Conflict k) {
        ObjectNode p = JsonNodeFactory.instance.objectNode();
        p.put("id", k.getId().toString());
        p.put("note_id", k.getNoteId().toString());
        p.put("merged_version_id", k.getMergedVersionId().toString());
        p.put("conflicting_version_id", k.getConflictingVersionId().toString());
        p.put("detected_at", utc(k.getDetectedAt()));
        p.put("resolved_at", utc(k.getResolvedAt()));
        p.put("chosen_version_id", k.getChosenVersionId() == null ? null : k.getChosenVersionId().toString());
        return p;
    }

    private static String utc(OffsetDateTime t) {
        return t == null ? null : t.toInstant().toString();
    }

    /**
     * Writes or removes the pushing device's draft. A delete of a draft that is
     * already gone, or whose note was deleted forever, is accepted and changes
     * nothing. An older copy of the draft than the stored one is accepted and
     * kept out of the table.
     */
    private void applyDraft(Batch batch, DraftChange c) {
        Optional<UUID> owner = notes.findOwnerId(c.noteId());
        if (owner.isPresent() && !owner.get().equals(batch.userId)) {
            throw new Invalid(NOTE_NOT_FOUND);
        }
        DraftId key = new DraftId(c.noteId(), batch.deviceId);
        if (c.op().equals("delete")) {
            drafts.findById(key).ifPresent(drafts::delete);
            drafts.flush();
            return;
        }
        if (owner.isEmpty()) {
            throw new Invalid(NOTE_NOT_FOUND);
        }
        if (!c.deviceId().equals(batch.deviceId)) {
            throw new Invalid("draft.device_id is not the pushing device");
        }
        if (c.baseVersionId() != null
                && versions.findNoteId(c.baseVersionId()).filter(c.noteId()::equals).isEmpty()) {
            throw new Invalid("draft.base_version_id was not found");
        }
        Draft draft = drafts.findById(key).orElseGet(() -> new Draft(c.noteId(), batch.deviceId));
        if (draft.getUpdatedAt() != null && draft.getUpdatedAt().isAfter(c.updatedAt())) {
            return;
        }
        draft.setBaseVersionId(c.baseVersionId());
        draft.setKind(c.kind());
        draft.setTitle(c.title());
        draft.setBody(c.body());
        draft.setChecklistItems(c.checklistItems());
        draft.setUpdatedAt(c.updatedAt());
        drafts.saveAndFlush(draft);
    }

    private void applyHistory(UUID userId, HistoryChange c) {
        requireOwnNote(userId, c.noteId());
        if (c.deviceId() != null && !devices.existsByIdAndUserId(c.deviceId(), userId)) {
            throw new Invalid("history.device_id is not registered");
        }
        if (history.existsById(c.id())) {
            return; // History entries never change.
        }
        HistoryEvent e = new HistoryEvent(c.id());
        e.setNoteId(c.noteId());
        e.setDeviceId(c.deviceId());
        e.setType(c.type());
        e.setPayload(c.payload());
        e.setOccurredAt(c.occurredAt());
        history.saveAndFlush(e);
    }

    private void applyLabel(UUID userId, LabelChange c) {
        Optional<UUID> owner = labels.findOwnerId(c.id());
        if (owner.isPresent() && !owner.get().equals(userId)) {
            throw new Invalid("The label was not found.");
        }
        if (c.op().equals("delete")) {
            // The database cascade removes the label from every note. The notes stay.
            owner.ifPresent(id -> labels.deleteById(c.id()));
            labels.flush();
            return;
        }
        if (labels.nameTakenByAnother(userId, c.name(), c.id())) {
            throw new Invalid("A label with this name already exists.");
        }
        Label label = labels.findById(c.id()).orElseGet(() -> new Label(c.id(), userId));
        label.setName(c.name());
        label.setUpdatedAt(c.updatedAt());
        labels.saveAndFlush(label);
    }

    private void applyReminder(UUID userId, ReminderChange c) {
        requireOwnNote(userId, c.noteId());
        if (c.op().equals("delete")) {
            reminders.findById(c.noteId()).ifPresent(reminders::delete);
            reminders.flush();
            return;
        }
        Reminder reminder = reminders.findById(c.noteId()).orElseGet(() -> new Reminder(c.noteId(), userId));
        reminder.setFireAt(c.fireAt());
        reminder.setRepeatInterval(c.repeatInterval());
        reminder.setLastFiredAt(c.lastFiredAt());
        reminder.setDismissedAt(c.dismissedAt());
        reminder.setUpdatedAt(c.updatedAt());
        reminders.saveAndFlush(reminder);
    }
}
