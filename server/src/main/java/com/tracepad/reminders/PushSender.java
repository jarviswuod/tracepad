package com.tracepad.reminders;

/** Sends one encrypted Web Push message to one browser. */
public interface PushSender {

    /** False when the VAPID keys are not set. Then nothing is sent. */
    boolean enabled();

    /**
     * Sends {@code payload} to the subscription and returns the push service's
     * HTTP status. 404 and 410 mean the subscription is gone. Throws when the push
     * service can't be reached.
     */
    int send(WebPushSubscription subscription, byte[] payload) throws Exception;
}
