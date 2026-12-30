package com.ironjarvis.deck;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Home-tab notification counters only. Reads active notification categories for counts;
 * never reads, stores, logs, or transmits notification text, senders, or titles.
 * Notification listener access is opt-in via Android Settings and off by default.
 */
public final class JarvisNotificationCounter extends NotificationListenerService {
    private static final AtomicInteger TOTAL = new AtomicInteger(0);
    private static final AtomicInteger MESSAGES = new AtomicInteger(0);
    private static final AtomicBoolean BOUND = new AtomicBoolean(false);

    @Override
    public void onListenerConnected() {
        BOUND.set(true);
        recount();
    }

    @Override
    public void onListenerDisconnected() {
        BOUND.set(false);
        TOTAL.set(0);
        MESSAGES.set(0);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        recount();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        recount();
    }

    private void recount() {
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) return;
            int total = 0, msg = 0;
            for (StatusBarNotification s : active) {
                if (s == null || s.isOngoing()) continue;
                total++;
                String cat = s.getNotification() == null ? "" : String.valueOf(s.getNotification().category);
                if ("msg".equals(cat) || "email".equals(cat) || "chat".equals(cat)) msg++;
            }
            TOTAL.set(total);
            MESSAGES.set(msg);
        } catch (Exception ignored) {
        }
    }

    public static int totalCount() { return TOTAL.get(); }
    public static int messageCount() { return MESSAGES.get(); }
    public static boolean isBound() { return BOUND.get(); }
}
