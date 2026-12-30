# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from __future__ import annotations

from bisect import bisect_left
from dataclasses import dataclass
import hashlib
import json
import threading
from typing import Iterable, Mapping


@dataclass(frozen=True)
class RingNode:
    node_id: str
    address: str
    virtual_node: int
    weight: int = 1


@dataclass(frozen=True)
class NodeConfig:
    node_id: str
    address: str
    weight: int = 1


@dataclass(frozen=True)
class KeyMovement:
    key: str
    previous_node: str | None
    target_node: str | None


@dataclass(frozen=True)
class TopologyUpdate:
    previous_generation: int
    generation: int
    added_nodes: tuple[str, ...]
    removed_nodes: tuple[str, ...]
    updated_nodes: tuple[str, ...]
    moved_keys: tuple[KeyMovement, ...]

    @property
    def changed(self) -> bool:
        return self.previous_generation != self.generation

    @property
    def moved_key_count(self) -> int:
        return len(self.moved_keys)

    def as_dict(self) -> dict[str, object]:
        return {
            "previousGeneration": self.previous_generation,
            "generation": self.generation,
            "changed": self.changed,
            "addedNodes": list(self.added_nodes),
            "removedNodes": list(self.removed_nodes),
            "updatedNodes": list(self.updated_nodes),
            "movedKeyCount": self.moved_key_count,
            "movedKeys": [
                {
                    "key": movement.key,
                    "previousNode": movement.previous_node,
                    "targetNode": movement.target_node,
                }
                for movement in self.moved_keys
            ],
        }


@dataclass(frozen=True)
class RingDistribution:
    key_count: int
    node_counts: tuple[tuple[str, int], ...]

    @property
    def assigned_count(self) -> int:
        return sum(count for _, count in self.node_counts)

    @property
    def unassigned_count(self) -> int:
        return self.key_count - self.assigned_count

    def count_for(self, node_id: str) -> int:
        return next((count for node, count in self.node_counts if node == node_id), 0)

    def percentage_for(self, node_id: str) -> float:
        if self.key_count == 0:
            return 0.0
        return self.count_for(node_id) * 100.0 / self.key_count

    def as_dict(self) -> dict[str, object]:
        return {
            "keyCount": self.key_count,
            "assignedCount": self.assigned_count,
            "unassignedCount": self.unassigned_count,
            "nodes": [
                {
                    "nodeId": node_id,
                    "keyCount": count,
                    "percentage": self.percentage_for(node_id),
                }
                for node_id, count in self.node_counts
            ],
        }


class ConsistentHashRing:
    SNAPSHOT_VERSION = "1.0"

    def __init__(
        self,
        replicas: int = 128,
        hash_algorithm: str = "sha256",
        max_weight: int = 32,
    ):
        if isinstance(replicas, bool) or not isinstance(replicas, int) or replicas < 1:
            raise ValueError("replicas must be a positive integer")
        if isinstance(max_weight, bool) or not isinstance(max_weight, int) or max_weight < 1:
            raise ValueError("max_weight must be a positive integer")
        try:
            hashlib.new(hash_algorithm)
        except (ValueError, TypeError):
            raise ValueError("hash_algorithm must be supported by hashlib") from None
        self.replicas = replicas
        self.hash_algorithm = hash_algorithm
        self.max_weight = max_weight
        self._positions: list[int] = []
        self._nodes_by_position: dict[int, RingNode] = {}
        self._members: dict[str, str] = {}
        self._weights: dict[str, int] = {}
        self._generation = 0
        self._lock = threading.RLock()

    def add_node(
        self,
        node_id: str,
        address: str | None = None,
        weight: int = 1,
    ) -> None:
        normalized_id = self._required_text(node_id, "node_id")
        normalized_address = self._required_text(address or node_id, "address")
        normalized_weight = self._validate_weight(weight)
        with self._lock:
            existing_address = self._members.get(normalized_id)
            if existing_address is not None:
                if (
                    existing_address == normalized_address
                    and self._weights[normalized_id] == normalized_weight
                ):
                    return
                raise ValueError(
                    f"node {normalized_id} already exists with another configuration"
                )

            nodes = self._build_node_positions(
                normalized_id,
                normalized_address,
                normalized_weight,
                self._nodes_by_position,
            )
            self._nodes_by_position.update(nodes)
            self._positions = sorted((*self._positions, *nodes))
            self._members[normalized_id] = normalized_address
            self._weights[normalized_id] = normalized_weight
            self._generation += 1

    def update_node(
        self,
        node_id: str,
        address: str | None = None,
        weight: int | None = None,
    ) -> bool:
        normalized_id = self._required_text(node_id, "node_id")
        with self._lock:
            if normalized_id not in self._members:
                raise LookupError(f"node {normalized_id} was not found")
            current_address = self._members[normalized_id]
            current_weight = self._weights[normalized_id]
            target_address = (
                current_address
                if address is None
                else self._required_text(address, "address")
            )
            target_weight = (
                current_weight
                if weight is None
                else self._validate_weight(weight)
            )
            if target_address == current_address and target_weight == current_weight:
                return False

            current_positions = {
                position
                for position, node in self._nodes_by_position.items()
                if node.node_id == normalized_id
            }
            other_positions = {
                position: node
                for position, node in self._nodes_by_position.items()
                if node.node_id != normalized_id
            }
            if target_weight == current_weight:
                replacement = {
                    position: RingNode(
                        normalized_id,
                        target_address,
                        self._nodes_by_position[position].virtual_node,
                        target_weight,
                    )
                    for position in current_positions
                }
            else:
                replacement = self._build_node_positions(
                    normalized_id,
                    target_address,
                    target_weight,
                    other_positions,
                )
            self._nodes_by_position = {**other_positions, **replacement}
            self._positions = sorted(self._nodes_by_position)
            self._members[normalized_id] = target_address
            self._weights[normalized_id] = target_weight
            self._generation += 1
            return True

    def remove_node(self, node_id: str) -> bool:
        normalized_id = self._required_text(node_id, "node_id")
        with self._lock:
            if normalized_id not in self._members:
                return False
            self._members.pop(normalized_id)
            self._weights.pop(normalized_id)
            self._nodes_by_position = {
                position: node
                for position, node in self._nodes_by_position.items()
                if node.node_id != normalized_id
            }
            self._positions = sorted(self._nodes_by_position)
            self._generation += 1
            return True

    def locate(self, key: str) -> RingNode:
        normalized_key = self._required_text(key, "key")
        with self._lock:
            return self._locate_locked(normalized_key)

    def locate_preferred(
        self,
        key: str,
        preferred_node_id: str | None = None,
    ) -> tuple[RingNode, int]:
        normalized_key = self._required_text(key, "key")
        preferred = (
            None
            if preferred_node_id is None
            else self._required_text(preferred_node_id, "preferred_node_id")
        )
        with self._lock:
            if preferred is not None:
                preferred_node = next(
                    (
                        node
                        for node in self._nodes_by_position.values()
                        if node.node_id == preferred
                    ),
                    None,
                )
                if preferred_node is not None:
                    return preferred_node, self._generation
            return self._locate_locked(normalized_key), self._generation

    def locate_preferred_many(
        self,
        routes: Iterable[tuple[str, str | None]],
    ) -> tuple[tuple[RingNode, int], ...]:
        if routes is None:
            raise ValueError("routes are required")
        try:
            route_iterator = iter(routes)
        except TypeError:
            raise TypeError("routes must be iterable") from None
        normalized_routes = []
        for route_number, route in enumerate(route_iterator, start=1):
            if not isinstance(route, tuple) or len(route) != 2:
                raise TypeError(f"route {route_number} must contain a key and preferred node")
            key = self._required_text(route[0], f"routes[{route_number}].key")
            preferred = (
                None
                if route[1] is None
                else self._required_text(
                    route[1],
                    f"routes[{route_number}].preferred_node_id",
                )
            )
            normalized_routes.append((key, preferred))
        with self._lock:
            nodes_by_id = {}
            for node in self._nodes_by_position.values():
                nodes_by_id.setdefault(node.node_id, node)
            generation = self._generation
            results = []
            for key, preferred in normalized_routes:
                node = nodes_by_id.get(preferred) if preferred is not None else None
                if node is None:
                    node = self._locate_locked(key)
                results.append((node, generation))
            return tuple(results)

    def locate_replicas(self, key: str, count: int) -> tuple[RingNode, ...]:
        normalized_key = self._required_text(key, "key")
        if isinstance(count, bool) or not isinstance(count, int) or count < 1:
            raise ValueError("count must be a positive integer")
        with self._lock:
            if not self._positions:
                raise LookupError("the hash ring has no active nodes")
            target_count = min(count, len(self._members))
            position = self._hash(normalized_key)
            index = bisect_left(self._positions, position)
            if index == len(self._positions):
                index = 0
            selected = []
            selected_ids = set()
            for offset in range(len(self._positions)):
                node = self._nodes_by_position[
                    self._positions[(index + offset) % len(self._positions)]
                ]
                if node.node_id not in selected_ids:
                    selected.append(node)
                    selected_ids.add(node.node_id)
                    if len(selected) == target_count:
                        break
            return tuple(selected)

    def route_keys(self, keys: Iterable[str]) -> dict[str, RingNode]:
        normalized_keys = self._unique_texts(keys, "keys")
        with self._lock:
            return {
                key: self._locate_locked(key)
                for key in normalized_keys
            }

    def distribution(self, keys: Iterable[str]) -> RingDistribution:
        normalized_keys = self._unique_texts(keys, "keys")
        with self._lock:
            counts = {node_id: 0 for node_id in self._members}
            for key in normalized_keys:
                node = self._locate_locked(key)
                counts[node.node_id] += 1
            return RingDistribution(
                len(normalized_keys),
                tuple(sorted(counts.items())),
            )

    def reconfigure(
        self,
        nodes: Iterable[NodeConfig],
        tracked_keys: Iterable[str] = (),
    ) -> TopologyUpdate:
        configs = self._validate_configs(nodes)
        keys = self._unique_texts(tracked_keys, "tracked_keys")
        candidate = ConsistentHashRing(
            self.replicas, self.hash_algorithm, self.max_weight
        )
        for config in configs:
            candidate.add_node(config.node_id, config.address, config.weight)

        with self._lock:
            previous_generation = self._generation
            previous_config = {
                node_id: (address, self._weights[node_id])
                for node_id, address in self._members.items()
            }
            next_config = {
                config.node_id: (config.address, config.weight)
                for config in configs
            }
            added = tuple(sorted(next_config.keys() - previous_config.keys()))
            removed = tuple(sorted(previous_config.keys() - next_config.keys()))
            updated = tuple(sorted(
                node_id
                for node_id in previous_config.keys() & next_config.keys()
                if previous_config[node_id] != next_config[node_id]
            ))
            changed = bool(added or removed or updated)
            moves = []
            for key in keys:
                previous = (
                    self._locate_locked(key).node_id
                    if self._members
                    else None
                )
                target = (
                    candidate._locate_locked(key).node_id
                    if candidate._members
                    else None
                )
                if previous != target:
                    moves.append(KeyMovement(key, previous, target))

            if changed:
                self._positions = list(candidate._positions)
                self._nodes_by_position = dict(candidate._nodes_by_position)
                self._members = dict(candidate._members)
                self._weights = dict(candidate._weights)
                self._generation += 1
            return TopologyUpdate(
                previous_generation,
                self._generation,
                added,
                removed,
                updated,
                tuple(moves),
            )

    def export_topology(self) -> str:
        with self._lock:
            payload = {
                "schemaVersion": self.SNAPSHOT_VERSION,
                "generation": self._generation,
                "replicas": self.replicas,
                "hashAlgorithm": self.hash_algorithm,
                "maxWeight": self.max_weight,
                "nodes": [
                    {
                        "nodeId": node_id,
                        "address": address,
                        "weight": self._weights[node_id],
                    }
                    for node_id, address in sorted(self._members.items())
                ],
            }
        return json.dumps(
            payload,
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        )

    @classmethod
    def from_topology_json(cls, serialized: str) -> ConsistentHashRing:
        if not isinstance(serialized, str) or not serialized.strip():
            raise ValueError("serialized topology must be a non-empty string")
        try:
            payload = json.loads(serialized)
        except json.JSONDecodeError:
            raise ValueError("serialized topology must contain valid JSON") from None
        if not isinstance(payload, Mapping):
            raise ValueError("serialized topology must be a JSON object")
        if payload.get("schemaVersion") != cls.SNAPSHOT_VERSION:
            raise ValueError("serialized topology has an unsupported schema version")
        replicas = payload.get("replicas")
        hash_algorithm = payload.get("hashAlgorithm")
        max_weight = payload.get("maxWeight")
        generation = payload.get("generation")
        if (
            isinstance(generation, bool)
            or not isinstance(generation, int)
            or generation < 0
        ):
            raise ValueError("serialized topology generation must be non-negative")
        if not isinstance(hash_algorithm, str):
            raise ValueError("serialized topology hash algorithm must be text")
        nodes = payload.get("nodes")
        if not isinstance(nodes, list):
            raise ValueError("serialized topology nodes must be a list")
        configs = []
        for row_number, node in enumerate(nodes, start=1):
            if not isinstance(node, Mapping):
                raise ValueError(f"serialized topology node {row_number} must be an object")
            configs.append(NodeConfig(
                node.get("nodeId"),
                node.get("address"),
                node.get("weight"),
            ))
        ring = cls(replicas, hash_algorithm, max_weight)
        ring.reconfigure(configs)
        with ring._lock:
            ring._generation = generation
        return ring

    def snapshot(self) -> tuple[RingNode, ...]:
        with self._lock:
            return tuple(
                self._nodes_by_position[position]
                for position in self._positions
            )

    def members(self) -> dict[str, str]:
        with self._lock:
            return dict(self._members)

    def weights(self) -> dict[str, int]:
        with self._lock:
            return dict(self._weights)

    def generation(self) -> int:
        with self._lock:
            return self._generation

    def _locate_locked(self, key: str) -> RingNode:
        if not self._positions:
            raise LookupError("the hash ring has no active nodes")
        position = self._hash(key)
        index = bisect_left(self._positions, position)
        if index == len(self._positions):
            index = 0
        return self._nodes_by_position[self._positions[index]]

    def _build_node_positions(
        self,
        node_id: str,
        address: str,
        weight: int,
        existing: Mapping[int, RingNode],
    ) -> dict[int, RingNode]:
        positions = {}
        for replica in range(self.replicas * weight):
            position = self._hash(f"{node_id}:{replica}")
            if position in existing or position in positions:
                raise ValueError("hash collision while adding virtual nodes")
            positions[position] = RingNode(node_id, address, replica, weight)
        return positions

    def _validate_configs(
        self, nodes: Iterable[NodeConfig]
    ) -> tuple[NodeConfig, ...]:
        if nodes is None:
            raise ValueError("nodes are required")
        try:
            node_iterator = iter(nodes)
        except TypeError:
            raise TypeError("nodes must be iterable") from None
        configs = []
        seen = set()
        for row_number, config in enumerate(node_iterator, start=1):
            if not isinstance(config, NodeConfig):
                raise TypeError(f"node configuration {row_number} must be a NodeConfig")
            node_id = self._required_text(config.node_id, "node_id")
            address = self._required_text(config.address, "address")
            weight = self._validate_weight(config.weight)
            if node_id in seen:
                raise ValueError(f"duplicate node_id in topology: {node_id}")
            seen.add(node_id)
            configs.append(NodeConfig(node_id, address, weight))
        return tuple(configs)

    def _unique_texts(self, values: Iterable[str], field: str) -> tuple[str, ...]:
        if values is None:
            raise ValueError(f"{field} are required")
        try:
            value_iterator = iter(values)
        except TypeError:
            raise TypeError(f"{field} must be iterable") from None
        normalized = []
        seen = set()
        for row_number, value in enumerate(value_iterator, start=1):
            text = self._required_text(value, f"{field}[{row_number}]")
            if text in seen:
                raise ValueError(f"{field} must not contain duplicates")
            seen.add(text)
            normalized.append(text)
        return tuple(normalized)

    def _validate_weight(self, weight: int) -> int:
        if (
            isinstance(weight, bool)
            or not isinstance(weight, int)
            or weight < 1
            or weight > self.max_weight
        ):
            raise ValueError(f"weight must be an integer between one and {self.max_weight}")
        return weight

    def _hash(self, value: str) -> int:
        digest = hashlib.new(self.hash_algorithm, value.encode("utf-8")).digest()
        return int.from_bytes(digest, byteorder="big", signed=False)

    def _required_text(self, value: str | None, field: str) -> str:
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"{field} must be a non-empty string")
        return value.strip()
