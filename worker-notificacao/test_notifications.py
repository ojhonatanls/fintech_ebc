import unittest
import hashlib
import json

from notification_dispatcher_worker import (
    Channel,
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
    def _pix_med_event(self, refund_id="MED-2001"):
        payload = {
            "event": "PIX_MED_REFUND_STATUS",
            "transactionId": "E2E-2001",
            "refundId": refund_id,
            "amount": "12.50",
            "status": "ACCEPTED",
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
            "payload": payload,
        }
        values = (
            event["schemaVersion"],
            event["eventType"],
            event["notificationId"],
            event["recipientId"],
            ",".join(event["channels"]),
            event["priority"],
            payload["event"],
            payload["transactionId"],
            payload["refundId"],
            payload["amount"],
            payload["status"],
            payload["reason"],
            payload["protocol"],
            payload["processedAt"],
        )
        canonical = "".join(
            f"{len(value.encode('utf-8'))}:{value}\n"
            for value in values
        )
        event["sourceDigest"] = hashlib.sha256(
            canonical.encode("utf-8")
        ).hexdigest()
        return event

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
            values = (
                event["schemaVersion"],
                event["eventType"],
                event["notificationId"],
                event["recipientId"],
                ",".join(event["channels"]),
                event["priority"],
                event["payload"]["event"],
                event["payload"]["transactionId"],
                event["payload"]["refundId"],
                event["payload"]["amount"],
                event["payload"]["status"],
                event["payload"]["reason"],
                event["payload"]["protocol"],
                event["payload"]["processedAt"],
            )
            canonical = "".join(
                f"{len(value.encode('utf-8'))}:{value}\n"
                for value in values
            )
            event["sourceDigest"] = hashlib.sha256(
                canonical.encode("utf-8")
            ).hexdigest()
            result = worker.dispatch_pix_med_refund_event(event)
            self.assertTrue(result.successful)

        for provider in providers.values():
            self.assertEqual(1000, len(provider.sent))
            self.assertEqual(1000, len(set(provider.sent)))


if __name__ == "__main__":
    unittest.main()
