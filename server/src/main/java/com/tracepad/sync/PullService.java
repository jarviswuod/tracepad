package com.tracepad.sync;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.tracepad.auth.Device;
import com.tracepad.auth.DeviceRepository;
import com.tracepad.common.ApiException;
import com.tracepad.sync.PullDtos.Change;
import com.tracepad.sync.PullDtos.PullResponse;
import com.tracepad.user.UserRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Answers GET /sync/pull. Tombstones need no special handling: deleting a note
 * forever writes a {@code purge} change_log row, and it comes back like any other row.
 */
@Slf4j
@Service
public class PullService {

    /** Tombstones are kept 60 days, so a device that has been away longer can't trust its bookmark. */
    static final Duration RETENTION = Duration.ofDays(60);

    private final ChangeLogRepository changeLog;
    private final SyncStateRepository syncStates;
    private final DeviceRepository devices;
    private final UserRepository users;
    private final Clock clock;
    private final TransactionTemplate tx;

    PullService(ChangeLogRepository changeLog, SyncStateRepository syncStates, DeviceRepository devices,
            UserRepository users, Clock clock, PlatformTransactionManager transactions) {
        this.changeLog = changeLog;
        this.syncStates = syncStates;
        this.devices = devices;
        this.users = users;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
    }

    public PullResponse pull(UUID userId, UUID deviceId, long since, int limit) {
        try {
            return tx.execute(status -> run(userId, deviceId, since, limit));
        } catch (DataIntegrityViolationException e) {
            // The device's first sync_state row was created at the same moment by a push.
            log.warn("pull retried after a concurrent write");
            return tx.execute(status -> run(userId, deviceId, since, limit));
        }
    }

    private PullResponse run(UUID userId, UUID deviceId, long since, int limit) {
        if (users.findByIdAndDeletedAtIsNull(userId).isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "account_deleted", "This account was deleted. Please log out.");
        }
        if (!devices.existsByIdAndUserId(deviceId, userId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "This device is not registered.");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        SyncState state = syncStates.findById(deviceId).orElseGet(() -> new SyncState(deviceId, userId));
        if (since > 0 && state.getLastPullAt() != null && state.getLastPullAt().isBefore(now.minus(RETENTION))) {
            throw new ApiException(HttpStatus.GONE, "bookmark_too_old",
                    "The bookmark is too old. Download everything again.");
        }
        // One extra row tells whether another page follows.
        List<ChangeLog> found = changeLog.findByUserIdAndSeqGreaterThanOrderBySeqAsc(userId, since,
                PageRequest.of(0, limit + 1));
        boolean hasMore = found.size() > limit;
        List<ChangeLog> page = found.stream().limit(limit).toList();
        // The pushing device's name, for "Laptop is editing" on the other devices.
        Map<UUID, String> names = devices
                .findAllById(page.stream().map(ChangeLog::getDeviceId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Device::getId, Device::getName));
        List<Change> changes = page.stream().map(c -> toChange(c, names.get(c.getDeviceId()))).toList();
        long bookmark = changes.isEmpty() ? since : changes.get(changes.size() - 1).seq();
        state.setLastPulledSeq(bookmark);
        state.setLastPullAt(now);
        syncStates.save(state);
        return new PullResponse(changes, bookmark, hasMore);
    }

    private static Change toChange(ChangeLog c, String deviceName) {
        return new Change(c.getSeq(), c.getRowId(), c.getDeviceId(), deviceName, c.getEntityType(), c.getEntityId(), c.getOp(),
                c.getPayload(), c.getClientAt().withOffsetSameInstant(ZoneOffset.UTC),
                c.getReceivedAt().withOffsetSameInstant(ZoneOffset.UTC));
    }
}
