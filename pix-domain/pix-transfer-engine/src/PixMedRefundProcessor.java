package br.com.ebc.pix.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;

public class PixMedRefundProcessor {

    public RefundReceipt process(RefundRequest request, RefundGateway gateway) {
        Objects.requireNonNull(request, "A solicitação MED deve ser informada.");
        Objects.requireNonNull(gateway, "O canal de devolução MED deve ser informado.");

        String endToEndId = requiredText(request.originalEndToEndId(), "O EndToEndId original");
        String refundId = requiredText(request.refundId(), "O identificador da devolução");
        BigDecimal originalAmount = positiveAmount(request.originalAmount(), "O valor original");
        BigDecimal refundedAmount = nonNegativeAmount(request.alreadyRefunded(), "O total devolvido");
        BigDecimal amount = positiveAmount(request.refundAmount(), "O valor da devolução");
        Objects.requireNonNull(request.reason(), "O motivo MED deve ser informado.");
        Instant receivedAt = Objects.requireNonNull(
                request.receivedAt(), "O instante de recebimento deve ser informado.");

        BigDecimal remaining = originalAmount.subtract(refundedAmount);
        if (remaining.signum() <= 0 || amount.compareTo(remaining) > 0) {
            throw new IllegalArgumentException(
                    "O valor da devolução excede o saldo devolvível da transação original.");
        }

        RefundCommand command = new RefundCommand(
                endToEndId, refundId, amount, request.reason(), receivedAt);
        RefundReceipt receipt = Objects.requireNonNull(
                gateway.submit(command), "O canal MED retornou uma resposta vazia.");
        if (!refundId.equals(receipt.refundId())
                || amount.compareTo(receipt.amount()) != 0
                || receipt.status() == null) {
            throw new IllegalStateException("A resposta MED não corresponde à solicitação enviada.");
        }
        return receipt;
    }

    private String requiredText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " deve ser informado.");
        }
        return value.trim();
    }

    private BigDecimal positiveAmount(BigDecimal value, String name) {
        BigDecimal amount = monetaryAmount(value, name);
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException(name + " deve ser positivo.");
        }
        return amount;
    }

    private BigDecimal nonNegativeAmount(BigDecimal value, String name) {
        BigDecimal amount = monetaryAmount(value, name);
        if (amount.signum() < 0) {
            throw new IllegalArgumentException(name + " não pode ser negativo.");
        }
        return amount;
    }

    private BigDecimal monetaryAmount(BigDecimal value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " deve ser informado.");
        }
        if (value.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(name + " deve ter no máximo duas casas decimais.");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    public enum RefundReason {
        FRAUD,
        OPERATIONAL_FAILURE
    }

    public enum RefundStatus {
        ACCEPTED,
        PROCESSING,
        REJECTED,
        COMPLETED
    }

    public record RefundRequest(
            String originalEndToEndId,
            String refundId,
            BigDecimal originalAmount,
            BigDecimal alreadyRefunded,
            BigDecimal refundAmount,
            RefundReason reason,
            Instant receivedAt) {
    }

    public record RefundCommand(
            String originalEndToEndId,
            String refundId,
            BigDecimal amount,
            RefundReason reason,
            Instant receivedAt) {
    }

    public record RefundReceipt(
            String refundId,
            BigDecimal amount,
            RefundStatus status,
            String protocol) {
    }

    @FunctionalInterface
    public interface RefundGateway {
        RefundReceipt submit(RefundCommand command);
    }
}
