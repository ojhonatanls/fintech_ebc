from hashlib import sha256
import json
import re
import struct
from typing import Mapping

from tenant_shard_router import TenantShardRouter


_SCHEMA_VERSION = "1.0"
_MAXIMUM_BODY_BYTES = 4096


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
        tenant_id = payload.get("tenantId")
        if (
            not isinstance(tenant_id, str)
            or not tenant_id.strip()
            or tenant_id != tenant_id.strip()
            or len(tenant_id) > 128
        ):
            raise ValueError("tenantId must be canonical non-empty text")
        route = self._router.preview_route(tenant_id)
        if re.fullmatch(r"[A-Za-z0-9._-]{1,64}", route.shard_id) is None:
            raise ValueError("resolved shardId is outside the routing contract")
        if (
            isinstance(route.topology_generation, bool)
            or not isinstance(route.topology_generation, int)
            or route.topology_generation < 0
        ):
            raise ValueError("resolved topologyGeneration is invalid")
        response = {
            "schemaVersion": _SCHEMA_VERSION,
            "tenantId": route.tenant_id,
            "shardId": route.shard_id,
            "topologyGeneration": route.topology_generation,
        }
        response["decisionDigest"] = self._digest(response)
        return response

    def __call__(self, environ, start_response):
        method = environ.get("REQUEST_METHOD", "")
        path = environ.get("PATH_INFO", "")
        if method != "POST":
            return self._respond(
                start_response,
                "405 Method Not Allowed",
                {"error": "method_not_allowed"},
                [("Allow", "POST")],
            )
        if path != "/v1/tenant-routes":
            return self._respond(
                start_response,
                "404 Not Found",
                {"error": "route_not_found"},
            )
        content_type = environ.get("CONTENT_TYPE", "").split(";", 1)[0].strip()
        if content_type != "application/json":
            return self._respond(
                start_response,
                "415 Unsupported Media Type",
                {"error": "application_json_required"},
            )
        try:
            content_length = int(environ.get("CONTENT_LENGTH", "0"))
        except ValueError:
            return self._respond(
                start_response,
                "400 Bad Request",
                {"error": "invalid_content_length"},
            )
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
            payload = json.loads(body.decode("utf-8"))
            response = self.resolve(payload)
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
