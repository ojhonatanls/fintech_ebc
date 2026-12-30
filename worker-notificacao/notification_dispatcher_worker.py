# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from collections import OrderedDict, deque
from dataclasses import dataclass, field
from datetime import datetime
from decimal import Decimal, InvalidOperation
from enum import Enum
import hashlib
import hmac
import json
import math
import random
import re
import threading
import time
from typing import Callable, Mapping, Protocol


class Channel(Enum):
    PUSH = "push"
    SMS = "sms"
    EMAIL = "email"
    WEBHOOK = "webhook"


class DeliveryStatus(Enum):
    DELIVERED = "delivered"
    FAILED = "failed"
    RATE_LIMITED = "rate_limited"
    SKIPPED = "skipped"


@dataclass(frozen=True)
class Notification:
    notification_id: str
    recipient_id: str
    channels: tuple[Channel, ...]
    payload: Mapping[str, object]
    state_sequence: int | None = None
    state_name: str | None = None


@dataclass(frozen=True)
class ProviderResponse:
    accepted: bool
    provider_reference: str | None = None
    retry_after_seconds: float | None = None
    error_code: str | None = None


@dataclass(frozen=True)
class DeliveryAttempt:
    attempt_number: int
    status: DeliveryStatus
    provider_reference: str | None
    error_code: str | None
    delay_before_seconds: float


@dataclass(frozen=True)
class ChannelDelivery:
    channel: Channel
    status: DeliveryStatus
    attempts: tuple[DeliveryAttempt, ...]


@dataclass(frozen=True)
class DispatchResult:
    notification_id: str
    deliveries: tuple[ChannelDelivery, ...]

    @property
    def delivered_channels(self) -> tuple[Channel, ...]:
        return tuple(
            delivery.channel
            for delivery in self.deliveries
            if delivery.status is DeliveryStatus.DELIVERED
        )

    @property
    def successful(self) -> bool:
        return bool(self.deliveries) and all(
            delivery.status is DeliveryStatus.DELIVERED
            for delivery in self.deliveries
        )


@dataclass(frozen=True)
class CompletedDeliveryCacheStatistics:
    entry_count: int
    maximum_entries: int
    retention_seconds: float
    hits: int
    misses: int
    writes: int
    expirations: int
    evictions: int

    def as_dict(self) -> dict[str, int | float]:
        return {
            "entryCount": self.entry_count,
            "maximumEntries": self.maximum_entries,
            "retentionSeconds": self.retention_seconds,
            "hits": self.hits,
            "misses": self.misses,
            "writes": self.writes,
            "expirations": self.expirations,
            "evictions": self.evictions,
        }


@dataclass(frozen=True)
class _CompletedDeliveryEntry:
    delivery: ChannelDelivery
    expires_at: float
    state_sequence: int | None = None
    state_name: str | None = None


@dataclass
class _DispatchFlight:
    event: threading.Event = field(default_factory=threading.Event)
    result: ChannelDelivery | None = None
    state_sequence: int | None = None
    state_name: str | None = None


class CompletedDeliveryCache:
    def __init__(
        self,
        maximum_entries: int = 10_000,
        retention_seconds: float = 86_400.0,
        clock: Callable[[], float] = time.monotonic,
    ):
        if (
            isinstance(maximum_entries, bool)
            or not isinstance(maximum_entries, int)
            or maximum_entries < 1
        ):
            raise ValueError("maximum_entries must be a positive integer")
        if (
            isinstance(retention_seconds, bool)
            or not isinstance(retention_seconds, (int, float))
        ):
            raise ValueError("retention_seconds must be finite and positive")
        try:
            normalized_retention = float(retention_seconds)
        except OverflowError:
            raise ValueError(
                "retention_seconds must be finite and positive"
            ) from None
        if not math.isfinite(normalized_retention) or normalized_retention <= 0:
            raise ValueError("retention_seconds must be finite and positive")
        if not callable(clock):
            raise TypeError("clock must be callable")
        self._maximum_entries = maximum_entries
        self._retention_seconds = normalized_retention
        self._clock = clock
        self._entries: OrderedDict[
            tuple[str, Channel],
            _CompletedDeliveryEntry,
        ] = OrderedDict()
        self._hits = 0
        self._misses = 0
        self._writes = 0
        self._expirations = 0
        self._evictions = 0
        self._lock = threading.RLock()

    def get(
        self,
        key: tuple[str, Channel],
        state_sequence: int | None = None,
        state_name: str | None = None,
    ) -> ChannelDelivery | None:
        normalized_key = self._key(key)
        self._validate_state(state_sequence, state_name)
        with self._lock:
            entry = self._entries.get(normalized_key)
            if entry is None:
                self._misses += 1
                return None
            now = self._now()
            if entry.expires_at <= now:
                del self._entries[normalized_key]
                self._expirations += 1
                self._misses += 1
                return None
            self._entries.move_to_end(normalized_key)
            if state_sequence is None or entry.state_sequence is None:
                self._hits += 1
                return entry.delivery
            if state_sequence <= entry.state_sequence:
                self._hits += 1
                return entry.delivery
            if entry.state_name in {"COMPLETED", "REJECTED"}:
                self._hits += 1
                return entry.delivery
            self._misses += 1
            return None

    def remember(
        self,
        key: tuple[str, Channel],
        delivery: ChannelDelivery,
        state_sequence: int | None = None,
        state_name: str | None = None,
    ) -> None:
        normalized_key = self._key(key)
        self._validate_state(state_sequence, state_name)
        if not isinstance(delivery, ChannelDelivery):
            raise TypeError("delivery must be a ChannelDelivery")
        if delivery.channel is not normalized_key[1]:
            raise ValueError("delivery channel does not match cache key")
        if delivery.status is not DeliveryStatus.DELIVERED:
            raise ValueError("only delivered results can be cached")
        with self._lock:
            now = self._now()
            expires_at = now + self._retention_seconds
            if not math.isfinite(expires_at):
                raise ValueError("cache expiration time must be finite")
            previous = self._entries.get(normalized_key)
            if previous is not None and state_sequence is not None:
                if previous.state_sequence is not None:
                    if state_sequence < previous.state_sequence:
                        raise ValueError("cannot replace a newer PIX MED delivery state")
                    if (
                        state_sequence == previous.state_sequence
                        and state_name != previous.state_name
                    ):
                        raise ValueError("PIX MED terminal state cannot be replaced")
                    if (
                        previous.state_name in {"COMPLETED", "REJECTED"}
                        and state_name != previous.state_name
                    ):
                        raise ValueError("PIX MED terminal state cannot be replaced")
            self._entries[normalized_key] = _CompletedDeliveryEntry(
                delivery,
                expires_at,
                state_sequence,
                state_name,
            )
            self._entries.move_to_end(normalized_key)
            self._writes += 1
            while len(self._entries) > self._maximum_entries:
                self._entries.popitem(last=False)
                self._evictions += 1

    def discard(self, key: tuple[str, Channel]) -> bool:
        normalized_key = self._key(key)
        with self._lock:
            return self._entries.pop(normalized_key, None) is not None

    def statistics(self) -> CompletedDeliveryCacheStatistics:
        with self._lock:
            return CompletedDeliveryCacheStatistics(
                len(self._entries),
                self._maximum_entries,
                self._retention_seconds,
                self._hits,
                self._misses,
                self._writes,
                self._expirations,
                self._evictions,
            )

    def __len__(self) -> int:
        with self._lock:
            return len(self._entries)

    def _key(self, value: tuple[str, Channel]) -> tuple[str, Channel]:
        if not isinstance(value, tuple) or len(value) != 2:
            raise TypeError("cache key must be a notification and channel pair")
        notification_id, channel = value
        if not isinstance(notification_id, str) or not notification_id.strip():
            raise ValueError("cache notification id must be non-empty text")
        if not isinstance(channel, Channel):
            raise TypeError("cache channel must be a Channel")
        return notification_id, channel

    def _validate_state(
        self,
        state_sequence: int | None,
        state_name: str | None,
    ) -> None:
        if state_sequence is None:
            if state_name is not None:
                raise ValueError("state_name requires a state_sequence")
            return
        if (
            isinstance(state_sequence, bool)
            or not isinstance(state_sequence, int)
            or state_sequence < 1
        ):
            raise ValueError("state_sequence must be a positive integer")
        if state_name not in {
            "ACCEPTED",
            "PROCESSING",
            "COMPLETED",
            "REJECTED",
        }:
            raise ValueError("state_name is invalid")

    def _now(self) -> float:
        value = self._clock()
        if (
            isinstance(value, bool)
            or not isinstance(value, (int, float))
        ):
            raise ValueError("cache clock must return a finite number")
        try:
            normalized = float(value)
        except OverflowError:
            raise ValueError("cache clock must return a finite number") from None
        if not math.isfinite(normalized):
            raise ValueError("cache clock must return a finite number")
        return normalized


class NotificationProvider(Protocol):
    def send(self, notification: Notification) -> ProviderResponse:
        ...


class TokenBucketRateLimiter:
    def __init__(
        self,
        capacity: int,
        refill_rate_per_second: float,
        clock: Callable[[], float] = time.monotonic,
    ):
        if not isinstance(capacity, int) or capacity < 1:
            raise ValueError("capacity must be a positive integer")
        if refill_rate_per_second <= 0:
            raise ValueError("refill_rate_per_second must be positive")
        self._capacity = float(capacity)
        self._tokens = float(capacity)
        self._refill_rate = float(refill_rate_per_second)
        self._clock = clock
        self._last_refill = clock()
        self._lock = threading.Lock()

    def acquire(self, tokens: float = 1.0) -> bool:
        if tokens <= 0 or tokens > self._capacity:
            raise ValueError("tokens must be positive and no greater than capacity")
        with self._lock:
            now = self._clock()
            elapsed = max(0.0, now - self._last_refill)
            self._tokens = min(self._capacity, self._tokens + elapsed * self._refill_rate)
            self._last_refill = now
            if self._tokens < tokens:
                return False
            self._tokens -= tokens
            return True


class NotificationDispatcherWorker:
    def __init__(
        self,
        providers: Mapping[Channel, NotificationProvider],
        rate_limiters: Mapping[Channel, TokenBucketRateLimiter] | None = None,
        max_retries: int = 3,
        base_delay_seconds: float = 0.25,
        max_delay_seconds: float = 8.0,
        sleep: Callable[[float], None] = time.sleep,
        jitter: Callable[[float], float] | None = None,
        completed_cache: CompletedDeliveryCache | None = None,
    ):
        if not isinstance(max_retries, int) or max_retries < 0:
            raise ValueError("max_retries must be a non-negative integer")
        if base_delay_seconds < 0 or max_delay_seconds < 0:
            raise ValueError("retry delays cannot be negative")
        self._providers = dict(providers)
        self._rate_limiters = dict(rate_limiters or {})
        self._max_retries = max_retries
        self._base_delay = base_delay_seconds
        self._max_delay = max_delay_seconds
        self._sleep = sleep
        self._jitter = jitter or (lambda delay: random.uniform(0.0, delay * 0.2))
        if completed_cache is not None and not isinstance(
            completed_cache,
            CompletedDeliveryCache,
        ):
            raise TypeError("completed_cache must be a CompletedDeliveryCache")
        self._completed = (
            completed_cache
            if completed_cache is not None
            else CompletedDeliveryCache()
        )
        self._inflight: dict[tuple[str, Channel], _DispatchFlight] = {}
        self._lock = threading.RLock()

    def dispatch(self, notification: Notification) -> DispatchResult:
        self._validate_notification(notification)
        deliveries = []
        for channel in notification.channels:
            key = (notification.notification_id, channel)
            state_sequence = notification.state_sequence
            state_name = notification.state_name
            while True:
                with self._lock:
                    completed = self._completed.get(
                        key,
                        state_sequence,
                        state_name,
                    )
                    if completed is not None:
                        deliveries.append(ChannelDelivery(
                            channel,
                            DeliveryStatus.SKIPPED
                            if completed.status is DeliveryStatus.DELIVERED
                            else completed.status,
                            completed.attempts,
                        ))
                        break
                    in_flight = self._inflight.get(key)
                    if in_flight is None:
                        in_flight = _DispatchFlight(
                            state_sequence=state_sequence,
                            state_name=state_name,
                        )
                        self._inflight[key] = in_flight
                        owns_dispatch = True
                    else:
                        owns_dispatch = False

                if not owns_dispatch:
                    in_flight.event.wait()
                    if (
                        in_flight.result is not None
                        and in_flight.result.status is DeliveryStatus.DELIVERED
                        and (
                            state_sequence is None
                            or in_flight.state_sequence is None
                            or state_sequence <= in_flight.state_sequence
                            or in_flight.state_name in {"COMPLETED", "REJECTED"}
                        )
                    ):
                        deliveries.append(ChannelDelivery(
                            channel,
                            DeliveryStatus.SKIPPED,
                            in_flight.result.attempts,
                        ))
                        break
                    continue

                try:
                    delivery = self._dispatch_channel(notification, channel)
                    in_flight.result = delivery
                    deliveries.append(delivery)
                    if delivery.status is DeliveryStatus.DELIVERED:
                        if state_sequence is None:
                            self._completed.remember(key, delivery)
                        else:
                            self._completed.remember(
                                key,
                                delivery,
                                state_sequence,
                                state_name,
                            )
                    break
                finally:
                    with self._lock:
                        if self._inflight.get(key) is in_flight:
                            del self._inflight[key]
                        in_flight.event.set()
        return DispatchResult(notification.notification_id, tuple(deliveries))

    def completed_cache_statistics(self) -> CompletedDeliveryCacheStatistics:
        return self._completed.statistics()

    def clear_completed_delivery(
        self,
        notification_id: str,
        channel: Channel,
    ) -> bool:
        return self._completed.discard((notification_id, channel))

    def dispatch_pix_med_refund_event(
        self,
        event: Mapping[str, object] | str,
    ) -> DispatchResult:
        normalized_event = self._event_mapping(event)
        if normalized_event.get("schemaVersion") != "1.0":
            raise ValueError("PIX MED notification has an unsupported schema version")
        if normalized_event.get("eventType") != "PIX_MED_REFUND_STATUS_V1":
            raise ValueError("PIX MED notification has an unsupported event type")

        notification_id = self._required_event_text(
            normalized_event.get("notificationId"),
            "notificationId",
        )
        recipient_id = self._required_event_text(
            normalized_event.get("recipientId"),
            "recipientId",
        )
        priority = normalized_event.get("priority")
        if not isinstance(priority, str) or priority not in {"NORMAL", "CRITICAL"}:
            raise ValueError("PIX MED notification has an invalid priority")

        raw_channels = normalized_event.get("channels")
        if not isinstance(raw_channels, list) or not raw_channels:
            raise ValueError("PIX MED notification requires delivery channels")
        channels = []
        for channel_value in raw_channels:
            if not isinstance(channel_value, str):
                raise ValueError("PIX MED notification contains an invalid channel")
            try:
                channels.append(Channel(channel_value))
            except ValueError:
                raise ValueError(
                    f"PIX MED notification contains an unsupported channel: {channel_value}"
                ) from None
        if len(set(channels)) != len(channels):
            raise ValueError("PIX MED notification channels must be unique")

        raw_payload = normalized_event.get("payload")
        if not isinstance(raw_payload, Mapping):
            raise ValueError("PIX MED notification payload must be a mapping")
        payload = self._validate_pix_refund_payload(raw_payload)
        if notification_id != f"pix-med-refund:{payload['refundId']}":
            raise ValueError("PIX MED notification id does not match its refund")
        source_digest = normalized_event.get("sourceDigest")
        expected_digest = self._pix_refund_digest(
            normalized_event,
            payload,
        )
        if (
            not isinstance(source_digest, str)
            or not re.fullmatch(r"[0-9a-f]{64}", source_digest)
            or not hmac.compare_digest(source_digest, expected_digest)
        ):
            raise ValueError("PIX MED notification failed digest validation")

        notification_payload = dict(payload)
        notification_payload["priority"] = priority
        raw_sequence = normalized_event.get("statusSequence")
        expected_sequence = self._status_sequence(str(payload["status"]))
        if raw_sequence is not None and (
            isinstance(raw_sequence, bool)
            or not isinstance(raw_sequence, int)
            or raw_sequence != expected_sequence
        ):
            raise ValueError("PIX MED notification status sequence is invalid")
        return self.dispatch(Notification(
            notification_id,
            recipient_id,
            tuple(channels),
            notification_payload,
            expected_sequence,
            str(payload["status"]),
        ))

    def _dispatch_channel(self, notification: Notification, channel: Channel) -> ChannelDelivery:
        provider = self._providers.get(channel)
        if provider is None:
            attempt = DeliveryAttempt(0, DeliveryStatus.FAILED, None, "PROVIDER_UNAVAILABLE", 0.0)
            return ChannelDelivery(channel, DeliveryStatus.FAILED, (attempt,))

        attempts = []
        delay_before = 0.0
        for attempt_number in range(1, self._max_retries + 2):
            if delay_before:
                self._sleep(delay_before)
            limiter = self._rate_limiters.get(channel)
            if limiter is not None and not limiter.acquire():
                attempts.append(DeliveryAttempt(
                    attempt_number, DeliveryStatus.RATE_LIMITED, None,
                    "RATE_LIMIT_EXCEEDED", delay_before,
                ))
                if attempt_number > self._max_retries:
                    return ChannelDelivery(channel, DeliveryStatus.RATE_LIMITED, tuple(attempts))
                delay_before = self._retry_delay(attempt_number, None)
                continue

            try:
                response = provider.send(notification)
                if not isinstance(response, ProviderResponse):
                    raise TypeError("provider must return ProviderResponse")
                if response.accepted:
                    attempts.append(DeliveryAttempt(
                        attempt_number,
                        DeliveryStatus.DELIVERED,
                        response.provider_reference,
                        None,
                        delay_before,
                    ))
                    return ChannelDelivery(channel, DeliveryStatus.DELIVERED, tuple(attempts))

                retryable = response.retry_after_seconds is not None or (
                    response.error_code is not None
                    and response.error_code.upper() in {"TEMPORARY_FAILURE", "RATE_LIMITED"}
                )
                status = (
                    DeliveryStatus.RATE_LIMITED
                    if response.error_code == "RATE_LIMITED"
                    else DeliveryStatus.FAILED
                )
                attempts.append(DeliveryAttempt(
                    attempt_number,
                    status,
                    response.provider_reference,
                    response.error_code or "DELIVERY_REJECTED",
                    delay_before,
                ))
                if not retryable or attempt_number > self._max_retries:
                    return ChannelDelivery(channel, status, tuple(attempts))
                delay_before = self._retry_delay(attempt_number, response.retry_after_seconds)
            except Exception as error:
                error_code = type(error).__name__.upper()
                attempts.append(DeliveryAttempt(
                    attempt_number, DeliveryStatus.FAILED, None, error_code, delay_before
                ))
                if attempt_number > self._max_retries:
                    return ChannelDelivery(channel, DeliveryStatus.FAILED, tuple(attempts))
                delay_before = self._retry_delay(attempt_number, None)

        return ChannelDelivery(channel, DeliveryStatus.FAILED, tuple(attempts))

    def _retry_delay(self, attempt_number: int, retry_after: float | None) -> float:
        exponential = min(self._max_delay, self._base_delay * (2 ** (attempt_number - 1)))
        provider_delay = max(0.0, retry_after or 0.0)
        jitter = max(0.0, self._jitter(exponential))
        return min(self._max_delay, max(exponential + jitter, provider_delay))

    def _validate_notification(self, notification: Notification) -> None:
        if not isinstance(notification, Notification):
            raise TypeError("notification must be a Notification")
        for value, name in (
            (notification.notification_id, "notification_id"),
            (notification.recipient_id, "recipient_id"),
        ):
            if not isinstance(value, str) or not value.strip():
                raise ValueError(f"{name} must be a non-empty string")
        if not notification.channels:
            raise ValueError("at least one notification channel is required")
        if any(not isinstance(channel, Channel) for channel in notification.channels):
            raise ValueError("notification channels must be Channel values")
        if len(set(notification.channels)) != len(notification.channels):
            raise ValueError("notification channels must be unique")
        if not isinstance(notification.payload, Mapping) or not notification.payload:
            raise ValueError("notification payload must be a non-empty mapping")

    def _event_mapping(
        self,
        event: Mapping[str, object] | str,
    ) -> Mapping[str, object]:
        if isinstance(event, str):
            try:
                event = json.loads(event)
            except json.JSONDecodeError:
                raise ValueError("PIX MED notification is not valid JSON") from None
        if not isinstance(event, Mapping):
            raise TypeError("PIX MED notification must be a mapping or JSON string")
        return event

    def _required_event_text(self, value: object, field_name: str) -> str:
        if not isinstance(value, str) or not value.strip():
            raise ValueError(
                f"PIX MED notification {field_name} must be a non-empty string"
            )
        return value.strip()

    def _status_sequence(self, status: str) -> int:
        if status == "ACCEPTED":
            return 1
        if status == "PROCESSING":
            return 2
        if status in {"COMPLETED", "REJECTED"}:
            return 3
        raise ValueError("PIX MED notification status is unsupported")

    def _validate_pix_refund_payload(
        self,
        payload: Mapping[str, object],
    ) -> dict[str, object]:
        event_name = self._required_event_text(
            payload.get("event"),
            "payload event",
        )
        if event_name != "PIX_MED_REFUND_STATUS":
            raise ValueError("PIX MED notification payload has an invalid event")
        transaction_id = self._required_event_text(
            payload.get("transactionId"),
            "transactionId",
        )
        refund_id = self._required_event_text(
            payload.get("refundId"),
            "refundId",
        )
        raw_amount = payload.get("amount")
        if not isinstance(raw_amount, str):
            raise ValueError("PIX MED notification amount must be a string")
        try:
            amount = Decimal(raw_amount)
            canonical_amount = format(
                amount.quantize(Decimal("0.01")),
                ".2f",
            )
        except (InvalidOperation, ValueError):
            raise ValueError("PIX MED notification amount is invalid") from None
        if (
            not amount.is_finite()
            or amount <= 0
            or amount.as_tuple().exponent < -2
            or canonical_amount != raw_amount
        ):
            raise ValueError("PIX MED notification amount is not canonical")
        status = self._required_event_text(payload.get("status"), "status")
        if status not in {"ACCEPTED", "PROCESSING", "REJECTED", "COMPLETED"}:
            raise ValueError("PIX MED notification status is unsupported")
        reason = self._required_event_text(payload.get("reason"), "reason")
        if reason not in {"FRAUD", "OPERATIONAL_FAILURE"}:
            raise ValueError("PIX MED notification reason is unsupported")
        protocol = payload.get("protocol")
        if protocol is not None and (
            not isinstance(protocol, str) or not protocol.strip()
        ):
            raise ValueError("PIX MED notification protocol is invalid")
        processed_at = self._required_event_text(
            payload.get("processedAt"),
            "processedAt",
        )
        try:
            datetime.fromisoformat(
                processed_at[:-1] + "+00:00"
                if processed_at.endswith("Z")
                else processed_at
            )
        except ValueError:
            raise ValueError("PIX MED notification timestamp is invalid") from None
        return {
            "event": event_name,
            "transactionId": transaction_id,
            "refundId": refund_id,
            "amount": raw_amount,
            "status": status,
            "reason": reason,
            "protocol": protocol,
            "processedAt": processed_at,
        }

    def _pix_refund_digest(
        self,
        event: Mapping[str, object],
        payload: Mapping[str, object],
    ) -> str:
        channel_values = event.get("channels")
        if not isinstance(channel_values, list):
            raise ValueError("PIX MED notification channels must be a list")
        values = [
            str(event.get("schemaVersion")),
            str(event.get("eventType")),
            str(event.get("notificationId")),
            str(event.get("recipientId")),
            ",".join(channel_values),
            str(event.get("priority")),
        ]
        values.extend((
            str(payload["event"]),
            str(payload["transactionId"]),
            str(payload["refundId"]),
            str(payload["amount"]),
            str(payload["status"]),
            str(payload["reason"]),
            "" if payload["protocol"] is None else str(payload["protocol"]),
            str(payload["processedAt"]),
        ))
        canonical = "".join(
            f"{len(value.encode('utf-8'))}:{value}\n"
            for value in values
        )
        return hashlib.sha256(canonical.encode("utf-8")).hexdigest()
