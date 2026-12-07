package br.com.ebc.core.ledger;

public record OutboxQueueSnapshot(
        long pending,
        long processing,
        long published,
        long deadLetter) {

    public long total() {
        return pending + processing + published + deadLetter;
    }

    public boolean hasUndeliveredEvents() {
        return pending > 0 || processing > 0 || deadLetter > 0;
    }
}
