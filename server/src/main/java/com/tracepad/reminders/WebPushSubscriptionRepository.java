package com.tracepad.reminders;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface WebPushSubscriptionRepository extends JpaRepository<WebPushSubscription, UUID> {

        /**
         * Saves the browser's subscription for this device. The endpoint belongs to
         * one browser, so a known endpoint moves to the device that sent it last,
         * with its new keys. One statement, so two saves of the same endpoint can't
         * both insert.
         */
        @Transactional
        @Modifying(flushAutomatically = true, clearAutomatically = true)
        @Query(nativeQuery = true, value = """
                        INSERT INTO web_push_subscriptions (id, device_id, endpoint, p256dh, auth, created_at)
                        VALUES (:id, :deviceId, :endpoint, :p256dh, :auth, :now)
                        ON CONFLICT (endpoint) DO UPDATE
                          SET device_id = EXCLUDED.device_id, p256dh = EXCLUDED.p256dh, auth = EXCLUDED.auth
                        """)
        void upsert(@Param("id") UUID id, @Param("deviceId") UUID deviceId, @Param("endpoint") String endpoint,
                        @Param("p256dh") String p256dh, @Param("auth") String auth, @Param("now") OffsetDateTime now);

        /** Every browser subscription on this user's devices. */
        @Query("select s from WebPushSubscription s, Device d where d.id = s.deviceId and d.userId = :userId")
        List<WebPushSubscription> findForUser(@Param("userId") UUID userId);
}
