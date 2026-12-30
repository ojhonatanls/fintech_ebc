# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import io
import json
import unittest
from unittest.mock import patch

from consistent_hash_ring import ConsistentHashRing
from tenant_shard_router import Tenant, TenantRouteDecision, TenantShardRouter
from tenant_shard_routing_api import (
    TenantShardRoutingApi,
    TopologyGenerationMismatch,
)


class RoutingPool:
    def acquire(self, address, tenant_id):
        return {"address": address, "tenant_id": tenant_id}

    def healthy(self, connection):
        return True

    def release(self, connection):
        return None


class TenantShardRoutingApiTest(unittest.TestCase):
    def test_health_endpoint_reports_ready_without_exposing_topology(self):
        api = self.api()

        status, payload = self.request(api, "GET", "/health", b"")

        self.assertEqual("200 OK", status)
        self.assertEqual({"status": "UP"}, payload)

    def test_health_endpoint_rejects_non_get_methods(self):
        api = self.api()

        status, payload = self.request(api, "POST", "/health", b"{}")

        self.assertEqual("405 Method Not Allowed", status)
        self.assertEqual("method_not_allowed", payload["error"])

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

    def test_accepts_case_insensitive_json_content_type_and_optional_parameters(self):
        api = self.api()
        body = b'{"tenantId":"tenant-842"}'

        status, payload = self.request(
            api,
            "POST",
            "/v1/tenant-routes",
            body,
            content_type="Application/JSON; charset=UTF-8",
        )

        self.assertEqual("200 OK", status)
        self.assertEqual("tenant-842", payload["tenantId"])

    def test_rejects_content_length_with_signs_spaces_or_non_decimal_characters(self):
        api = self.api()
        body = b'{"tenantId":"tenant-842"}'
        for content_length in ("+25", "-25", " 25", "2_5", "2.5", ""):
            with self.subTest(content_length=content_length):
                status, payload = self.request(
                    api,
                    "POST",
                    "/v1/tenant-routes",
                    body,
                    content_length=content_length,
                )

                self.assertEqual("400 Bad Request", status)
                self.assertEqual("invalid_content_length", payload["error"])

    def test_rejects_duplicate_json_object_keys(self):
        api = self.api()

        status, payload = self.request(
            api,
            "POST",
            "/v1/tenant-routes",
            b'{"tenantId":"tenant-842","tenantId":"missing"}',
        )

        self.assertEqual("400 Bad Request", status)
        self.assertEqual("invalid_route_request", payload["error"])

    def test_accepts_body_at_exact_size_limit(self):
        api = self.api()
        body = b'{"tenantId":"tenant-842"}'
        body += b" " * (4096 - len(body))

        status, payload = self.request(
            api,
            "POST",
            "/v1/tenant-routes",
            body,
        )

        self.assertEqual("200 OK", status)
        self.assertEqual("tenant-842", payload["tenantId"])

    def test_batch_resolve_returns_ordered_decisions_with_one_generation(self):
        api = self.batch_api()
        tenant_ids = ["tenant-1", "tenant-2", "tenant-3"]

        response = api.resolve_many({"tenantIds": tenant_ids})
        individual = [
            api.resolve({"tenantId": tenant_id})
            for tenant_id in tenant_ids
        ]

        self.assertEqual("1.0", response["schemaVersion"])
        self.assertEqual(3, response["decisionCount"])
        self.assertEqual(tenant_ids, [
            decision["tenantId"] for decision in response["decisions"]
        ])
        self.assertEqual(
            individual,
            response["decisions"],
        )
        self.assertEqual(4, response["topologyGeneration"])
        self.assertEqual(
            {4},
            {
                decision["topologyGeneration"]
                for decision in response["decisions"]
            },
        )
        self.assertEqual(64, len(response["decisionDigest"]))

    def test_batch_digest_changes_when_decision_order_changes(self):
        api = self.batch_api()
        first = api.resolve_many({
            "tenantIds": ["tenant-1", "tenant-2"],
        })
        reversed_order = api.resolve_many({
            "tenantIds": ["tenant-2", "tenant-1"],
        })

        self.assertNotEqual(first["decisionDigest"], reversed_order["decisionDigest"])
        self.assertEqual(
            ["tenant-1", "tenant-2"],
            [decision["tenantId"] for decision in first["decisions"]],
        )
        self.assertEqual(
            ["tenant-2", "tenant-1"],
            [decision["tenantId"] for decision in reversed_order["decisions"]],
        )

    def test_batch_resolve_rejects_invalid_shapes_duplicates_and_oversized_batches(self):
        api = self.batch_api()
        invalid_payloads = (
            {},
            {"tenantId": "tenant-1"},
            {"tenantIds": None},
            {"tenantIds": ()},
            {"tenantIds": []},
            {"tenantIds": ["tenant-1", "tenant-1"]},
            {"tenantIds": [" tenant-1"]},
            {"tenantIds": ["x" * 129]},
            {"tenantIds": [1]},
            {"tenantIds": [f"tenant-{index}" for index in range(33)]},
            {
                "tenantIds": ["tenant-1"],
                "topologyGeneration": 4,
            },
        )

        for payload in invalid_payloads:
            with self.subTest(payload=payload):
                with self.assertRaises(ValueError):
                    api.resolve_many(payload)

    def test_batch_resolve_accepts_maximum_supported_tenant_count(self):
        api = self.batch_api()
        tenant_ids = [f"tenant-{index}" for index in range(32)]

        response = api.resolve_many({"tenantIds": tenant_ids})

        self.assertEqual(32, response["decisionCount"])
        self.assertEqual(32, len(response["decisions"]))
        self.assertEqual(64, len(response["decisionDigest"]))

    def test_batch_resolution_is_all_or_nothing_for_unknown_tenant(self):
        api = self.api()

        with self.assertRaisesRegex(LookupError, "was not found"):
            api.resolve_many({
                "tenantIds": ["tenant-842", "missing-tenant"],
            })

    def test_batch_rejects_mixed_generations_and_mismatched_tenant_responses(self):
        api = self.batch_api()
        with patch.object(
            api._router,
            "preview_routes",
            return_value=(
                TenantRouteDecision("tenant-1", "shard-a", 4),
                TenantRouteDecision("tenant-2", "shard-b", 5),
            ),
        ):
            with self.assertRaisesRegex(ValueError, "one topology generation"):
                api.resolve_many({"tenantIds": ["tenant-1", "tenant-2"]})

        with patch.object(
            api._router,
            "preview_routes",
            return_value=(TenantRouteDecision("other-tenant", "shard-a", 4),),
        ):
            with self.assertRaisesRegex(ValueError, "does not match"):
                api.resolve_many({"tenantIds": ["tenant-1"]})

    def test_single_resolution_rejects_mismatched_router_result(self):
        api = self.batch_api()
        with patch.object(
            api._router,
            "preview_route",
            return_value=TenantRouteDecision("other-tenant", "shard-0", 4),
        ):
            with self.assertRaisesRegex(ValueError, "does not match"):
                api.resolve({"tenantId": "tenant-1"})

    def test_wsgi_batch_route_returns_bounded_safe_route_metadata(self):
        api = self.batch_api()
        body = json.dumps({
            "tenantIds": ["tenant-1", "tenant-2"],
        }).encode("utf-8")

        status, payload = self.request(
            api,
            "POST",
            "/v1/tenant-routes/batch",
            body,
        )

        self.assertEqual("200 OK", status)
        self.assertEqual(2, payload["decisionCount"])
        self.assertEqual(64, len(payload["decisionDigest"]))
        self.assertNotIn("address", payload)
        self.assertNotIn("connection", payload)

    def test_wsgi_batch_route_rejects_duplicate_keys_and_invalid_media_types(self):
        api = self.batch_api()
        status, payload = self.request(
            api,
            "POST",
            "/v1/tenant-routes/batch",
            b'{"tenantIds":["tenant-1"],"tenantIds":["tenant-2"]}',
        )
        self.assertEqual("400 Bad Request", status)
        self.assertEqual("invalid_route_request", payload["error"])

        status, payload = self.request(
            api,
            "POST",
            "/v1/tenant-routes/batch",
            b'{"tenantIds":["tenant-1"]}',
            content_type="text/plain",
        )
        self.assertEqual("415 Unsupported Media Type", status)
        self.assertEqual("application_json_required", payload["error"])

    def test_wsgi_batch_route_maps_unknown_tenant_to_not_found(self):
        api = self.api()
        body = json.dumps({
            "tenantIds": ["tenant-842", "missing-tenant"],
        }).encode("utf-8")

        status, payload = self.request(
            api,
            "POST",
            "/v1/tenant-routes/batch",
            body,
        )

        self.assertEqual("404 Not Found", status)
        self.assertEqual("tenant_not_found", payload["error"])

    def test_v2_route_accepts_current_generation_and_preserves_v1_contract(self):
        api = self.batch_api()

        legacy = api.resolve({"tenantId": "tenant-1"})
        guarded = api.resolve_at_generation({
            "tenantId": "tenant-1",
            "expectedTopologyGeneration": 4,
        })

        self.assertEqual("1.0", legacy["schemaVersion"])
        self.assertEqual("2.0", guarded["schemaVersion"])
        self.assertEqual(legacy["shardId"], guarded["shardId"])
        self.assertEqual(64, len(guarded["decisionDigest"]))

    def test_v2_route_rejects_stale_generation_without_disclosing_route(self):
        api = self.batch_api()
        body = json.dumps({
            "tenantId": "tenant-1",
            "expectedTopologyGeneration": 3,
        }).encode("utf-8")

        status, payload = self.request(
            api,
            "POST",
            "/v2/tenant-routes",
            body,
        )

        self.assertEqual("409 Conflict", status)
        self.assertEqual("topology_generation_changed", payload["error"])
        self.assertEqual(3, payload["expectedTopologyGeneration"])
        self.assertEqual(4, payload["actualTopologyGeneration"])
        self.assertNotIn("shardId", payload)
        self.assertNotIn("address", payload)

    def test_v2_batch_is_generation_guarded_and_keeps_decision_order(self):
        api = self.batch_api()

        response = api.resolve_many_at_generation({
            "tenantIds": ["tenant-3", "tenant-1"],
            "expectedTopologyGeneration": 4,
        })

        self.assertEqual("2.0", response["schemaVersion"])
        self.assertEqual(
            ["tenant-3", "tenant-1"],
            [decision["tenantId"] for decision in response["decisions"]],
        )
        self.assertTrue(all(
            decision["schemaVersion"] == "2.0"
            for decision in response["decisions"]
        ))
        with self.assertRaises(TopologyGenerationMismatch):
            api.resolve_many_at_generation({
                "tenantIds": ["tenant-3", "tenant-1"],
                "expectedTopologyGeneration": 3,
            })

    def test_v2_rejects_invalid_generation_values_and_extra_contract_fields(self):
        api = self.batch_api()
        for generation in (True, -1, 1.5, None):
            with self.subTest(generation=generation):
                with self.assertRaisesRegex(ValueError, "nonnegative integer"):
                    api.resolve_at_generation({
                        "tenantId": "tenant-1",
                        "expectedTopologyGeneration": generation,
                    })
        with self.assertRaisesRegex(ValueError, "only tenantId"):
            api.resolve({"tenantId": "tenant-1", "expectedTopologyGeneration": 4})
        with self.assertRaisesRegex(ValueError, "tenantIds and expectedTopologyGeneration"):
            api.resolve_many_at_generation({
                "tenantIds": ["tenant-1"],
                "expectedTopologyGeneration": 4,
                "shardId": "forged",
            })

    def test_wsgi_route_accepts_canonical_decimal_length_with_leading_zeroes(self):
        api = self.api()
        body = b'{"tenantId":"tenant-842"}'

        status, payload = self.request(
            api,
            "POST",
            "/v1/tenant-routes",
            body,
            content_length=("0" * 24) + str(len(body)),
        )

        self.assertEqual("200 OK", status)
        self.assertEqual("tenant-842", payload["tenantId"])

    def test_wsgi_returns_not_found_for_unregistered_path(self):
        api = self.api()

        status, payload = self.request(
            api,
            "POST",
            "/v1/tenant-routes/unknown",
            b'{"tenantId":"tenant-842"}',
        )

        self.assertEqual("404 Not Found", status)
        self.assertEqual("route_not_found", payload["error"])

    def test_batch_resolution_processes_ten_thousand_tenants_in_bounded_groups(self):
        api = self.batch_api()
        counts = {}
        tenant_total = 10_000
        batch_size = 32

        for start in range(0, tenant_total, batch_size):
            tenant_ids = [
                f"tenant-{index}"
                for index in range(start, min(start + batch_size, tenant_total))
            ]
            response = api.resolve_many({"tenantIds": tenant_ids})
            self.assertEqual(len(tenant_ids), response["decisionCount"])
            self.assertEqual(4, response["topologyGeneration"])
            for decision in response["decisions"]:
                shard = decision["shardId"]
                counts[shard] = counts.get(shard, 0) + 1

        self.assertEqual(tenant_total, sum(counts.values()))
        self.assertEqual(4, len(counts))

    def test_maps_missing_and_zero_length_bodies_to_bad_request(self):
        api = self.api()
        for body, content_length, error in (
            (b"", "0", "request_body_required"),
            (b'{"tenantId":"tenant-842"}', "0", "request_body_required"),
        ):
            with self.subTest(content_length=content_length, body=body):
                status, payload = self.request(
                    api,
                    "POST",
                    "/v1/tenant-routes",
                    body,
                    content_length=content_length,
                )

                self.assertEqual("400 Bad Request", status)
                self.assertEqual(error, payload["error"])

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

    def batch_api(self):
        ring = ConsistentHashRing(replicas=32)
        for index in range(4):
            ring.add_node(
                f"shard-{index}",
                f"db-{index}.internal:5432",
                index + 1,
            )
        router = TenantShardRouter(
            ring,
            RoutingPool(),
            lambda tenant_id: Tenant(
                tenant_id,
                f"ledger-{tenant_id}",
                "shard-2" if tenant_id.endswith("-2") else None,
            ),
        )
        return TenantShardRoutingApi(router)

    def request(
        self,
        api,
        method,
        path,
        body,
        content_type="application/json",
        content_length=None,
    ):
        response = {}
        environ = {
            "REQUEST_METHOD": method,
            "PATH_INFO": path,
            "CONTENT_TYPE": content_type,
            "CONTENT_LENGTH": (
                str(len(body))
                if content_length is None
                else content_length
            ),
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
