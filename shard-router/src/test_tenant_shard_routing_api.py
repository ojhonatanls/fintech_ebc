import io
import json
import unittest

from consistent_hash_ring import ConsistentHashRing
from tenant_shard_router import Tenant, TenantShardRouter
from tenant_shard_routing_api import TenantShardRoutingApi


class RoutingPool:
    def acquire(self, address, tenant_id):
        return {"address": address, "tenant_id": tenant_id}

    def healthy(self, connection):
        return True

    def release(self, connection):
        return None


class TenantShardRoutingApiTest(unittest.TestCase):
    def test_decision_digest_matches_java_gateway_contract(self):
        ring = ConsistentHashRing(replicas=16)
        for index in range(7):
            ring.add_node(
                f"shard-{chr(ord('a') + index)}",
                f"db-{index}.internal:5432",
            )
        router = TenantShardRouter(
            ring,
            RoutingPool(),
            lambda tenant_id: Tenant(
                tenant_id,
                f"ledger-{tenant_id}",
                "shard-b",
            ),
        )

        decision = TenantShardRoutingApi(router).resolve({
            "tenantId": "tenant-842",
        })

        self.assertEqual("shard-b", decision["shardId"])
        self.assertEqual(7, decision["topologyGeneration"])
        self.assertEqual(
            "b2c969b64ae544364bc1abd329a3d1d75611b5c214843be4654749c50e62b735",
            decision["decisionDigest"],
        )

    def test_wsgi_route_returns_safe_shard_metadata(self):
        api = self.api()
        body = b'{"tenantId":"tenant-842"}'
        environ = {
            "REQUEST_METHOD": "POST",
            "PATH_INFO": "/v1/tenant-routes",
            "CONTENT_TYPE": "application/json",
            "CONTENT_LENGTH": str(len(body)),
            "wsgi.input": io.BytesIO(body),
        }
        response = {}

        result = api(
            environ,
            lambda status, headers: response.update({
                "status": status,
                "headers": dict(headers),
            }),
        )

        payload = json.loads(result[0])
        self.assertEqual("200 OK", response["status"])
        self.assertEqual("no-store", response["headers"]["Cache-Control"])
        self.assertEqual("tenant-842", payload["tenantId"])
        self.assertEqual("shard-b", payload["shardId"])
        self.assertNotIn("address", payload)
        self.assertNotIn("connection", payload)

    def test_rejects_bad_method_body_unknown_tenant_and_large_payload(self):
        api = self.api()

        status, _ = self.request(
            api,
            "GET",
            "/v1/tenant-routes",
            b"",
        )
        self.assertEqual("405 Method Not Allowed", status)

        status, _ = self.request(
            api,
            "POST",
            "/v1/tenant-routes",
            b'{"tenantId":"tenant-842","shardId":"forged"}',
        )
        self.assertEqual("400 Bad Request", status)

        status, _ = self.request(
            api,
            "POST",
            "/v1/tenant-routes",
            b'{"tenantId":"missing"}',
        )
        self.assertEqual("404 Not Found", status)

        status, _ = self.request(
            api,
            "POST",
            "/v1/tenant-routes",
            b"x" * 4097,
        )
        self.assertEqual("413 Payload Too Large", status)

    def test_routes_ten_thousand_tenants_with_stable_generation(self):
        ring = ConsistentHashRing(replicas=128)
        for index in range(4):
            ring.add_node(
                f"shard-{index}",
                f"db-{index}.internal:5432",
                index + 1,
            )
        router = TenantShardRouter(
            ring,
            RoutingPool(),
            lambda tenant_id: Tenant(tenant_id, f"ledger-{tenant_id}"),
        )
        api = TenantShardRoutingApi(router)
        counts = {}

        for index in range(10_000):
            decision = api.resolve({"tenantId": f"tenant-{index}"})
            counts[decision["shardId"]] = (
                counts.get(decision["shardId"], 0) + 1
            )
            self.assertEqual(4, decision["topologyGeneration"])
            self.assertEqual(64, len(decision["decisionDigest"]))

        self.assertEqual(4, len(counts))
        self.assertEqual(10_000, sum(counts.values()))

    def test_rejects_unexpected_and_noncanonical_tenant_identifiers(self):
        api = self.api()
        for payload in (
            {},
            {"tenantId": " tenant-842 "},
            {"tenantId": "x" * 129},
            {"tenantId": "tenant-842", "preferredShard": "shard-b"},
        ):
            with self.subTest(payload=payload):
                with self.assertRaises(ValueError):
                    api.resolve(payload)

    def api(self):
        ring = ConsistentHashRing(replicas=16)
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432")
        tenants = {
            "tenant-842": Tenant(
                "tenant-842",
                "ledger-842",
                "shard-b",
            ),
        }
        router = TenantShardRouter(ring, RoutingPool(), tenants.get)
        return TenantShardRoutingApi(router)

    def request(self, api, method, path, body):
        response = {}
        environ = {
            "REQUEST_METHOD": method,
            "PATH_INFO": path,
            "CONTENT_TYPE": "application/json",
            "CONTENT_LENGTH": str(len(body)),
            "wsgi.input": io.BytesIO(body),
        }
        result = api(
            environ,
            lambda status, headers: response.update({
                "status": status,
                "headers": dict(headers),
            }),
        )
        return response["status"], json.loads(result[0])


if __name__ == "__main__":
    unittest.main()
