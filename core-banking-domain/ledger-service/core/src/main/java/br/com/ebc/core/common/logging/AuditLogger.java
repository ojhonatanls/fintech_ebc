package br.com.ebc.core.common.logging;
public class AuditLogger {
    public void logAction(String user, String action) {
        System.out.println("AUDIT: " + user + " performed " + action);
    }
}
