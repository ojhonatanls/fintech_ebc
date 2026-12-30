# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import json
import subprocess
import sys
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
COMPOSE_FILE = ROOT / "infra" / "docker-compose.yml"
REQUIRED_SERVICES = {
    "api-gateway",
    "core",
    "dynamodb-init",
    "dynamodb-local",
    "kafka",
    "mailpit",
    "postgres",
    "redis",
    "shard-router",
    "session-events-worker",
    "worker-notificacao",
}
ALLOWED_DEPENDENCY_CONDITIONS = {
    "service_completed_successfully",
    "service_healthy",
    "service_started",
}
REQUIRED_CORE_SECRETS = {"DB_PASSWORD", "JWT_SECRET"}
REQUIRED_SESSION_WORKER_ENV = {
    "AWS_ACCESS_KEY_ID",
    "AWS_REGION",
    "AWS_SECRET_ACCESS_KEY",
    "DYNAMODB_ENDPOINT_URL",
    "DYNAMODB_SESSION_TABLE",
    "KAFKA_BOOTSTRAP_SERVERS",
    "KAFKA_SESSION_GROUP",
    "KAFKA_SESSION_TOPIC",
}
REQUIRED_NOTIFICATION_WORKER_ENV = {
    "KAFKA_BOOTSTRAP_SERVERS",
    "KAFKA_CONSUMER_GROUP",
    "KAFKA_NOTIFICATION_TOPIC",
    "SMTP_AUTH",
    "SMTP_FROM",
    "SMTP_HOST",
    "SMTP_PORT",
    "SMTP_STARTTLS",
}


class ComposePreflightError(RuntimeError):
    pass


def validate_compose(config: dict[str, Any]) -> dict[str, Any]:
    services = config.get("services")
    if not isinstance(services, dict):
        raise ComposePreflightError("Compose configuration has no services map")

    missing_services = REQUIRED_SERVICES.difference(services)
    if missing_services:
        raise ComposePreflightError(
            "Required services are missing: " + ", ".join(sorted(missing_services)))

    _validate_dependencies(services)
    _validate_security_settings(services)
    published_ports = _validate_ports(services)
    _validate_core_secrets(services)
    _validate_local_data_profile(services)
    _validate_session_worker(services)
    _validate_shard_routing(services)
    _validate_notification_worker(services)

    return {
        "serviceCount": len(services),
        "services": sorted(services),
        "publishedPorts": sorted(published_ports),
    }


def run_compose_config() -> dict[str, Any]:
    command = [
        "docker",
        "compose",
        "--profile",
        "local-data",
        "-f",
        str(COMPOSE_FILE),
        "config",
        "--format",
        "json",
    ]
    try:
        result = subprocess.run(
            command,
            cwd=ROOT,
            capture_output=True,
            check=False,
            text=True,
        )
    except FileNotFoundError as error:
        raise ComposePreflightError("Docker Compose is not installed or not on PATH") from error
    if result.returncode != 0:
        detail = result.stderr.strip()
        raise ComposePreflightError(detail or "Docker Compose could not render the configuration")
    try:
        config = json.loads(result.stdout)
    except json.JSONDecodeError as error:
        raise ComposePreflightError("Docker Compose returned invalid JSON") from error
    if not isinstance(config, dict):
        raise ComposePreflightError("Docker Compose configuration must be a JSON object")
    return config


def _validate_dependencies(services: dict[str, Any]) -> None:
    for service_name, service in services.items():
        if not isinstance(service, dict):
            raise ComposePreflightError(f"Service {service_name} must be an object")
        dependencies = service.get("depends_on", {})
        if isinstance(dependencies, list):
            dependency_names = dependencies
            dependency_conditions = {}
        elif isinstance(dependencies, dict):
            dependency_names = list(dependencies)
            dependency_conditions = dependencies
        else:
            raise ComposePreflightError(f"Service {service_name} has invalid dependencies")
        for dependency_name in dependency_names:
            if dependency_name not in services:
                raise ComposePreflightError(
                    f"Service {service_name} depends on missing service {dependency_name}")
            requirement = dependency_conditions.get(dependency_name)
            if isinstance(requirement, dict):
                condition = requirement.get("condition", "service_started")
                if condition not in ALLOWED_DEPENDENCY_CONDITIONS:
                    raise ComposePreflightError(
                        f"Service {service_name} has unsupported dependency condition")

    core_dependencies = services["core"].get("depends_on", {})
    if not isinstance(core_dependencies, dict):
        raise ComposePreflightError("Core dependencies must declare readiness conditions")
    for dependency in ("postgres", "kafka"):
        requirement = core_dependencies.get(dependency)
        if not isinstance(requirement, dict):
            raise ComposePreflightError(f"Core must wait for {dependency} health")
        if requirement.get("condition") != "service_healthy":
            raise ComposePreflightError(f"Core must wait for {dependency} health")


def _validate_security_settings(services: dict[str, Any]) -> None:
    for service_name, service in services.items():
        if service.get("privileged") is True:
            raise ComposePreflightError(f"Service {service_name} cannot run privileged")
        if service.get("network_mode") == "host":
            raise ComposePreflightError(f"Service {service_name} cannot use host networking")


def _validate_ports(services: dict[str, Any]) -> list[str]:
    ports_seen = set()
    published_ports = []
    for service_name, service in services.items():
        for port in service.get("ports", []):
            if not isinstance(port, dict):
                raise ComposePreflightError(
                    f"Service {service_name} has an unresolved port mapping")
            host_ip = port.get("host_ip")
            published = str(port.get("published", ""))
            protocol = port.get("protocol", "tcp")
            if host_ip != "127.0.0.1":
                raise ComposePreflightError(
                    f"Published port for {service_name} must bind to loopback")
            if not published.isdigit() or not 1 <= int(published) <= 65535:
                raise ComposePreflightError(f"Service {service_name} has an invalid host port")
            if protocol not in {"tcp", "udp"}:
                raise ComposePreflightError(f"Service {service_name} has an invalid port protocol")
            port_key = (host_ip, published, protocol)
            if port_key in ports_seen:
                raise ComposePreflightError(f"Host port {published}/{protocol} is duplicated")
            ports_seen.add(port_key)
            published_ports.append(f"{service_name}:{published}/{protocol}")
    return published_ports


def _validate_core_secrets(services: dict[str, Any]) -> None:
    environment = services["core"].get("environment", {})
    if not isinstance(environment, dict):
        raise ComposePreflightError("Core environment must be a key-value map")
    for name in REQUIRED_CORE_SECRETS:
        value = environment.get(name)
        if not isinstance(value, str) or not value.strip():
            raise ComposePreflightError(f"Core requires a nonempty {name} value")


def _validate_local_data_profile(services: dict[str, Any]) -> None:
    for name in ("dynamodb-local", "dynamodb-init"):
        profiles = services[name].get("profiles", [])
        if "local-data" not in profiles:
            raise ComposePreflightError(f"Service {name} must use the local-data profile")
    dependencies = services["dynamodb-init"].get("depends_on", {})
    requirement = dependencies.get("dynamodb-local") if isinstance(dependencies, dict) else None
    if not isinstance(requirement, dict) or requirement.get("condition") != "service_started":
        raise ComposePreflightError("DynamoDB initializer must wait for DynamoDB Local")


def _validate_session_worker(services: dict[str, Any]) -> None:
    worker = services["session-events-worker"]
    if "local-data" not in worker.get("profiles", []):
        raise ComposePreflightError("Session worker must use the local-data profile")
    environment = worker.get("environment", {})
    if not isinstance(environment, dict):
        raise ComposePreflightError("Session worker environment must be a key-value map")
    missing = {
        name for name in REQUIRED_SESSION_WORKER_ENV
        if not isinstance(environment.get(name), str)
        or not environment[name].strip()
    }
    if missing:
        raise ComposePreflightError(
            "Session worker is missing configuration: " + ", ".join(sorted(missing)))
    if environment["KAFKA_BOOTSTRAP_SERVERS"] != "kafka:29092":
        raise ComposePreflightError("Session worker must use the internal Kafka listener")
    if environment["DYNAMODB_ENDPOINT_URL"] != "http://dynamodb-local:8000":
        raise ComposePreflightError("Session worker must use the local DynamoDB endpoint")
    dependencies = worker.get("depends_on", {})
    if not isinstance(dependencies, dict):
        raise ComposePreflightError("Session worker dependencies must declare readiness")
    kafka = dependencies.get("kafka")
    initializer = dependencies.get("dynamodb-init")
    if not isinstance(kafka, dict) or kafka.get("condition") != "service_healthy":
        raise ComposePreflightError("Session worker must wait for Kafka health")
    if (
        not isinstance(initializer, dict)
        or initializer.get("condition") != "service_completed_successfully"
    ):
        raise ComposePreflightError("Session worker must wait for DynamoDB initialization")


def _validate_shard_routing(services: dict[str, Any]) -> None:
    gateway = services["api-gateway"]
    environment = gateway.get("environment", {})
    if not isinstance(environment, dict):
        raise ComposePreflightError("API Gateway environment must be a key-value map")
    if environment.get("EBC_SHARDS_ROUTING_ENABLED") != "true":
        raise ComposePreflightError("API Gateway shard routing must be enabled")
    if environment.get("EBC_SHARDS_ROUTER_URI") != "http://shard-router:8090":
        raise ComposePreflightError("API Gateway must use the internal shard-router endpoint")
    dependencies = gateway.get("depends_on", {})
    router = dependencies.get("shard-router") if isinstance(dependencies, dict) else None
    if not isinstance(router, dict) or router.get("condition") != "service_healthy":
        raise ComposePreflightError("API Gateway must wait for shard-router health")
    shard_router = services["shard-router"]
    router_environment = shard_router.get("environment", {})
    if not isinstance(router_environment, dict):
        raise ComposePreflightError("Shard router environment must be a key-value map")
    node_config = router_environment.get("EBC_SHARD_NODES")
    if not isinstance(node_config, str) or not node_config.strip():
        raise ComposePreflightError("Shard router requires EBC_SHARD_NODES")
    healthcheck = shard_router.get("healthcheck")
    if not isinstance(healthcheck, dict) or not healthcheck.get("test"):
        raise ComposePreflightError("Shard router requires a health check")


def _validate_notification_worker(services: dict[str, Any]) -> None:
    worker = services["worker-notificacao"]
    environment = worker.get("environment", {})
    if not isinstance(environment, dict):
        raise ComposePreflightError("Notification worker environment must be a key-value map")
    missing = {
        name for name in REQUIRED_NOTIFICATION_WORKER_ENV
        if not isinstance(environment.get(name), str)
        or not environment[name].strip()
    }
    if missing:
        raise ComposePreflightError(
            "Notification worker is missing configuration: " + ", ".join(sorted(missing)))
    if environment["KAFKA_BOOTSTRAP_SERVERS"] != "kafka:29092":
        raise ComposePreflightError("Notification worker must use the internal Kafka listener")
    if environment["SMTP_HOST"] != "mailpit":
        raise ComposePreflightError("Notification worker must use the local Mailpit service")
    try:
        smtp_port = int(environment["SMTP_PORT"])
    except ValueError:
        raise ComposePreflightError("Notification worker SMTP_PORT must be a valid port") from None
    if not 1 <= smtp_port <= 65535:
        raise ComposePreflightError("Notification worker SMTP_PORT must be a valid port")
    dependencies = worker.get("depends_on", {})
    if not isinstance(dependencies, dict):
        raise ComposePreflightError("Notification worker dependencies must declare readiness")
    kafka = dependencies.get("kafka")
    mailpit = dependencies.get("mailpit")
    if not isinstance(kafka, dict) or kafka.get("condition") != "service_healthy":
        raise ComposePreflightError("Notification worker must wait for Kafka health")
    if not isinstance(mailpit, dict) or mailpit.get("condition") != "service_started":
        raise ComposePreflightError("Notification worker must wait for Mailpit startup")


def main() -> int:
    try:
        result = validate_compose(run_compose_config())
    except ComposePreflightError as error:
        print(str(error), file=sys.stderr)
        return 1
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
