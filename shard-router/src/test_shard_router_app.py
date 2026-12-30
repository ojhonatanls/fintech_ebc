# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import io
import json
import unittest

from shard_router_app import build_application


class ShardRouterApplicationTest(unittest.TestCase):
    def test_runtime_configuration_exposes_gateway_compatible_route_decisions(self):
        application = build_application({
            "EBC_SHARD_NODES": (
                "ledger-a=postgres-a:5432,ledger-b=postgres-b:5432"
            ),
            "EBC_SHARD_REPLICAS": "32",
        })
        body = b'{"tenantId":"tenant-842"}'
        response = {}
        environ = {
            "REQUEST_METHOD": "POST",
            "PATH_INFO": "/v1/tenant-routes",
            "CONTENT_TYPE": "application/json",
            "CONTENT_LENGTH": str(len(body)),
            "wsgi.input": io.BytesIO(body),
        }

        encoded = application(
            environ,
            lambda status, headers: response.update({
                "status": status,
                "headers": dict(headers),
            }),
        )[0]
        decision = json.loads(encoded)

        self.assertEqual("200 OK", response["status"])
        self.assertEqual("no-store", response["headers"]["Cache-Control"])
        self.assertEqual("tenant-842", decision["tenantId"])
        self.assertIn(decision["shardId"], {"ledger-a", "ledger-b"})
        self.assertEqual(2, decision["topologyGeneration"])
        self.assertEqual(64, len(decision["decisionDigest"]))
        self.assertNotIn("address", decision)

    def test_runtime_configuration_rejects_invalid_node_lists(self):
        invalid_values = (
            "",
            "ledger-a",
            "bad node=postgres:5432",
            "ledger-a=,ledger-b=postgres:5432",
            "ledger-a=postgres:5432,ledger-a=other:5432",
        )

        for node_list in invalid_values:
            with self.subTest(node_list=node_list):
                with self.assertRaises(ValueError):
                    build_application({
                        "EBC_SHARD_NODES": node_list,
                        "EBC_SHARD_REPLICAS": "16",
                    })

    def test_runtime_configuration_rejects_nonpositive_or_nondecimal_values(self):
        for replicas in ("0", "-1", "1.5", " 16", "true"):
            with self.subTest(replicas=replicas):
                with self.assertRaisesRegex(ValueError, "EBC_SHARD_REPLICAS"):
                    build_application({
                        "EBC_SHARD_NODES": "ledger-a=postgres:5432",
                        "EBC_SHARD_REPLICAS": replicas,
                    })


if __name__ == "__main__":
    unittest.main()
