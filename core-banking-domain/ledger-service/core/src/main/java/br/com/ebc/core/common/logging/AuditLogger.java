package br.com.ebc.core.common.logging;

import org.springframework.stereotype.Component;

@Component
public class AuditLogger {
    public void logAction(String user, String action) {
        System.out.println("AUDIT LOG [" + java.time.LocalDateTime.now() + "] User: " + user + " | Action: " + action);
    }
}
