package com.tracepad.reminders;

import java.security.GeneralSecurityException;
import java.security.Security;
import java.util.concurrent.TimeUnit;

import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.springframework.stereotype.Component;

import com.tracepad.config.TracepadProperties;

import lombok.extern.slf4j.Slf4j;
import nl.martijndwars.webpush.Encoding;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;

/**
 * {@link PushSender} on the {@code web-push} library, signed with the server's
 * VAPID keys.
 */
@Slf4j
@Component
class VapidPushSender implements PushSender {

    /**
     * How long a push service may hold the message for an offline browser: one
     * hour.
     */
    private static final int TTL_SECONDS = 3600;
    private static final long TIMEOUT_SECONDS = 15;

    private final PushService service;

    VapidPushSender(TracepadProperties props) throws GeneralSecurityException {
        TracepadProperties.Push push = props.push();
        if (!push.configured()) {
            log.info("web push is off: no VAPID keys");
            service = null;
            return;
        }
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
        service = new PushService(push.vapidPublicKey(), push.vapidPrivateKey(), push.subject());
    }

    @Override
    public boolean enabled() {
        return service != null;
    }

    @Override
    public int send(WebPushSubscription subscription, byte[] payload) throws Exception {
        if (service == null) {
            throw new IllegalStateException("web push is off");
        }
        Notification notification = new Notification(subscription.getEndpoint(), subscription.getP256dh(),
                subscription.getAuth(), payload, TTL_SECONDS);
        return service.sendAsync(notification, Encoding.AES128GCM).get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .getStatusLine().getStatusCode();
    }
}
