import unittest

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

    def send(self, notification):
        self.sent.append(notification.notification_id)
        return ProviderResponse(True, f"{self.channel_name}-receipt-001")


class NotificationDispatcherTest(unittest.TestCase):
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


if __name__ == "__main__":
    unittest.main()
