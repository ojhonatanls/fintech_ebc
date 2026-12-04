from bisect import bisect_left
from dataclasses import dataclass
import hashlib
import threading
from typing import Iterable


@dataclass(frozen=True)
class RingNode:
    node_id: str
    address: str
    virtual_node: int


class ConsistentHashRing:
    def __init__(self, replicas: int = 128, hash_algorithm: str = "sha256"):
        if not isinstance(replicas, int) or replicas < 1:
            raise ValueError("replicas must be a positive integer")
        try:
            hashlib.new(hash_algorithm)
        except (ValueError, TypeError):
            raise ValueError("hash_algorithm must be supported by hashlib") from None
        self.replicas = replicas
        self.hash_algorithm = hash_algorithm
        self._positions: list[int] = []
        self._nodes_by_position: dict[int, RingNode] = {}
        self._members: dict[str, str] = {}
        self._lock = threading.RLock()

    def add_node(self, node_id: str, address: str | None = None) -> None:
        normalized_id = self._required_text(node_id, "node_id")
        normalized_address = self._required_text(address or node_id, "address")
        with self._lock:
            existing_address = self._members.get(normalized_id)
            if existing_address is not None:
                if existing_address == normalized_address:
                    return
                raise ValueError(f"node {normalized_id} already exists with another address")

            positions = []
            for replica in range(self.replicas):
                position = self._hash(f"{normalized_id}:{replica}")
                if position in self._nodes_by_position or position in positions:
                    raise ValueError("hash collision while adding virtual nodes")
                positions.append(position)
            for replica, position in enumerate(positions):
                self._nodes_by_position[position] = RingNode(
                    normalized_id, normalized_address, replica
                )
            self._positions = sorted((*self._positions, *positions))
            self._members[normalized_id] = normalized_address

    def remove_node(self, node_id: str) -> bool:
        normalized_id = self._required_text(node_id, "node_id")
        with self._lock:
            if normalized_id not in self._members:
                return False
            self._members.pop(normalized_id)
            removed_positions = [
                position
                for position, node in self._nodes_by_position.items()
                if node.node_id == normalized_id
            ]
            for position in removed_positions:
                del self._nodes_by_position[position]
            self._positions = [
                position for position in self._positions if position not in set(removed_positions)
            ]
            return True

    def locate(self, key: str) -> RingNode:
        normalized_key = self._required_text(key, "key")
        with self._lock:
            if not self._positions:
                raise LookupError("the hash ring has no active nodes")
            position = self._hash(normalized_key)
            index = bisect_left(self._positions, position)
            if index == len(self._positions):
                index = 0
            return self._nodes_by_position[self._positions[index]]

    def locate_replicas(self, key: str, count: int) -> tuple[RingNode, ...]:
        normalized_key = self._required_text(key, "key")
        if not isinstance(count, int) or count < 1:
            raise ValueError("count must be a positive integer")
        with self._lock:
            if not self._positions:
                raise LookupError("the hash ring has no active nodes")
            position = self._hash(normalized_key)
            index = bisect_left(self._positions, position)
            if index == len(self._positions):
                index = 0
            selected = []
            selected_ids = set()
            for offset in range(len(self._positions)):
                node = self._nodes_by_position[self._positions[(index + offset) % len(self._positions)]]
                if node.node_id not in selected_ids:
                    selected.append(node)
                    selected_ids.add(node.node_id)
                    if len(selected) == count:
                        break
            return tuple(selected)

    def snapshot(self) -> tuple[RingNode, ...]:
        with self._lock:
            return tuple(self._nodes_by_position[position] for position in self._positions)

    def members(self) -> dict[str, str]:
        with self._lock:
            return dict(self._members)

    def _hash(self, value: str) -> int:
        digest = hashlib.new(self.hash_algorithm, value.encode("utf-8")).digest()
        return int.from_bytes(digest, byteorder="big", signed=False)

    def _required_text(self, value: str | None, field: str) -> str:
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"{field} must be a non-empty string")
        return value.strip()
