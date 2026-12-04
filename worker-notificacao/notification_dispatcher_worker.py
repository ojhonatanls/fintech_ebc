from collections import deque
from dataclasses import dataclass, field
from enum import Enum
import random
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
        self._completed: dict[tuple[str, Channel], ChannelDelivery] = {}
        self._lock = threading.RLock()

    def dispatch(self, notification: Notification) -> DispatchResult:
        self._validate_notification(notification)
        deliveries = []
        for channel in notification.channels:
            key = (notification.notification_id, channel)
            with self._lock:
                completed = self._completed.get(key)
            if completed is not None:
                deliveries.append(ChannelDelivery(
                    channel,
                    DeliveryStatus.SKIPPED if completed.status is DeliveryStatus.DELIVERED
                    else completed.status,
                    completed.attempts,
                ))
                continue
            delivery = self._dispatch_channel(notification, channel)
            deliveries.append(delivery)
            if delivery.status is DeliveryStatus.DELIVERED:
                with self._lock:
                    self._completed[key] = delivery
        return DispatchResult(notification.notification_id, tuple(deliveries))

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
