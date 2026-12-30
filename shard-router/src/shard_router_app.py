# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import os
import re
from socketserver import ThreadingMixIn
from wsgiref.simple_server import WSGIServer, make_server

from consistent_hash_ring import ConsistentHashRing
from tenant_shard_router import Tenant, TenantShardRouter
from tenant_shard_routing_api import TenantShardRoutingApi


DEFAULT_NODES = "shard-primary=postgres:5432"
DEFAULT_REPLICAS = "128"
DEFAULT_PORT = "8090"


class ThreadedWSGIServer(ThreadingMixIn, WSGIServer):
    daemon_threads = True


def build_application(environment=None):
    values = os.environ if environment is None else environment
    ring = ConsistentHashRing(replicas=_positive_integer(
        values.get("EBC_SHARD_REPLICAS", DEFAULT_REPLICAS),
        "EBC_SHARD_REPLICAS",
    ))
    for node_id, address in _configured_nodes(
        values.get("EBC_SHARD_NODES", DEFAULT_NODES)
    ):
        ring.add_node(node_id, address)
    router = TenantShardRouter(
        ring,
        None,
        lambda tenant_id: Tenant(tenant_id, tenant_id),
    )
    return TenantShardRoutingApi(router)


def _configured_nodes(value):
    if not isinstance(value, str) or not value.strip():
        raise ValueError("EBC_SHARD_NODES must contain at least one shard")
    nodes = []
    for entry in value.split(","):
        pair = entry.strip().split("=", 1)
        if len(pair) != 2:
            raise ValueError("EBC_SHARD_NODES entries must use node=address")
        node_id, address = (part.strip() for part in pair)
        if (
            re.fullmatch(r"[A-Za-z0-9._-]{1,64}", node_id) is None
            or not address
        ):
            raise ValueError("EBC_SHARD_NODES contains an invalid node")
        nodes.append((node_id, address))
    if not nodes:
        raise ValueError("EBC_SHARD_NODES must contain at least one shard")
    if len({node_id for node_id, _ in nodes}) != len(nodes):
        raise ValueError("EBC_SHARD_NODES contains duplicate node identifiers")
    return tuple(nodes)


def _positive_integer(value, name):
    if not isinstance(value, str) or re.fullmatch(r"[0-9]+", value) is None:
        raise ValueError(f"{name} must be a positive integer")
    parsed = int(value)
    if parsed < 1:
        raise ValueError(f"{name} must be a positive integer")
    return parsed


def main():
    port = _positive_integer(
        os.environ.get("EBC_SHARD_ROUTER_PORT", DEFAULT_PORT),
        "EBC_SHARD_ROUTER_PORT",
    )
    application = build_application()
    server = make_server(
        "0.0.0.0",
        port,
        application,
        server_class=ThreadedWSGIServer,
    )
    server.serve_forever()


if __name__ == "__main__":
    main()
