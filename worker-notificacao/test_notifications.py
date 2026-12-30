# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import hashlib
import json
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor

from notification_dispatcher_worker import (
    Channel,
    ChannelDelivery,
    CompletedDeliveryCache,
    DeliveryAttempt,
    DeliveryStatus,
    Notification,
    NotificationDispatcherWorker,
    ProviderResponse,
    TokenBucketRateLimiter,
)


class SuccessfulProvider:
    def __init__(self, channel_name):
        self.channel_name = channel_name
        self.sent = []
        self.notifications = []

    def send(self, notification):
        self.sent.append(notification.notification_id)
        self.notifications.append(notification)
        return ProviderResponse(True, f"{self.channel_name}-receipt-001")


class NotificationDispatcherTest(unittest.TestCase):
    def _pix_med_event(
        self,
        refund_id="MED-2001",
        status="ACCEPTED",
        status_sequence=1,
    ):
        payload = {
            "event": "PIX_MED_REFUND_STATUS",
            "transactionId": "E2E-2001",
            "refundId": refund_id,
            "amount": "12.50",
            "status": status,
            "reason": "FRAUD",
            "protocol": "PROTOCOL-2001",
            "processedAt": "2026-12-07T14:20:00Z",
        }
        event = {
            "schemaVersion": "1.0",
            "eventType": "PIX_MED_REFUND_STATUS_V1",
            "notificationId": f"pix-med-refund:{refund_id}",
            "recipientId": "customer-2001",
            "channels": ["push", "email", "sms"],
            "priority": "CRITICAL",
            "statusSequence": status_sequence,
            "payload": payload,
        }
        self._seal_event(event)
        return event

    def _seal_event(self, event):
        payload = event["payload"]
        values = (
            event["schemaVersion"],
            event["eventType"],
            event["notificationId"],
            event["recipientId"],
            ",".join(event["channels"]),
            event["priority"],
        )
        values += (
            payload["event"],
            payload["transactionId"],
            payload["refundId"],
            payload["amount"],
            payload["status"],
            payload["reason"],
            payload["protocol"] or "",
            payload["processedAt"],
        )
        canonical = "".join(
            f"{len(value.encode('utf-8'))}:{value}\n"
            for value in values
        )
        event["sourceDigest"] = hashlib.sha256(
            canonical.encode("utf-8")
        ).hexdigest()

    def test_dispatches_transactional_notification_across_all_channels(self):
        channels = (Channel.PUSH, Channel.SMS, Channel.EMAIL, Channel.WEBHOOK)
        providers = {channel: SuccessfulProvider(channel.value) for channel in channels}
        limiters = {
            channel: TokenBucketRateLimiter(capacity=5, refill_rate_per_second=5)
            for channel in channels
        }
        worker = NotificationDispatcherWorker(
            providers,
            rate_limiters=limiters,
            max_retries=2,
            sleep=lambda _: None,
            jitter=lambda _: 0.0,
        )
        notification = Notification(
            "txn-notification-7001",
            "customer-184",
            channels,
            {
                "event": "PIX_SETTLED",
                "transactionId": "PIX-7001",
                "amount": "250.00",
                "currency": "BRL",
            },
        )

        result = worker.dispatch(notification)

        self.assertTrue(result.successful)
        self.assertEqual(channels, result.delivered_channels)
        self.assertEqual(4, len(result.deliveries))
        for delivery in result.deliveries:
            self.assertEqual(DeliveryStatus.DELIVERED, delivery.status)
            self.assertEqual(1, len(delivery.attempts))
            self.assertEqual(
                f"{delivery.channel.value}-receipt-001",
                delivery.attempts[0].provider_reference,
            )
        self.assertTrue(all(provider.sent == ["txn-notification-7001"]
                            for provider in providers.values()))

    def test_dispatches_pix_med_contract_from_mapping_or_json_once(self):
        channels = (Channel.PUSH, Channel.EMAIL, Channel.SMS)
        providers = {channel: SuccessfulProvider(channel.value) for channel in channels}
        worker = NotificationDispatcherWorker(
            providers,
            max_retries=0,
            sleep=lambda _: None,
            jitter=lambda _: 0.0,
        )
        event = self._pix_med_event()

        first = worker.dispatch_pix_med_refund_event(event)
        repeated = worker.dispatch_pix_med_refund_event(json.dumps(event))

        self.assertTrue(first.successful)
        self.assertEqual(channels, first.delivered_channels)
        self.assertEqual(
            "PIX_MED_REFUND_STATUS",
            providers[Channel.PUSH].notifications[0].payload["event"],
        )
        self.assertEqual(DeliveryStatus.SKIPPED, repeated.deliveries[0].status)
        self.assertTrue(all(
            provider.sent == ["pix-med-refund:MED-2001"]
            for provider in providers.values()
        ))

    def test_dispatches_each_new_med_state_once_and_skips_replays_and_old_states(self):
        provider = SuccessfulProvider("push")
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            max_retries=0,
            sleep=lambda _: None,
        )
        accepted = self._pix_med_event()
        processing = self._pix_med_event(
            status="PROCESSING",
            status_sequence=2,
        )
        completed = self._pix_med_event(
            status="COMPLETED",
            status_sequence=3,
        )
        rejected = self._pix_med_event(
            status="REJECTED",
            status_sequence=3,
        )

        accepted_result = worker.dispatch_pix_med_refund_event(accepted)
        processing_result = worker.dispatch_pix_med_refund_event(processing)
        replay_result = worker.dispatch_pix_med_refund_event(processing)
        out_of_order_result = worker.dispatch_pix_med_refund_event(accepted)
        completed_result = worker.dispatch_pix_med_refund_event(completed)
        terminal_conflict_result = worker.dispatch_pix_med_refund_event(rejected)

        self.assertEqual(DeliveryStatus.DELIVERED, accepted_result.deliveries[0].status)
        self.assertEqual(DeliveryStatus.DELIVERED, processing_result.deliveries[0].status)
        self.assertEqual(DeliveryStatus.SKIPPED, replay_result.deliveries[0].status)
        self.assertEqual(DeliveryStatus.SKIPPED, out_of_order_result.deliveries[0].status)
        self.assertEqual(DeliveryStatus.DELIVERED, completed_result.deliveries[0].status)
        self.assertEqual(
            DeliveryStatus.SKIPPED,
            terminal_conflict_result.deliveries[0].status,
        )
        self.assertEqual(3, len(provider.notifications))
        self.assertEqual(
            ["ACCEPTED", "PROCESSING", "COMPLETED"],
            [item.state_name for item in provider.notifications],
        )

    def test_reads_legacy_med_payload_with_extra_and_null_fields(self):
        provider = SuccessfulProvider("push")
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            max_retries=0,
            sleep=lambda _: None,
        )
        event = self._pix_med_event()
        event.pop("statusSequence")
        event["payload"]["protocol"] = None
        event["payload"]["legacyReference"] = None
        self._seal_event(event)

        result = worker.dispatch_pix_med_refund_event(event)

        self.assertEqual(DeliveryStatus.DELIVERED, result.deliveries[0].status)
        self.assertEqual("ACCEPTED", provider.notifications[0].state_name)

    def test_rejects_med_state_sequence_that_does_not_match_status(self):
        provider = SuccessfulProvider("push")
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            max_retries=0,
            sleep=lambda _: None,
        )
        event = self._pix_med_event(status="PROCESSING", status_sequence=1)
        self._seal_event(event)

        with self.assertRaisesRegex(ValueError, "status sequence"):
            worker.dispatch_pix_med_refund_event(event)
        self.assertEqual([], provider.sent)

    def test_concurrent_dispatch_sends_a_notification_channel_once(self):
        class BlockingProvider:
            def __init__(self):
                self.calls = 0
                self.lock = threading.Lock()
                self.first_send_started = threading.Event()
                self.duplicate_send_started = threading.Event()
                self.release_first_send = threading.Event()

            def send(self, notification):
                with self.lock:
                    self.calls += 1
                    call_number = self.calls
                if call_number == 1:
                    self.first_send_started.set()
                    self.release_first_send.wait(timeout=2)
                else:
                    self.duplicate_send_started.set()
                return ProviderResponse(True, f"push-receipt-{call_number}")

        provider = BlockingProvider()
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            max_retries=0,
            sleep=lambda _: None,
        )
        notification = Notification(
            "txn-notification-concurrent",
            "customer-184",
            (Channel.PUSH,),
            {"event": "PIX_SETTLED", "transactionId": "PIX-7001"},
        )

        with ThreadPoolExecutor(max_workers=2) as executor:
            first = executor.submit(worker.dispatch, notification)
            self.assertTrue(provider.first_send_started.wait(timeout=1))
            second = executor.submit(worker.dispatch, notification)
            try:
                self.assertFalse(provider.duplicate_send_started.wait(timeout=1))
            finally:
                provider.release_first_send.set()
            first_result = first.result(timeout=2)
            second_result = second.result(timeout=2)

        self.assertTrue(first_result.successful)
        self.assertEqual(DeliveryStatus.SKIPPED, second_result.deliveries[0].status)
        self.assertEqual(1, provider.calls)

    def test_waiting_dispatcher_does_not_duplicate_after_cache_eviction(self):
        class EvictingCache(CompletedDeliveryCache):
            def __init__(self):
                super().__init__(maximum_entries=1, retention_seconds=100)
                self.injected = False

            def remember(self, key, delivery):
                super().remember(key, delivery)
                if key == ("single-flight-eviction", Channel.PUSH) and not self.injected:
                    self.injected = True
                    super().remember(
                        ("forced-eviction", Channel.SMS),
                        ChannelDelivery(
                            Channel.SMS,
                            DeliveryStatus.DELIVERED,
                            (
                                DeliveryAttempt(
                                    1,
                                    DeliveryStatus.DELIVERED,
                                    "forced-receipt",
                                    None,
                                    0.0,
                                ),
                            ),
                        ),
                    )

        class BlockingProvider:
            def __init__(self):
                self.calls = 0
                self.lock = threading.Lock()
                self.first_send_started = threading.Event()
                self.second_send_started = threading.Event()
                self.release_first_send = threading.Event()

            def send(self, notification):
                with self.lock:
                    self.calls += 1
                    call_number = self.calls
                if call_number == 1:
                    self.first_send_started.set()
                    self.release_first_send.wait(timeout=2)
                else:
                    self.second_send_started.set()
                return ProviderResponse(True, f"receipt-{call_number}")

        provider = BlockingProvider()
        cache = EvictingCache()
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            completed_cache=cache,
            max_retries=0,
            sleep=lambda _: None,
        )
        notification = Notification(
            "single-flight-eviction",
            "customer-184",
            (Channel.PUSH,),
            {"event": "PIX_SETTLED"},
        )

        with ThreadPoolExecutor(max_workers=2) as executor:
            first = executor.submit(worker.dispatch, notification)
            self.assertTrue(provider.first_send_started.wait(timeout=1))
            second = executor.submit(worker.dispatch, notification)
            try:
                self.assertFalse(provider.second_send_started.wait(timeout=0.1))
            finally:
                provider.release_first_send.set()
            first_result = first.result(timeout=2)
            second_result = second.result(timeout=2)

        self.assertEqual(1, provider.calls)
        self.assertEqual(1, cache.statistics().evictions)
        self.assertEqual(
            DeliveryStatus.DELIVERED,
            first_result.deliveries[0].status,
        )
        self.assertEqual(
            DeliveryStatus.SKIPPED,
            second_result.deliveries[0].status,
        )

    def test_rejects_tampered_med_event_before_contacting_provider(self):
        provider = SuccessfulProvider("push")
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            max_retries=0,
            sleep=lambda _: None,
        )
        event = self._pix_med_event()
        event["payload"]["amount"] = "13.50"

        with self.assertRaisesRegex(ValueError, "digest validation"):
            worker.dispatch_pix_med_refund_event(event)
        self.assertEqual([], provider.sent)

    def test_rejects_unsupported_channel_status_and_noncanonical_amount(self):
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: SuccessfulProvider("push")},
            max_retries=0,
            sleep=lambda _: None,
        )
        event = self._pix_med_event()
        event["channels"] = ["push", "pager"]
        with self.assertRaisesRegex(ValueError, "unsupported channel"):
            worker.dispatch_pix_med_refund_event(event)

        event = self._pix_med_event()
        event["payload"]["amount"] = "12.500"
        with self.assertRaisesRegex(ValueError, "not canonical"):
            worker.dispatch_pix_med_refund_event(event)

    def test_dispatches_a_thousand_med_events_without_crossing_recipients(self):
        channels = (Channel.PUSH, Channel.EMAIL, Channel.SMS)
        providers = {
            channel: SuccessfulProvider(channel.value)
            for channel in channels
        }
        worker = NotificationDispatcherWorker(
            providers,
            max_retries=0,
            sleep=lambda _: None,
        )

        for index in range(1000):
            event = self._pix_med_event(f"MED-STRESS-{index}")
            event["recipientId"] = f"customer-{index}"
            self._seal_event(event)
            result = worker.dispatch_pix_med_refund_event(event)
            self.assertTrue(result.successful)

        for provider in providers.values():
            self.assertEqual(1000, len(provider.sent))
            self.assertEqual(1000, len(set(provider.sent)))


class MutableClock:
    def __init__(self, value=100.0):
        self.value = value
        self.lock = threading.Lock()

    def __call__(self):
        with self.lock:
            return self.value

    def advance(self, seconds):
        with self.lock:
            self.value += seconds


class CompletedDeliveryCacheTest(unittest.TestCase):
    def _delivery(self, notification_id, channel=Channel.PUSH):
        return ChannelDelivery(
            channel,
            DeliveryStatus.DELIVERED,
            (
                DeliveryAttempt(
                    1,
                    DeliveryStatus.DELIVERED,
                    f"receipt-{notification_id}",
                    None,
                    0.0,
                ),
            ),
        )

    def _notification(self, notification_id, channels=(Channel.PUSH,)):
        return Notification(
            notification_id,
            "customer-cache-test",
            channels,
            {"event": "PIX_SETTLED", "transactionId": notification_id},
        )

    def test_records_and_returns_successful_delivery(self):
        cache = CompletedDeliveryCache()
        key = ("notification-1", Channel.PUSH)
        delivery = self._delivery("notification-1")

        cache.remember(key, delivery)

        self.assertIs(delivery, cache.get(key))
        self.assertEqual(1, len(cache))
        stats = cache.statistics()
        self.assertEqual(1, stats.entry_count)
        self.assertEqual(1, stats.writes)
        self.assertEqual(1, stats.hits)
        self.assertEqual(0, stats.misses)

    def test_unknown_key_is_a_miss(self):
        cache = CompletedDeliveryCache()

        self.assertIsNone(cache.get(("unknown", Channel.EMAIL)))

        stats = cache.statistics()
        self.assertEqual(0, stats.entry_count)
        self.assertEqual(1, stats.misses)
        self.assertEqual(0, stats.hits)

    def test_expired_entries_are_removed_and_counted_as_misses(self):
        clock = MutableClock()
        cache = CompletedDeliveryCache(
            maximum_entries=10,
            retention_seconds=5,
            clock=clock,
        )
        key = ("expires", Channel.PUSH)
        cache.remember(key, self._delivery("expires"))
        clock.advance(5)

        self.assertIsNone(cache.get(key))
        self.assertEqual(0, len(cache))
        stats = cache.statistics()
        self.assertEqual(1, stats.expirations)
        self.assertEqual(1, stats.misses)
        self.assertEqual(0, stats.hits)

    def test_entry_remains_valid_before_expiration_boundary(self):
        clock = MutableClock()
        cache = CompletedDeliveryCache(
            maximum_entries=10,
            retention_seconds=5,
            clock=clock,
        )
        key = ("before-expiration", Channel.EMAIL)
        delivery = self._delivery("before-expiration", Channel.EMAIL)
        cache.remember(key, delivery)
        clock.advance(4.999)

        self.assertIs(delivery, cache.get(key))
        self.assertEqual(0, cache.statistics().expirations)

    def test_worker_redelivers_only_after_configured_retention(self):
        clock = MutableClock()
        provider = SuccessfulProvider("push")
        cache = CompletedDeliveryCache(
            maximum_entries=10,
            retention_seconds=10,
            clock=clock,
        )
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            max_retries=0,
            sleep=lambda _: None,
            completed_cache=cache,
        )
        notification = self._notification("ttl-notification")

        first = worker.dispatch(notification)
        before_expiry = worker.dispatch(notification)
        clock.advance(10)
        after_expiry = worker.dispatch(notification)

        self.assertEqual(DeliveryStatus.DELIVERED, first.deliveries[0].status)
        self.assertEqual(DeliveryStatus.SKIPPED, before_expiry.deliveries[0].status)
        self.assertEqual(DeliveryStatus.DELIVERED, after_expiry.deliveries[0].status)
        self.assertEqual(
            ["ttl-notification", "ttl-notification"],
            provider.sent,
        )
        self.assertEqual(1, worker.completed_cache_statistics().expirations)
        self.assertEqual(1, worker.completed_cache_statistics().hits)

    def test_worker_evicts_least_recently_used_completed_notification(self):
        provider = SuccessfulProvider("push")
        cache = CompletedDeliveryCache(maximum_entries=2, retention_seconds=100)
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            max_retries=0,
            sleep=lambda _: None,
            completed_cache=cache,
        )
        notification_a = self._notification("cache-a")
        notification_b = self._notification("cache-b")
        notification_c = self._notification("cache-c")

        worker.dispatch(notification_a)
        worker.dispatch(notification_b)
        self.assertEqual(
            DeliveryStatus.SKIPPED,
            worker.dispatch(notification_a).deliveries[0].status,
        )
        worker.dispatch(notification_c)
        replay_a = worker.dispatch(notification_a)
        replay_b = worker.dispatch(notification_b)

        self.assertEqual(DeliveryStatus.SKIPPED, replay_a.deliveries[0].status)
        self.assertEqual(DeliveryStatus.DELIVERED, replay_b.deliveries[0].status)
        self.assertEqual(2, len(cache))
        self.assertEqual(2, cache.statistics().evictions)
        self.assertEqual(
            ["cache-a", "cache-b", "cache-c", "cache-b"],
            provider.sent,
        )

    def test_worker_keeps_one_dedupe_key_per_channel(self):
        push = SuccessfulProvider("push")
        email = SuccessfulProvider("email")
        cache = CompletedDeliveryCache(maximum_entries=10, retention_seconds=100)
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: push, Channel.EMAIL: email},
            max_retries=0,
            sleep=lambda _: None,
            completed_cache=cache,
        )
        notification = self._notification(
            "multi-channel-cache",
            (Channel.PUSH, Channel.EMAIL),
        )

        first = worker.dispatch(notification)
        second = worker.dispatch(notification)

        self.assertEqual(
            (DeliveryStatus.DELIVERED, DeliveryStatus.DELIVERED),
            tuple(item.status for item in first.deliveries),
        )
        self.assertEqual(
            (DeliveryStatus.SKIPPED, DeliveryStatus.SKIPPED),
            tuple(item.status for item in second.deliveries),
        )
        self.assertEqual(2, len(cache))
        self.assertEqual(["multi-channel-cache"], push.sent)
        self.assertEqual(["multi-channel-cache"], email.sent)

    def test_worker_does_not_cache_failed_provider_result(self):
        class IntermittentProvider:
            def __init__(self):
                self.calls = 0

            def send(self, notification):
                self.calls += 1
                return ProviderResponse(self.calls > 1, f"receipt-{self.calls}")

        provider = IntermittentProvider()
        cache = CompletedDeliveryCache(maximum_entries=10, retention_seconds=100)
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            max_retries=0,
            sleep=lambda _: None,
            completed_cache=cache,
        )
        notification = self._notification("retry-after-failure")

        first = worker.dispatch(notification)
        second = worker.dispatch(notification)

        self.assertEqual(DeliveryStatus.FAILED, first.deliveries[0].status)
        self.assertEqual(DeliveryStatus.DELIVERED, second.deliveries[0].status)
        self.assertEqual(1, cache.statistics().writes)
        self.assertEqual(2, provider.calls)

    def test_manual_clear_releases_notification_channel_key(self):
        provider = SuccessfulProvider("push")
        cache = CompletedDeliveryCache(maximum_entries=10, retention_seconds=100)
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            max_retries=0,
            sleep=lambda _: None,
            completed_cache=cache,
        )
        notification = self._notification("manually-cleared")
        worker.dispatch(notification)

        self.assertTrue(worker.clear_completed_delivery(
            notification.notification_id,
            Channel.PUSH,
        ))
        self.assertFalse(worker.clear_completed_delivery(
            notification.notification_id,
            Channel.PUSH,
        ))
        replay = worker.dispatch(notification)

        self.assertEqual(DeliveryStatus.DELIVERED, replay.deliveries[0].status)
        self.assertEqual(2, provider.sent.count("manually-cleared"))

    def test_cache_replacing_existing_key_refreshes_expiration_without_eviction(self):
        clock = MutableClock()
        cache = CompletedDeliveryCache(
            maximum_entries=1,
            retention_seconds=10,
            clock=clock,
        )
        key = ("refresh", Channel.PUSH)
        original = self._delivery("refresh")
        replacement = ChannelDelivery(
            Channel.PUSH,
            DeliveryStatus.DELIVERED,
            (
                DeliveryAttempt(
                    2,
                    DeliveryStatus.DELIVERED,
                    "refreshed-receipt",
                    None,
                    0.25,
                ),
            ),
        )
        cache.remember(key, original)
        clock.advance(8)
        cache.remember(key, replacement)
        clock.advance(8)

        self.assertIs(replacement, cache.get(key))
        self.assertEqual(0, cache.statistics().evictions)
        self.assertEqual(2, cache.statistics().writes)

    def test_discard_returns_false_for_missing_key(self):
        cache = CompletedDeliveryCache()

        self.assertFalse(cache.discard(("absent", Channel.SMS)))
        self.assertEqual(0, cache.statistics().entry_count)

    def test_cache_rejects_invalid_capacity_and_retention(self):
        invalid_configurations = (
            {"maximum_entries": 0},
            {"maximum_entries": -1},
            {"maximum_entries": True},
            {"maximum_entries": 1.5},
            {"retention_seconds": 0},
            {"retention_seconds": -1},
            {"retention_seconds": float("inf")},
            {"retention_seconds": float("nan")},
            {"retention_seconds": True},
            {"retention_seconds": 10**1000},
            {"clock": None},
        )

        for configuration in invalid_configurations:
            with self.subTest(configuration=configuration):
                with self.assertRaises((ValueError, TypeError)):
                    CompletedDeliveryCache(**configuration)

    def test_cache_rejects_invalid_key_shapes(self):
        cache = CompletedDeliveryCache()

        invalid_keys = (
            None,
            "notification-id",
            (),
            ("notification-id",),
            ("notification-id", Channel.PUSH, "extra"),
            (" ", Channel.PUSH),
            ("notification-id", "push"),
        )
        for key in invalid_keys:
            with self.subTest(key=key):
                with self.assertRaises((ValueError, TypeError)):
                    cache.get(key)

    def test_cache_rejects_non_delivered_results_and_wrong_channels(self):
        cache = CompletedDeliveryCache()

        failed = ChannelDelivery(
            Channel.PUSH,
            DeliveryStatus.FAILED,
            (),
        )
        with self.assertRaisesRegex(ValueError, "only delivered"):
            cache.remember(("failed", Channel.PUSH), failed)
        with self.assertRaisesRegex(ValueError, "does not match"):
            cache.remember(
                ("wrong-channel", Channel.EMAIL),
                self._delivery("wrong-channel", Channel.PUSH),
            )
        with self.assertRaisesRegex(TypeError, "ChannelDelivery"):
            cache.remember(("wrong-type", Channel.PUSH), object())

    def test_cache_rejects_non_finite_clock_values(self):
        for invalid_time in (
            float("nan"),
            float("inf"),
            True,
            "100",
            10**1000,
        ):
            with self.subTest(invalid_time=invalid_time):
                cache = CompletedDeliveryCache(clock=lambda: invalid_time)
                with self.assertRaisesRegex(ValueError, "finite number"):
                    cache.remember(
                        ("clock-invalid", Channel.PUSH),
                        self._delivery("clock-invalid"),
                    )

    def test_cache_rejects_expiration_overflow(self):
        cache = CompletedDeliveryCache(
            maximum_entries=2,
            retention_seconds=1e308,
            clock=lambda: 1e308,
        )

        with self.assertRaisesRegex(ValueError, "expiration time"):
            cache.remember(
                ("overflow", Channel.PUSH),
                self._delivery("overflow"),
            )

    def test_statistics_snapshot_is_immutable_and_self_consistent(self):
        cache = CompletedDeliveryCache(
            maximum_entries=7,
            retention_seconds=12.5,
        )
        cache.remember(
            ("stats", Channel.PUSH),
            self._delivery("stats"),
        )

        snapshot = cache.statistics()

        self.assertEqual(1, snapshot.entry_count)
        self.assertEqual(7, snapshot.maximum_entries)
        self.assertEqual(12.5, snapshot.retention_seconds)
        self.assertEqual(
            {
                "entryCount": 1,
                "maximumEntries": 7,
                "retentionSeconds": 12.5,
                "hits": 0,
                "misses": 0,
                "writes": 1,
                "expirations": 0,
                "evictions": 0,
            },
            snapshot.as_dict(),
        )
        with self.assertRaises(AttributeError):
            snapshot.entry_count = 2

    def test_worker_exposes_cache_statistics_for_operations(self):
        provider = SuccessfulProvider("push")
        cache = CompletedDeliveryCache(maximum_entries=3, retention_seconds=20)
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            completed_cache=cache,
            max_retries=0,
            sleep=lambda _: None,
        )
        notification = self._notification("operational-cache-stats")

        worker.dispatch(notification)
        worker.dispatch(notification)
        stats = worker.completed_cache_statistics()

        self.assertEqual(1, stats.entry_count)
        self.assertEqual(1, stats.writes)
        self.assertEqual(1, stats.hits)
        self.assertEqual(0, stats.evictions)

    def test_worker_rejects_unrecognized_cache_implementation(self):
        with self.assertRaisesRegex(TypeError, "CompletedDeliveryCache"):
            NotificationDispatcherWorker(
                {Channel.PUSH: SuccessfulProvider("push")},
                completed_cache={},
            )

    def test_parallel_cache_writes_never_exceed_capacity(self):
        maximum_entries = 128
        request_count = 10_000
        cache = CompletedDeliveryCache(
            maximum_entries=maximum_entries,
            retention_seconds=100,
        )

        def remember(index):
            notification_id = f"parallel-cache-{index}"
            cache.remember(
                (notification_id, Channel.PUSH),
                self._delivery(notification_id),
            )

        with ThreadPoolExecutor(max_workers=16) as executor:
            tuple(executor.map(remember, range(request_count)))

        stats = cache.statistics()

        self.assertEqual(maximum_entries, stats.entry_count)
        self.assertEqual(request_count, stats.writes)
        self.assertEqual(request_count - maximum_entries, stats.evictions)
        self.assertLessEqual(len(cache), maximum_entries)

    def test_parallel_reads_and_writes_keep_counters_exact(self):
        maximum_entries = 512
        request_count = 20_000
        cache = CompletedDeliveryCache(
            maximum_entries=maximum_entries,
            retention_seconds=100,
        )

        def read_and_remember(index):
            notification_id = f"shared-cache-{index % 128}"
            key = (notification_id, Channel.EMAIL)
            cache.get(key)
            cache.remember(key, self._delivery(notification_id, Channel.EMAIL))
            return cache.get(key)

        with ThreadPoolExecutor(max_workers=16) as executor:
            deliveries = tuple(executor.map(read_and_remember, range(request_count)))

        stats = cache.statistics()

        self.assertEqual(request_count, len(deliveries))
        self.assertTrue(all(
            delivery is not None
            and delivery.status is DeliveryStatus.DELIVERED
            for delivery in deliveries
        ))
        self.assertEqual(request_count * 2, stats.hits + stats.misses)
        self.assertEqual(request_count, stats.writes)
        self.assertEqual(0, stats.evictions)
        self.assertEqual(128, stats.entry_count)

    def test_dispatch_cache_stress_retains_only_configured_window(self):
        count = 2_000
        provider = SuccessfulProvider("push")
        cache = CompletedDeliveryCache(maximum_entries=256, retention_seconds=60)
        worker = NotificationDispatcherWorker(
            {Channel.PUSH: provider},
            completed_cache=cache,
            max_retries=0,
            sleep=lambda _: None,
        )

        for index in range(count):
            worker.dispatch(self._notification(f"stress-cache-{index}"))

        stats = worker.completed_cache_statistics()

        self.assertEqual(count, len(provider.sent))
        self.assertEqual(256, stats.entry_count)
        self.assertEqual(256, stats.maximum_entries)
        self.assertEqual(count - 256, stats.evictions)
        self.assertEqual(count, stats.writes)
        self.assertEqual(DeliveryStatus.DELIVERED, worker.dispatch(
            self._notification("stress-cache-0")
        ).deliveries[0].status)
        self.assertEqual(DeliveryStatus.SKIPPED, worker.dispatch(
            self._notification(f"stress-cache-{count - 1}")
        ).deliveries[0].status)


if __name__ == "__main__":
    unittest.main()
