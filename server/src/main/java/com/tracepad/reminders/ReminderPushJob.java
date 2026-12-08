package com.tracepad.reminders;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * The backup push. The device's local timer is primary. This job sends a Web
 * Push to every browser subscription of the owner once a reminder is due, so
 * it still arrives when no Tracepad tab is open. Each browser's service worker
 * drops the push when its own timer already showed that fire time.
 *
 * A reminder is due when its time has come, it isn't dismissed, it wasn't
 * pushed yet, and its note isn't in the trash. Once sent, {@code push_sent_at}
 * is set so it goes out once. A device that moves the time clears it again.
 */
@Slf4j
@Component
public class ReminderPushJob {

    private final ReminderRepository reminders;
    private final WebPushSubscriptionRepository subscriptions;
    private final PushSender sender;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate tx;

    ReminderPushJob(ReminderRepository reminders, WebPushSubscriptionRepository subscriptions, PushSender sender,
            ObjectMapper json, Clock clock, PlatformTransactionManager transactions) {
        this.reminders = reminders;
        this.subscriptions = subscriptions;
        this.sender = sender;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactions);
    }

    @Scheduled(cron = "${tracepad.push.cron:*/15 * * * * *}", zone = "UTC")
    public void run() {
        if (sender.enabled()) {
            pushDue();
        }
    }

    /** Sends every due reminder once. Returns how many were marked sent. */
    public int pushDue() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        int sent = 0;
        // One transaction per reminder, so one bad row doesn't hold back the rest.
        for (UUID noteId : reminders.findDueForPush(now)) {
            try {
                if (Boolean.TRUE.equals(tx.execute(status -> pushOne(noteId, now)))) {
                    sent++;
                }
            } catch (RuntimeException e) {
                log.warn("reminder push failed: {}", e.getClass().getName());
            }
        }
        return sent;
    }

    private boolean pushOne(UUID noteId, OffsetDateTime now) {
        // Checked again under the lock: a device may have moved, dismissed or trashed
        // it since the list was read.
        Reminder reminder = reminders.findLockedById(noteId).orElse(null);
        if (reminder == null || !reminders.isDueForPush(noteId, now)) {
            return false;
        }
        byte[] payload = payload(reminder);
        List<WebPushSubscription> targets = subscriptions.findForUser(reminder.getUserId());
        for (WebPushSubscription target : targets) {
            send(target, payload);
        }
        reminder.setPushSentAt(now);
        reminders.saveAndFlush(reminder);
        return true;
    }

    private void send(WebPushSubscription target, byte[] payload) {
        int status;
        try {
            status = sender.send(target, payload);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("reminder push not delivered: {}", e.getClass().getName());
            return;
        }
        if (status == 404 || status == 410) {
            // The browser dropped this subscription. It subscribes again on its next
            // sign-in.
            subscriptions.delete(target);
            log.info("removed an expired push subscription");
        } else if (status < 200 || status >= 300) {
            log.warn("push service refused a reminder");
        }
    }

    /**
     * What the service worker needs: which note, which fire time (to tell whether
     * this browser already showed it), and the title to show.
     */
    private byte[] payload(Reminder reminder) {
        ObjectNode body = json.createObjectNode();
        body.put("note_id", reminder.getNoteId().toString());
        body.put("fire_at", reminder.getFireAt().toInstant().toString());
        body.put("title", reminders.findNoteTitle(reminder.getNoteId()).orElse(null));
        try {
            return json.writeValueAsBytes(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
