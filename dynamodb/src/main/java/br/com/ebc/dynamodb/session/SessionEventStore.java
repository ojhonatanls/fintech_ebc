package br.com.ebc.dynamodb.session;

public interface SessionEventStore {

    ApplyResult apply(SessionLifecycleEvent event);

    enum ApplyResult {
        APPLIED,
        DUPLICATE,
        STALE
    }
}
