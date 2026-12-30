# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from dataclasses import dataclass
from threading import RLock
from typing import Callable, Iterable, Protocol

from consistent_hash_ring import ConsistentHashRing, RingNode


class ConnectionPool(Protocol):
    def acquire(self, address: str, tenant_id: str) -> object:
        ...

    def healthy(self, connection: object) -> bool:
        ...

    def release(self, connection: object) -> None:
        ...


@dataclass(frozen=True)
class Tenant:
    tenant_id: str
    shard_key: str
    preferred_shard: str | None = None


@dataclass(frozen=True)
class ShardTarget:
    node_id: str
    address: str
    connection: object
    failover: bool


@dataclass(frozen=True)
class RebalanceMove:
    tenant_id: str
    previous_node: str | None
    target_node: str
    target_address: str


@dataclass(frozen=True)
class TenantRouteDecision:
    tenant_id: str
    shard_id: str
    topology_generation: int


class TenantShardRouter:
    def __init__(
        self,
        ring: ConsistentHashRing,
        connection_pool: ConnectionPool | None,
        tenant_resolver: Callable[[str], Tenant | None],
    ):
        self._ring = ring
        self._connection_pool = connection_pool
        self._tenant_resolver = tenant_resolver
        self._tenant_node: dict[str, str] = {}
        self._lock = RLock()

    def route(self, tenant_id: str) -> ShardTarget:
        tenant_key = self._required_text(tenant_id, "tenant_id")
        tenant = self._resolve_tenant(tenant_key)
        if self._connection_pool is None:
            raise RuntimeError("connection pool is unavailable for active routing")
        shard_key = tenant.shard_key

        candidates = self._ordered_candidates(shard_key, tenant.preferred_shard)
        failures = []
        for index, node in enumerate(candidates):
            connection = None
            try:
                connection = self._connection_pool.acquire(node.address, tenant_key)
            except Exception:
                failures.append(node.node_id)
                continue

            try:
                healthy = self._connection_pool.healthy(connection)
            except Exception:
                self._connection_pool.release(connection)
                failures.append(node.node_id)
                continue
            if not healthy:
                self._connection_pool.release(connection)
                failures.append(node.node_id)
                continue

            with self._lock:
                self._tenant_node[tenant_key] = node.node_id
            return ShardTarget(node.node_id, node.address, connection, index > 0)

        raise ConnectionError(
            f"no healthy shard is available for tenant {tenant_key}; "
            f"attempted {', '.join(failures)}"
        )

    def preview_route(self, tenant_id: str) -> TenantRouteDecision:
        tenant_key = self._required_text(tenant_id, "tenant_id")
        tenant = self._resolve_tenant(tenant_key)
        return self._route_decisions((tenant,))[0]

    def preview_routes(
        self,
        tenant_ids: Iterable[str],
    ) -> tuple[TenantRouteDecision, ...]:
        if tenant_ids is None:
            raise ValueError("tenant_ids are required")
        try:
            tenant_iterator = iter(tenant_ids)
        except TypeError:
            raise TypeError("tenant_ids must be iterable") from None
        identifiers = tuple(
            self._required_text(tenant_id, "tenant_id")
            for tenant_id in tenant_iterator
        )
        if len(identifiers) != len(set(identifiers)):
            raise ValueError("tenant identifiers must be unique in a route batch")
        tenants = tuple(self._resolve_tenant(tenant_id) for tenant_id in identifiers)
        return self._route_decisions(tenants)

    def release(self, target: ShardTarget) -> None:
        if not isinstance(target, ShardTarget):
            raise TypeError("target must be a ShardTarget")
        if self._connection_pool is None:
            raise RuntimeError("connection pool is unavailable for active routing")
        self._connection_pool.release(target.connection)

    def rebalance(self, tenants: Iterable[Tenant]) -> tuple[RebalanceMove, ...]:
        tenant_list = tuple(tenants)
        ids = [self._required_text(tenant.tenant_id, "tenant_id") for tenant in tenant_list]
        if len(ids) != len(set(ids)):
            raise ValueError("tenant identifiers must be unique in a rebalance batch")

        moves = []
        for tenant in tenant_list:
            shard_key = self._required_text(tenant.shard_key, "shard_key")
            target = self._preferred_or_hashed(shard_key, tenant.preferred_shard)
            with self._lock:
                previous = self._tenant_node.get(tenant.tenant_id)
                if previous != target.node_id:
                    moves.append(RebalanceMove(
                        tenant.tenant_id, previous, target.node_id, target.address
                    ))
                    self._tenant_node[tenant.tenant_id] = target.node_id
        return tuple(moves)

    def assignments(self) -> dict[str, str]:
        with self._lock:
            return dict(self._tenant_node)

    def _ordered_candidates(
        self, shard_key: str, preferred_shard: str | None
    ) -> tuple[RingNode, ...]:
        nodes = self._ring.locate_replicas(shard_key, len(self._ring.members()))
        if preferred_shard is None:
            return nodes
        preferred = self._required_text(preferred_shard, "preferred_shard")
        preferred_node = next((node for node in nodes if node.node_id == preferred), None)
        if preferred_node is None:
            preferred_node = self._node_by_id(preferred)
        if preferred_node is None:
            return nodes
        return (preferred_node,) + tuple(node for node in nodes if node.node_id != preferred)

    def _route_decisions(
        self,
        tenants: tuple[Tenant, ...],
    ) -> tuple[TenantRouteDecision, ...]:
        locations = self._ring.locate_preferred_many(tuple(
            (tenant.shard_key, tenant.preferred_shard)
            for tenant in tenants
        ))
        return tuple(
            TenantRouteDecision(tenant.tenant_id, node.node_id, generation)
            for tenant, (node, generation) in zip(tenants, locations)
        )

    def _preferred_or_hashed(
        self, shard_key: str, preferred_shard: str | None
    ) -> RingNode:
        if preferred_shard is not None:
            node = self._node_by_id(self._required_text(preferred_shard, "preferred_shard"))
            if node is not None:
                return node
        return self._ring.locate(shard_key)

    def _node_by_id(self, node_id: str) -> RingNode | None:
        return next((node for node in self._ring.snapshot() if node.node_id == node_id), None)

    def _resolve_tenant(self, tenant_id: str) -> Tenant:
        tenant = self._tenant_resolver(tenant_id)
        if tenant is None:
            raise LookupError(f"tenant {tenant_id} was not found")
        if tenant.tenant_id != tenant_id:
            raise ValueError("tenant resolver returned a mismatched tenant")
        return Tenant(
            tenant_id,
            self._required_text(tenant.shard_key, "shard_key"),
            None
            if tenant.preferred_shard is None
            else self._required_text(tenant.preferred_shard, "preferred_shard"),
        )

    def _required_text(self, value: str | None, field: str) -> str:
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"{field} must be a non-empty string")
        return value.strip()
