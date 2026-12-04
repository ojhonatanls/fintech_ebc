import unittest

from consistent_hash_ring import ConsistentHashRing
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


class TenantShardRouterTest(unittest.TestCase):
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


if __name__ == "__main__":
    unittest.main()
