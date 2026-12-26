package com.zippto.analytics.exception;

import java.sql.SQLException;

/**
 * Thrown when MySQL exhausts tablespace or persistent volume disk capacity
 * (e.g. SQLState HY000, error code 1114: "The table 'orders' is full").
 */
public class DatabaseStorageFullException extends RuntimeException {

    public DatabaseStorageFullException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Walks an exception cause chain to detect MySQL error 1114 (ER_RECORD_FILE_FULL)
     * or OS-level disk-full messages.
     */
    public static boolean isStorageFullError(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof DatabaseStorageFullException) {
                return true;
            }
            if (cur instanceof SQLException sqlEx) {
                if (sqlEx.getErrorCode() == 1114) {
                    return true;
                }
                String msg = sqlEx.getMessage() == null ? "" : sqlEx.getMessage().toLowerCase();
                if ("HY000".equalsIgnoreCase(sqlEx.getSQLState())
                    && (msg.contains("is full") || msg.contains("no space left on device"))) {
                    return true;
                }
            }
            String msg = cur.getMessage() == null ? "" : cur.getMessage().toLowerCase();
            if (msg.contains("error code [1114]") || msg.contains("no space left on device")
                || (msg.contains("the table '") && msg.contains("' is full"))) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }
}
