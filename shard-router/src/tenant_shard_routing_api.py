# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from hashlib import sha256
import json
import re
import struct
from typing import Mapping

from tenant_shard_router import TenantRouteDecision, TenantShardRouter


_SCHEMA_VERSION = "1.0"
_SCHEMA_VERSION_V2 = "2.0"
_MAXIMUM_BODY_BYTES = 4096
_MAXIMUM_BATCH_TENANTS = 32


class TopologyGenerationMismatch(Exception):
    def __init__(self, expected: int, actual: int):
        super().__init__("topology_generation_changed")
        self.expected = expected
        self.actual = actual


class TenantShardRoutingApi:
    def __init__(self, router: TenantShardRouter):
        if not isinstance(router, TenantShardRouter):
            raise TypeError("router must be a TenantShardRouter")
        self._router = router

    def resolve(self, payload: Mapping[str, object]) -> dict[str, object]:
        if not isinstance(payload, Mapping):
            raise ValueError("request body must be an object")
        if set(payload) != {"tenantId"}:
            raise ValueError("request body must contain only tenantId")
        tenant_id = self._validate_tenant_id(payload.get("tenantId"))
        route = self._router.preview_route(tenant_id)
        return self._route_response(tenant_id, route)

    def resolve_at_generation(self, payload: Mapping[str, object]) -> dict[str, object]:
        if not isinstance(payload, Mapping):
            raise ValueError("request body must be an object")
        if set(payload) != {"tenantId", "expectedTopologyGeneration"}:
            raise ValueError("request body must contain tenantId and expectedTopologyGeneration")
        tenant_id = self._validate_tenant_id(payload.get("tenantId"))
        expected = self._validate_topology_generation(
            payload.get("expectedTopologyGeneration"))
        route = self._router.preview_route(tenant_id)
        self._require_generation(expected, route.topology_generation)
        return self._route_response(tenant_id, route, _SCHEMA_VERSION_V2)

    def resolve_many(self, payload: Mapping[str, object]) -> dict[str, object]:
        if not isinstance(payload, Mapping):
            raise ValueError("request body must be an object")
        if set(payload) != {"tenantIds"}:
            raise ValueError("request body must contain only tenantIds")
        return self._resolve_many(payload.get("tenantIds"), _SCHEMA_VERSION)

    def resolve_many_at_generation(
        self,
        payload: Mapping[str, object],
    ) -> dict[str, object]:
        if not isinstance(payload, Mapping):
            raise ValueError("request body must be an object")
        if set(payload) != {"tenantIds", "expectedTopologyGeneration"}:
            raise ValueError(
                "request body must contain tenantIds and expectedTopologyGeneration")
        expected = self._validate_topology_generation(
            payload.get("expectedTopologyGeneration"))
        return self._resolve_many(
            payload.get("tenantIds"),
            _SCHEMA_VERSION_V2,
            expected,
        )

    def _resolve_many(
        self,
        tenant_ids: object,
        schema_version: str,
        expected_generation: int | None = None,
    ) -> dict[str, object]:
        if (
            not isinstance(tenant_ids, list)
            or not tenant_ids
            or len(tenant_ids) > _MAXIMUM_BATCH_TENANTS
        ):
            raise ValueError(
                f"tenantIds must contain between one and {_MAXIMUM_BATCH_TENANTS} entries"
            )
        tenant_ids = [
            self._validate_tenant_id(tenant_id)
            for tenant_id in tenant_ids
        ]
        if len(tenant_ids) != len(set(tenant_ids)):
            raise ValueError("tenantIds must not contain duplicates")
        routes = self._router.preview_routes(tenant_ids)
        if len(routes) != len(tenant_ids):
            raise ValueError("resolved route count does not match tenantIds")
        decisions = [
            self._route_response(tenant_id, route, schema_version)
            for tenant_id, route in zip(tenant_ids, routes)
        ]
        generations = {route.topology_generation for route in routes}
        if len(generations) != 1:
            raise ValueError("batch routes must use one topology generation")
        generation = routes[0].topology_generation
        if expected_generation is not None:
            self._require_generation(expected_generation, generation)
        return {
            "schemaVersion": schema_version,
            "topologyGeneration": generation,
            "decisionCount": len(decisions),
            "decisions": decisions,
            "decisionDigest": self._batch_digest(
                generation, decisions, schema_version),
        }

    def _route_response(
        self,
        tenant_id: str,
        route: TenantRouteDecision,
        schema_version: str = _SCHEMA_VERSION,
    ) -> dict[str, object]:
        if route.tenant_id != tenant_id:
            raise ValueError("resolved tenantId does not match the request")
        if re.fullmatch(r"[A-Za-z0-9._-]{1,64}", route.shard_id) is None:
            raise ValueError("resolved shardId is outside the routing contract")
        if (
            isinstance(route.topology_generation, bool)
            or not isinstance(route.topology_generation, int)
            or route.topology_generation < 0
        ):
            raise ValueError("resolved topologyGeneration is invalid")
        response = {
            "schemaVersion": schema_version,
            "tenantId": route.tenant_id,
            "shardId": route.shard_id,
            "topologyGeneration": route.topology_generation,
        }
        response["decisionDigest"] = self._digest(response)
        return response

    def _validate_tenant_id(self, tenant_id: object) -> str:
        if (
            not isinstance(tenant_id, str)
            or not tenant_id.strip()
            or tenant_id != tenant_id.strip()
            or len(tenant_id) > 128
        ):
            raise ValueError("tenantId must be canonical non-empty text")
        return tenant_id

    def __call__(self, environ, start_response):
        method = environ.get("REQUEST_METHOD", "")
        path = environ.get("PATH_INFO", "")
        if path == "/health":
            if method == "GET":
                return self._respond(start_response, "200 OK", {"status": "UP"})
            return self._respond(
                start_response,
                "405 Method Not Allowed",
                {"error": "method_not_allowed"},
                [("Allow", "GET")],
            )
        if method != "POST":
            return self._respond(
                start_response,
                "405 Method Not Allowed",
                {"error": "method_not_allowed"},
                [("Allow", "POST")],
            )
        if path not in {
            "/v1/tenant-routes",
            "/v1/tenant-routes/batch",
            "/v2/tenant-routes",
            "/v2/tenant-routes/batch",
        }:
            return self._respond(
                start_response,
                "404 Not Found",
                {"error": "route_not_found"},
            )
        content_type = environ.get("CONTENT_TYPE", "").split(";", 1)[0].strip().lower()
        if content_type != "application/json":
            return self._respond(
                start_response,
                "415 Unsupported Media Type",
                {"error": "application_json_required"},
            )
        content_length_value = environ.get("CONTENT_LENGTH", "")
        if (
            not isinstance(content_length_value, str)
            or re.fullmatch(r"[0-9]+", content_length_value) is None
        ):
            return self._respond(
                start_response,
                "400 Bad Request",
                {"error": "invalid_content_length"},
            )
        normalized_length = content_length_value.lstrip("0") or "0"
        if len(normalized_length) > 4:
            return self._respond(
                start_response,
                "413 Payload Too Large",
                {"error": "request_body_too_large"},
            )
        content_length = int(normalized_length)
        if content_length < 1:
            return self._respond(
                start_response,
                "400 Bad Request",
                {"error": "request_body_required"},
            )
        if content_length > _MAXIMUM_BODY_BYTES:
            return self._respond(
                start_response,
                "413 Payload Too Large",
                {"error": "request_body_too_large"},
            )
        body = environ["wsgi.input"].read(content_length)
        try:
            payload = json.loads(
                body.decode("utf-8"),
                object_pairs_hook=self._unique_object,
            )
            response = (
                self._resolve_http_request(path, payload)
            )
        except TopologyGenerationMismatch as mismatch:
            return self._respond(
                start_response,
                "409 Conflict",
                {
                    "error": "topology_generation_changed",
                    "expectedTopologyGeneration": mismatch.expected,
                    "actualTopologyGeneration": mismatch.actual,
                },
            )
        except (UnicodeDecodeError, json.JSONDecodeError, ValueError):
            return self._respond(
                start_response,
                "400 Bad Request",
                {"error": "invalid_route_request"},
            )
        except LookupError:
            return self._respond(
                start_response,
                "404 Not Found",
                {"error": "tenant_not_found"},
            )
        encoded = json.dumps(
            response,
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
        start_response(
            "200 OK",
            [
                ("Content-Type", "application/json; charset=utf-8"),
                ("Content-Length", str(len(encoded))),
                ("Cache-Control", "no-store"),
            ],
        )
        return [encoded]

    def _unique_object(self, pairs: list[tuple[str, object]]) -> dict[str, object]:
        result = {}
        for key, value in pairs:
            if key in result:
                raise ValueError("JSON object keys must be unique")
            result[key] = value
        return result

    def _digest(self, payload: Mapping[str, object]) -> str:
        digest = sha256()
        for field in (
            "schemaVersion",
            "tenantId",
            "shardId",
            "topologyGeneration",
        ):
            value = str(payload[field]).encode("utf-8")
            digest.update(struct.pack(">I", len(value)))
            digest.update(value)
        return digest.hexdigest()

    def _batch_digest(
        self,
        generation: int,
        decisions: list[Mapping[str, object]],
        schema_version: str = _SCHEMA_VERSION,
    ) -> str:
        digest = sha256()
        for value in (schema_version, str(generation), str(len(decisions))):
            encoded = value.encode("utf-8")
            digest.update(struct.pack(">I", len(encoded)))
            digest.update(encoded)
        for decision in decisions:
            for field in ("tenantId", "decisionDigest"):
                encoded = str(decision[field]).encode("utf-8")
                digest.update(struct.pack(">I", len(encoded)))
                digest.update(encoded)
        return digest.hexdigest()

    def _resolve_http_request(
        self,
        path: str,
        payload: Mapping[str, object],
    ) -> dict[str, object]:
        if path == "/v1/tenant-routes":
            return self.resolve(payload)
        if path == "/v1/tenant-routes/batch":
            return self.resolve_many(payload)
        if path == "/v2/tenant-routes":
            return self.resolve_at_generation(payload)
        return self.resolve_many_at_generation(payload)

    def _validate_topology_generation(self, value: object) -> int:
        if isinstance(value, bool) or not isinstance(value, int) or value < 0:
            raise ValueError("expectedTopologyGeneration must be a nonnegative integer")
        return value

    def _require_generation(self, expected: int, actual: int) -> None:
        if expected != actual:
            raise TopologyGenerationMismatch(expected, actual)

    def _respond(
        self,
        start_response,
        status: str,
        payload: Mapping[str, object],
        headers: list[tuple[str, str]] | None = None,
    ) -> list[bytes]:
        encoded = json.dumps(
            payload,
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
        response_headers = [
            ("Content-Type", "application/json; charset=utf-8"),
            ("Content-Length", str(len(encoded))),
            ("Cache-Control", "no-store"),
        ]
        if headers is not None:
            response_headers.extend(headers)
        start_response(status, response_headers)
        return [encoded]
