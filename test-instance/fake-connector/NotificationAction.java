package org.openhab.io.openhabcloud;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/** Stands in for the openHAB Cloud Connector in tests: writes the calls to a file and sends nothing. */
public class NotificationAction {
    public static void sendNotification(String userId, String message, String icon, String tag, String title, String referenceId,
            String onClickAction, String mediaAttachmentUrl, String actionButton1, String actionButton2, String actionButton3) {
        write("user", userId, message, icon, tag, title, referenceId, onClickAction, mediaAttachmentUrl, actionButton1, actionButton2, actionButton3);
    }

    public static void sendBroadcastNotification(String message, String icon, String tag, String title, String referenceId,
            String onClickAction, String mediaAttachmentUrl, String actionButton1, String actionButton2, String actionButton3) {
        write("all", message, icon, tag, title, referenceId, onClickAction, mediaAttachmentUrl, actionButton1, actionButton2, actionButton3);
    }

    private static void write(String... values) {
        try {
            Files.writeString(Path.of(System.getProperty("openhab.userdata"), "notifications.txt"), String.join("|", Arrays.asList(values)) + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
