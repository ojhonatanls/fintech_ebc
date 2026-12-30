# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import unittest
from concurrent.futures import ThreadPoolExecutor
import json
from unittest.mock import patch

from consistent_hash_ring import (
    ConsistentHashRing,
    KeyMovement,
    NodeConfig,
)
from tenant_shard_router import Tenant, TenantShardRouter


class FakeConnectionPool:
    def __init__(self):
        self.unavailable = set()
        self.released = []

    def acquire(self, address, tenant_id):
        if address in self.unavailable:
            raise ConnectionError("shard unavailable")
        return {"address": address, "tenant_id": tenant_id}

    def healthy(self, connection):
        return connection["address"] not in self.unavailable

    def release(self, connection):
        self.released.append(connection)


class ConsistentHashRingTest(unittest.TestCase):
    def test_routes_keys_and_returns_distinct_replica_nodes(self):
        ring = ConsistentHashRing(replicas=32)
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432")
        ring.add_node("shard-c", "db-c.internal:5432")

        owner = ring.locate("tenant-842")
        replicas = ring.locate_replicas("tenant-842", 3)

        self.assertIn(owner.node_id, {"shard-a", "shard-b", "shard-c"})
        self.assertEqual(3, len({node.node_id for node in replicas}))
        self.assertEqual(owner, replicas[0])

    def test_batch_preferred_routes_share_one_topology_generation(self):
        ring = ConsistentHashRing(replicas=32)
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432")
        ring.add_node("shard-c", "db-c.internal:5432")
        routes = (
            ("ledger-a", "shard-b"),
            ("ledger-b", None),
            ("ledger-c", "missing-shard"),
        )

        results = ring.locate_preferred_many(routes)

        self.assertEqual(3, len(results))
        self.assertEqual(1, len({generation for _, generation in results}))
        self.assertEqual("shard-b", results[0][0].node_id)
        self.assertEqual(ring.locate("ledger-b"), results[1][0])
        self.assertEqual(ring.locate("ledger-c"), results[2][0])
        self.assertTrue(all(generation == ring.generation() for _, generation in results))

    def test_batch_preferred_routes_validate_pairs_and_required_values(self):
        ring = ConsistentHashRing(replicas=16)
        ring.add_node("shard-a", "db-a.internal:5432")

        with self.assertRaisesRegex(ValueError, "routes are required"):
            ring.locate_preferred_many(None)
        with self.assertRaisesRegex(TypeError, "must contain a key"):
            ring.locate_preferred_many((("ledger-a",),))
        with self.assertRaisesRegex(ValueError, "routes\\[1\\].key"):
            ring.locate_preferred_many((("", None),))
        with self.assertRaisesRegex(ValueError, "preferred_node_id"):
            ring.locate_preferred_many((("ledger-a", " "),))

    def test_batch_locations_remain_generation_consistent_during_reconfiguration(self):
        ring = ConsistentHashRing(replicas=32)
        ring.reconfigure((
            NodeConfig("shard-a", "db-a.internal:5432"),
            NodeConfig("shard-b", "db-b.internal:5432"),
        ))
        routes = tuple(
            (f"ledger-{index}", "shard-b" if index % 4 == 0 else None)
            for index in range(500)
        )

        with ThreadPoolExecutor(max_workers=8) as executor:
            futures = [
                executor.submit(ring.locate_preferred_many, routes)
                for _ in range(16)
            ]
            ring.reconfigure((
                NodeConfig("shard-a", "db-a.internal:5432"),
                NodeConfig("shard-b", "db-b.internal:5432"),
                NodeConfig("shard-c", "db-c.internal:5432"),
            ))
            results = [future.result() for future in futures]

        for batch in results:
            self.assertEqual(500, len(batch))
            self.assertEqual(1, len({generation for _, generation in batch}))
            self.assertTrue(all(
                node.node_id in {"shard-a", "shard-b", "shard-c"}
                for node, _ in batch
            ))


class TenantShardRouterTest(unittest.TestCase):
    def test_preview_routes_do_not_require_a_connection_pool(self):
        ring = ConsistentHashRing(replicas=16)
        ring.add_node("shard-a", "db-a.internal:5432")
        router = TenantShardRouter(
            ring,
            None,
            lambda tenant_id: Tenant(tenant_id, tenant_id),
        )

        decision = router.preview_route("tenant-842")

        self.assertEqual("tenant-842", decision.tenant_id)
        self.assertEqual("shard-a", decision.shard_id)
        with self.assertRaisesRegex(RuntimeError, "pool is unavailable"):
            router.route("tenant-842")

    def test_resolves_tenant_acquires_connection_and_rebalances(self):
        ring = ConsistentHashRing(replicas=32)
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432")
        pool = FakeConnectionPool()
        tenants = {
            "tenant-842": Tenant("tenant-842", "customer-ledger-842", "shard-b")
        }
        router = TenantShardRouter(ring, pool, tenants.get)

        target = router.route("tenant-842")
        moves = router.rebalance([tenants["tenant-842"]])
        router.release(target)

        self.assertEqual("shard-b", target.node_id)
        self.assertFalse(target.failover)
        self.assertEqual("tenant-842", target.connection["tenant_id"])
        self.assertEqual((), moves)
        self.assertEqual("shard-b", router.assignments()["tenant-842"])
        self.assertEqual([target.connection], pool.released)

    def test_preview_routes_preserve_order_and_capture_one_generation(self):
        ring = ConsistentHashRing(replicas=16)
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432")
        tenants = {
            "tenant-a": Tenant("tenant-a", "ledger-a", "shard-b"),
            "tenant-b": Tenant("tenant-b", "ledger-b"),
            "tenant-c": Tenant("tenant-c", "ledger-c", "missing-shard"),
        }
        router = TenantShardRouter(ring, FakeConnectionPool(), tenants.get)

        decisions = router.preview_routes(("tenant-c", "tenant-a", "tenant-b"))

        self.assertEqual(
            ["tenant-c", "tenant-a", "tenant-b"],
            [decision.tenant_id for decision in decisions],
        )
        self.assertEqual("shard-b", decisions[1].shard_id)
        self.assertEqual(
            {ring.generation()},
            {decision.topology_generation for decision in decisions},
        )
        self.assertEqual({}, router.assignments())

    def test_preview_routes_reject_duplicate_and_unknown_tenant_ids(self):
        ring = ConsistentHashRing(replicas=16)
        ring.add_node("shard-a", "db-a.internal:5432")
        resolved = []
        router = TenantShardRouter(
            ring,
            FakeConnectionPool(),
            lambda tenant_id: resolved.append(tenant_id) or (
                Tenant(tenant_id, f"ledger-{tenant_id}")
                if tenant_id == "tenant-a"
                else None
            ),
        )

        with self.assertRaisesRegex(ValueError, "unique in a route batch"):
            router.preview_routes(("tenant-a", "tenant-a"))
        self.assertEqual([], resolved)
        with self.assertRaisesRegex(LookupError, "was not found"):
            router.preview_routes(("tenant-a", "missing"))

    def test_release_failure_does_not_release_unhealthy_connection_twice(self):
        class ReleaseFailurePool(FakeConnectionPool):
            def __init__(self):
                super().__init__()
                self.release_calls = 0

            def healthy(self, connection):
                return False

            def release(self, connection):
                self.release_calls += 1
                raise RuntimeError("pool release failed")

        ring = ConsistentHashRing(replicas=16)
        ring.add_node("shard-a", "db-a.internal:5432")
        pool = ReleaseFailurePool()
        tenant = Tenant("tenant-release", "ledger-release", "shard-a")
        router = TenantShardRouter(ring, pool, lambda tenant_id: tenant)

        with self.assertRaisesRegex(RuntimeError, "pool release failed"):
            router.route("tenant-release")

        self.assertEqual(1, pool.release_calls)


class WeightedTopologyTest(unittest.TestCase):
    def ring(self):
        return ConsistentHashRing(replicas=16, max_weight=8)

    def configs(self):
        return (
            NodeConfig("shard-a", "db-a.internal:5432", 1),
            NodeConfig("shard-b", "db-b.internal:5432", 2),
        )

    def test_weight_changes_virtual_node_count_and_snapshot_metadata(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432", 3)

        snapshot = ring.snapshot()
        counts = {
            node_id: sum(node.node_id == node_id for node in snapshot)
            for node_id in ring.members()
        }

        self.assertEqual({"shard-a": 16, "shard-b": 48}, counts)
        self.assertEqual({"shard-a": 1, "shard-b": 3}, ring.weights())
        self.assertTrue(all(node.weight in {1, 3} for node in snapshot))

    def test_topology_export_round_trip_preserves_ownership_and_generation(self):
        ring = self.ring()
        ring.reconfigure(self.configs())
        keys = [f"tenant-{index}" for index in range(500)]
        before = {key: ring.locate(key) for key in keys}

        restored = ConsistentHashRing.from_topology_json(ring.export_topology())

        self.assertEqual(ring.members(), restored.members())
        self.assertEqual(ring.weights(), restored.weights())
        self.assertEqual(ring.generation(), restored.generation())
        self.assertEqual(before, {key: restored.locate(key) for key in keys})
        self.assertEqual(ring.snapshot(), restored.snapshot())

    def test_exported_topology_is_canonical_json(self):
        ring = self.ring()
        ring.add_node("shard-z", "db-z.internal:5432", 2)
        ring.add_node("shard-a", "db-a.internal:5432")

        encoded = ring.export_topology()
        payload = json.loads(encoded)

        self.assertEqual(encoded, ring.export_topology())
        self.assertEqual("1.0", payload["schemaVersion"])
        self.assertEqual(["shard-a", "shard-z"], [
            node["nodeId"] for node in payload["nodes"]
        ])
        self.assertEqual(2, payload["generation"])

    def test_reconfigure_returns_exact_key_movements(self):
        ring = self.ring()
        ring.reconfigure(self.configs())
        keys = [f"tenant-{index}" for index in range(2000)]
        previous = {key: ring.locate(key).node_id for key in keys}
        generation = ring.generation()
        next_configs = self.configs() + (
            NodeConfig("shard-c", "db-c.internal:5432", 1),
        )

        update = ring.reconfigure(next_configs, keys)
        actual = {
            key: ring.locate(key).node_id
            for key in keys
        }
        expected = tuple(
            KeyMovement(key, previous[key], actual[key])
            for key in keys
            if previous[key] != actual[key]
        )

        self.assertEqual(("shard-c",), update.added_nodes)
        self.assertEqual((), update.removed_nodes)
        self.assertEqual((), update.updated_nodes)
        self.assertEqual(generation + 1, update.generation)
        self.assertTrue(update.changed)
        self.assertEqual(expected, update.moved_keys)
        self.assertGreater(update.moved_key_count, 0)
        self.assertEqual(update.moved_key_count, update.as_dict()["movedKeyCount"])

    def test_adding_node_moves_only_a_bounded_fraction_of_keys(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432")
        keys = [f"account-{index}" for index in range(5000)]
        previous = {key: ring.locate(key).node_id for key in keys}

        ring.add_node("shard-c", "db-c.internal:5432")
        moved = sum(
            previous[key] != ring.locate(key).node_id
            for key in keys
        )

        self.assertGreater(moved, 0)
        self.assertLess(moved, len(keys) // 2)

    def test_reconfigure_same_topology_does_not_increment_generation(self):
        ring = self.ring()
        configs = self.configs()
        ring.reconfigure(configs)
        generation = ring.generation()

        update = ring.reconfigure(tuple(reversed(configs)), ["tenant-1"])

        self.assertFalse(update.changed)
        self.assertEqual(generation, update.previous_generation)
        self.assertEqual(generation, update.generation)
        self.assertEqual((), update.moved_keys)

    def test_reconfigure_reports_address_and_weight_updates(self):
        ring = self.ring()
        ring.reconfigure(self.configs())
        generation = ring.generation()
        keys = [f"account-{index}" for index in range(100)]

        update = ring.reconfigure((
            NodeConfig("shard-a", "db-a-new.internal:5432", 1),
            NodeConfig("shard-b", "db-b.internal:5432", 3),
        ), keys)

        self.assertEqual((), update.added_nodes)
        self.assertEqual((), update.removed_nodes)
        self.assertEqual(("shard-a", "shard-b"), update.updated_nodes)
        self.assertEqual(generation + 1, ring.generation())
        self.assertEqual("db-a-new.internal:5432", ring.members()["shard-a"])
        self.assertEqual(3, ring.weights()["shard-b"])
        self.assertEqual(64, len(ring.snapshot()))

    def test_invalid_reconfigure_leaves_live_topology_unchanged(self):
        ring = self.ring()
        ring.reconfigure(self.configs())
        before_members = ring.members()
        before_weights = ring.weights()
        before_snapshot = ring.snapshot()
        before_generation = ring.generation()

        with self.assertRaisesRegex(ValueError, "duplicate node_id"):
            ring.reconfigure((
                NodeConfig("shard-a", "db-a.internal:5432"),
                NodeConfig("shard-a", "db-other.internal:5432"),
            ))

        self.assertEqual(before_members, ring.members())
        self.assertEqual(before_weights, ring.weights())
        self.assertEqual(before_snapshot, ring.snapshot())
        self.assertEqual(before_generation, ring.generation())

    def test_reconfigure_to_empty_topology_reports_removed_owners(self):
        ring = self.ring()
        ring.reconfigure(self.configs())
        keys = ["tenant-a", "tenant-b", "tenant-c"]
        previous = {key: ring.locate(key).node_id for key in keys}

        update = ring.reconfigure([], keys)

        self.assertEqual(("shard-a", "shard-b"), update.removed_nodes)
        self.assertEqual(
            tuple(KeyMovement(key, previous[key], None) for key in keys),
            update.moved_keys,
        )
        self.assertEqual({}, ring.members())
        self.assertEqual(0, len(ring.snapshot()))

    def test_update_node_changes_address_without_moving_keys(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432")
        keys = [f"tenant-{index}" for index in range(100)]
        before = {key: ring.locate(key).node_id for key in keys}
        generation = ring.generation()

        changed = ring.update_node("shard-a", address="db-a-new.internal:5432")

        self.assertTrue(changed)
        self.assertEqual(generation + 1, ring.generation())
        self.assertEqual("db-a-new.internal:5432", ring.members()["shard-a"])
        self.assertEqual(before, {key: ring.locate(key).node_id for key in keys})
        self.assertTrue(all(
            node.address == "db-a-new.internal:5432"
            for node in ring.snapshot()
        ))
        self.assertFalse(ring.update_node("shard-a", address="db-a-new.internal:5432"))

    def test_update_weight_is_atomic_and_rebuilds_virtual_nodes(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432")
        generation = ring.generation()

        self.assertTrue(ring.update_node("shard-a", weight=4))

        self.assertEqual(generation + 1, ring.generation())
        self.assertEqual(4, ring.weights()["shard-a"])
        self.assertEqual(80, len(ring.snapshot()))
        self.assertEqual(
            64,
            sum(node.node_id == "shard-a" for node in ring.snapshot()),
        )

    def test_update_missing_node_raises_and_remove_missing_node_is_noop(self):
        ring = self.ring()
        generation = ring.generation()

        with self.assertRaisesRegex(LookupError, "was not found"):
            ring.update_node("unknown", address="db.internal:5432")

        self.assertFalse(ring.remove_node("unknown"))
        self.assertEqual(generation, ring.generation())

    def test_node_addition_is_idempotent_only_for_identical_configuration(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432", 2)
        generation = ring.generation()

        ring.add_node("shard-a", "db-a.internal:5432", 2)

        self.assertEqual(generation, ring.generation())
        with self.assertRaisesRegex(ValueError, "another configuration"):
            ring.add_node("shard-a", "db-a.internal:5432", 3)
        self.assertEqual(generation, ring.generation())

    def test_route_keys_normalizes_order_and_rejects_duplicate_keys(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432")

        routed = ring.route_keys([" tenant-a ", "tenant-b"])

        self.assertEqual(["tenant-a", "tenant-b"], list(routed))
        self.assertEqual("shard-a", routed["tenant-a"].node_id)
        with self.assertRaisesRegex(ValueError, "must not contain duplicates"):
            ring.route_keys(["tenant-a", " tenant-a "])

    def test_distribution_counts_all_keys_and_zero_load_nodes(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432")
        ring.add_node("shard-c", "db-c.internal:5432")

        distribution = ring.distribution(
            f"tenant-{index}" for index in range(10000)
        )
        counts = dict(distribution.node_counts)

        self.assertEqual(10000, distribution.key_count)
        self.assertEqual(10000, distribution.assigned_count)
        self.assertEqual(0, distribution.unassigned_count)
        self.assertEqual({"shard-a", "shard-b", "shard-c"}, set(counts))
        self.assertEqual(10000, sum(counts.values()))
        self.assertGreater(distribution.percentage_for("shard-a"), 0)
        self.assertEqual(0, distribution.count_for("missing"))
        self.assertEqual(10000, distribution.as_dict()["assignedCount"])

    def test_weighted_distribution_tracks_capacity_at_volume(self):
        ring = ConsistentHashRing(replicas=256, max_weight=8)
        ring.add_node("shard-small", "db-small.internal:5432", 1)
        ring.add_node("shard-large", "db-large.internal:5432", 3)

        distribution = ring.distribution(
            f"tenant-{index}" for index in range(30000)
        )
        counts = dict(distribution.node_counts)

        self.assertEqual(30000, distribution.assigned_count)
        self.assertGreater(counts["shard-large"], counts["shard-small"] * 2)
        self.assertLess(counts["shard-large"], counts["shard-small"] * 4)

    def test_distribution_of_empty_input_keeps_zero_counts(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432")

        distribution = ring.distribution([])

        self.assertEqual(0, distribution.key_count)
        self.assertEqual(0, distribution.assigned_count)
        self.assertEqual(0.0, distribution.percentage_for("shard-a"))
        self.assertEqual((("shard-a", 0), ("shard-b", 0)), distribution.node_counts)

    def test_replica_request_is_bounded_by_available_nodes(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432")
        ring.add_node("shard-b", "db-b.internal:5432")

        replicas = ring.locate_replicas("tenant-1", 10)

        self.assertEqual(2, len(replicas))
        self.assertEqual(2, len({node.node_id for node in replicas}))
        self.assertEqual(ring.locate("tenant-1"), replicas[0])

    def test_snapshot_rejects_invalid_json_and_schema(self):
        with self.assertRaisesRegex(ValueError, "valid JSON"):
            ConsistentHashRing.from_topology_json("{")
        with self.assertRaisesRegex(ValueError, "non-empty string"):
            ConsistentHashRing.from_topology_json(" ")
        with self.assertRaisesRegex(ValueError, "JSON object"):
            ConsistentHashRing.from_topology_json("[]")
        with self.assertRaisesRegex(ValueError, "unsupported schema"):
            ConsistentHashRing.from_topology_json(
                json.dumps({"schemaVersion": "2.0"})
            )

    def test_snapshot_rejects_duplicate_nodes_bad_weights_and_bad_generation(self):
        ring = self.ring()
        ring.reconfigure(self.configs())
        base = json.loads(ring.export_topology())

        duplicate = dict(base)
        duplicate["nodes"] = base["nodes"] + [base["nodes"][0]]
        invalid_weight = dict(base)
        invalid_weight["nodes"] = [
            {**base["nodes"][0], "weight": True},
            base["nodes"][1],
        ]
        invalid_generation = dict(base)
        invalid_generation["generation"] = True

        with self.assertRaisesRegex(ValueError, "duplicate node_id"):
            ConsistentHashRing.from_topology_json(json.dumps(duplicate))
        with self.assertRaisesRegex(ValueError, "weight must be an integer"):
            ConsistentHashRing.from_topology_json(json.dumps(invalid_weight))
        with self.assertRaisesRegex(ValueError, "generation must be non-negative"):
            ConsistentHashRing.from_topology_json(json.dumps(invalid_generation))

    def test_invalid_weights_and_boolean_counts_are_rejected(self):
        ring = self.ring()

        for weight in (0, -1, 9, True, 1.5):
            with self.subTest(weight=weight):
                with self.assertRaises(ValueError):
                    ring.add_node(f"shard-{weight}", "db.internal:5432", weight)
        with self.assertRaises(ValueError):
            ring.locate_replicas("tenant-1", True)
        with self.assertRaises(ValueError):
            ConsistentHashRing(replicas=True)
        with self.assertRaises(ValueError):
            ConsistentHashRing(max_weight=False)

    def test_hash_collision_does_not_partially_add_node(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432")
        before = ring.snapshot()
        members = ring.members()
        generation = ring.generation()

        with patch.object(ring, "_hash", return_value=7):
            with self.assertRaisesRegex(ValueError, "hash collision"):
                ring.add_node("shard-b", "db-b.internal:5432")

        self.assertEqual(before, ring.snapshot())
        self.assertEqual(members, ring.members())
        self.assertEqual(generation, ring.generation())

    def test_parallel_reads_remain_consistent_during_topology_updates(self):
        ring = self.ring()
        configs = self.configs()
        ring.reconfigure(configs)
        keys = [f"tenant-{index}" for index in range(200)]

        def locate_many():
            return [ring.locate(key).node_id for key in keys]

        with ThreadPoolExecutor(max_workers=8) as executor:
            futures = [executor.submit(locate_many) for _ in range(16)]
            ring.reconfigure(configs + (
                NodeConfig("shard-c", "db-c.internal:5432"),
            ), keys)
            results = [future.result() for future in futures]

        self.assertTrue(all(len(result) == len(keys) for result in results))
        self.assertTrue(all(
            node_id in {"shard-a", "shard-b", "shard-c"}
            for result in results
            for node_id in result
        ))

    def test_router_uses_weighted_topology_for_preferred_shard_and_failover(self):
        ring = self.ring()
        ring.add_node("shard-a", "db-a.internal:5432", 2)
        ring.add_node("shard-b", "db-b.internal:5432")
        pool = FakeConnectionPool()
        tenant = Tenant("tenant-weighted", "ledger-101", "shard-b")
        router = TenantShardRouter(ring, pool, lambda tenant_id: tenant)
        pool.unavailable.add("db-b.internal:5432")

        target = router.route("tenant-weighted")

        self.assertTrue(target.failover)
        self.assertEqual("shard-a", target.node_id)
        router.release(target)
        self.assertEqual([target.connection], pool.released)


if __name__ == "__main__":
    unittest.main()
