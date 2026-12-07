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
    "postgres",
    "redis",
}
ALLOWED_DEPENDENCY_CONDITIONS = {
    "service_completed_successfully",
    "service_healthy",
    "service_started",
}
REQUIRED_CORE_SECRETS = {"DB_PASSWORD", "JWT_SECRET"}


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
