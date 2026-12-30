# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import json
import subprocess
import unittest
from unittest.mock import patch

from infra.compose_preflight import (
    COMPOSE_FILE,
    ComposePreflightError,
    run_compose_config,
    validate_compose,
)


def service(ports=None, **values):
    result = dict(values)
    if ports is not None:
        result["ports"] = ports
    return result


def loopback_port(port):
    return {
        "host_ip": "127.0.0.1",
        "published": str(port),
        "target": port,
        "protocol": "tcp",
    }


def valid_compose_config():
    return {
        "services": {
            "postgres": service(
                [loopback_port(5433)],
                healthcheck={"test": ["CMD-SHELL", "pg_isready"]}),
            "kafka": service(
                [loopback_port(9092)],
                healthcheck={"test": ["CMD-SHELL", "kafka-topics.sh"]}),
            "core": service(
                depends_on={
                    "postgres": {"condition": "service_healthy"},
                    "kafka": {"condition": "service_healthy"},
                },
                environment={
                    "DB_PASSWORD": "never-display-this",
                    "JWT_SECRET": "also-never-display-this",
                }),
            "api-gateway": service(
                depends_on={
                    "core": {"condition": "service_started"},
                    "shard-router": {"condition": "service_healthy"},
                },
                environment={
                    "EBC_SHARDS_ROUTING_ENABLED": "true",
                    "EBC_SHARDS_ROUTER_URI": "http://shard-router:8090",
                }),
            "bff-mobile": service(depends_on={"core": {"condition": "service_started"}}),
            "worker-notificacao": service(
                depends_on={
                    "kafka": {"condition": "service_healthy"},
                    "mailpit": {"condition": "service_started"},
                },
                environment={
                    "KAFKA_BOOTSTRAP_SERVERS": "kafka:29092",
                    "KAFKA_CONSUMER_GROUP": "ebc-notification-worker",
                    "KAFKA_NOTIFICATION_TOPIC": "ebc-notificacoes",
                    "SMTP_AUTH": "false",
                    "SMTP_FROM": "no-reply@ebc.local",
                    "SMTP_HOST": "mailpit",
                    "SMTP_PORT": "1025",
                    "SMTP_STARTTLS": "false",
                }),
            "mailpit": service(),
            "shard-router": service(
                environment={"EBC_SHARD_NODES": "shard-primary=postgres:5432"},
                healthcheck={"test": ["CMD", "python", "-c", "health"]}),
            "web-app": service(
                [loopback_port(3000)],
                depends_on={"api-gateway": {"condition": "service_started"}}),
            "redis": service(
                [loopback_port(6379)],
                healthcheck={"test": ["CMD", "redis-cli", "ping"]}),
            "dynamodb-local": service(
                [loopback_port(8000)], profiles=["local-data"]),
            "dynamodb-init": service(
                profiles=["local-data"],
                depends_on={"dynamodb-local": {"condition": "service_started"}}),
            "session-events-worker": service(
                profiles=["local-data"],
                environment={
                    "AWS_ACCESS_KEY_ID": "local",
                    "AWS_REGION": "us-east-1",
                    "AWS_SECRET_ACCESS_KEY": "local",
                    "DYNAMODB_ENDPOINT_URL": "http://dynamodb-local:8000",
                    "DYNAMODB_SESSION_TABLE": "ebc-sessions",
                    "KAFKA_BOOTSTRAP_SERVERS": "kafka:29092",
                    "KAFKA_SESSION_GROUP": "ebc-session-state-worker",
                    "KAFKA_SESSION_TOPIC": "ebc-session-lifecycle",
                },
                depends_on={
                    "kafka": {"condition": "service_healthy"},
                    "dynamodb-init": {"condition": "service_completed_successfully"},
                }),
        }
    }


class ComposePreflightValidationTests(unittest.TestCase):
    def test_returns_service_and_loopback_port_summary_without_environment_values(self):
        result = validate_compose(valid_compose_config())

        self.assertEqual(13, result["serviceCount"])
        self.assertIn("dynamodb-local", result["services"])
        self.assertIn("session-events-worker", result["services"])
        self.assertIn("shard-router", result["services"])
        self.assertIn("worker-notificacao", result["services"])
        self.assertIn("postgres:5433/tcp", result["publishedPorts"])
        self.assertNotIn("never-display-this", json.dumps(result))
        self.assertNotIn("also-never-display-this", json.dumps(result))
        self.assertNotIn("AWS_ACCESS_KEY_ID", json.dumps(result))
        self.assertNotIn("AWS_SECRET_ACCESS_KEY", json.dumps(result))

    def test_handles_large_service_inventory(self):
        config = valid_compose_config()
        for index in range(5000):
            config["services"][f"load-worker-{index}"] = service(
                depends_on={"kafka": {"condition": "service_healthy"}})

        result = validate_compose(config)

        self.assertEqual(5013, result["serviceCount"])
        self.assertIn("load-worker-4999", result["services"])

    def test_rejects_missing_required_service(self):
        config = valid_compose_config()
        del config["services"]["dynamodb-init"]

        with self.assertRaisesRegex(ComposePreflightError, "dynamodb-init"):
            validate_compose(config)

    def test_rejects_missing_or_invalid_service_dependencies(self):
        config = valid_compose_config()
        config["services"]["core"]["depends_on"]["kafka"] = {
            "condition": "service_started"
        }
        with self.assertRaisesRegex(ComposePreflightError, "wait for kafka health"):
            validate_compose(config)

        config = valid_compose_config()
        config["services"]["api-gateway"]["depends_on"]["missing-service"] = {
            "condition": "service_healthy"
        }
        with self.assertRaisesRegex(ComposePreflightError, "depends on missing service"):
            validate_compose(config)

    def test_rejects_unhealthy_core_dependencies_and_bad_dependency_shapes(self):
        config = valid_compose_config()
        config["services"]["core"]["depends_on"] = ["postgres", "kafka"]
        with self.assertRaisesRegex(ComposePreflightError, "readiness conditions"):
            validate_compose(config)

        config = valid_compose_config()
        config["services"]["redis"]["depends_on"] = "postgres"
        with self.assertRaisesRegex(ComposePreflightError, "invalid dependencies"):
            validate_compose(config)

    def test_rejects_published_ports_not_bound_to_loopback(self):
        config = valid_compose_config()
        config["services"]["postgres"]["ports"][0]["host_ip"] = "0.0.0.0"

        with self.assertRaisesRegex(ComposePreflightError, "loopback"):
            validate_compose(config)

    def test_rejects_duplicate_host_ports_and_invalid_port_ranges(self):
        config = valid_compose_config()
        config["services"]["redis"]["ports"][0]["published"] = "5433"
        with self.assertRaisesRegex(ComposePreflightError, "duplicated"):
            validate_compose(config)

        config = valid_compose_config()
        config["services"]["redis"]["ports"][0]["published"] = "70000"
        with self.assertRaisesRegex(ComposePreflightError, "invalid host port"):
            validate_compose(config)

    def test_rejects_host_network_and_privileged_containers(self):
        config = valid_compose_config()
        config["services"]["redis"]["network_mode"] = "host"
        with self.assertRaisesRegex(ComposePreflightError, "host networking"):
            validate_compose(config)

        config = valid_compose_config()
        config["services"]["kafka"]["privileged"] = True
        with self.assertRaisesRegex(ComposePreflightError, "privileged"):
            validate_compose(config)

    def test_requires_runtime_secrets_without_returning_their_values(self):
        config = valid_compose_config()
        config["services"]["core"]["environment"]["JWT_SECRET"] = " "

        with self.assertRaisesRegex(ComposePreflightError, "JWT_SECRET"):
            validate_compose(config)

    def test_requires_local_data_profile_and_initializer_dependency(self):
        config = valid_compose_config()
        config["services"]["dynamodb-local"]["profiles"] = []

        with self.assertRaisesRegex(ComposePreflightError, "local-data profile"):
            validate_compose(config)

        config = valid_compose_config()
        config["services"]["dynamodb-init"]["depends_on"] = {}
        with self.assertRaisesRegex(ComposePreflightError, "must wait"):
            validate_compose(config)

    def test_session_worker_waits_for_ready_kafka_and_initialized_table(self):
        config = valid_compose_config()
        config["services"]["session-events-worker"]["depends_on"]["kafka"] = {
            "condition": "service_started"
        }
        with self.assertRaisesRegex(ComposePreflightError, "wait for Kafka health"):
            validate_compose(config)

        config = valid_compose_config()
        config["services"]["session-events-worker"]["depends_on"]["dynamodb-init"] = {
            "condition": "service_started"
        }
        with self.assertRaisesRegex(
                ComposePreflightError, "wait for DynamoDB initialization"):
            validate_compose(config)

    def test_session_worker_requires_local_profile_and_nonempty_runtime_configuration(self):
        config = valid_compose_config()
        config["services"]["session-events-worker"]["profiles"] = []
        with self.assertRaisesRegex(ComposePreflightError, "local-data profile"):
            validate_compose(config)

        config = valid_compose_config()
        del config["services"]["session-events-worker"]["environment"]["KAFKA_SESSION_TOPIC"]
        with self.assertRaisesRegex(ComposePreflightError, "KAFKA_SESSION_TOPIC"):
            validate_compose(config)

    def test_gateway_waits_for_router_before_enabling_financial_routing(self):
        config = valid_compose_config()
        config["services"]["api-gateway"]["depends_on"]["shard-router"] = {
            "condition": "service_started"
        }

        with self.assertRaisesRegex(ComposePreflightError, "wait for shard-router health"):
            validate_compose(config)

        config = valid_compose_config()
        config["services"]["api-gateway"]["environment"]["EBC_SHARDS_ROUTING_ENABLED"] = "false"

        with self.assertRaisesRegex(ComposePreflightError, "routing must be enabled"):
            validate_compose(config)

    def test_shard_router_requires_nodes_and_a_health_check(self):
        config = valid_compose_config()
        config["services"]["shard-router"]["environment"]["EBC_SHARD_NODES"] = " "

        with self.assertRaisesRegex(ComposePreflightError, "EBC_SHARD_NODES"):
            validate_compose(config)

        config = valid_compose_config()
        del config["services"]["shard-router"]["healthcheck"]

        with self.assertRaisesRegex(ComposePreflightError, "health check"):
            validate_compose(config)

    def test_notification_worker_waits_for_kafka_and_local_mailpit(self):
        config = valid_compose_config()
        config["services"]["worker-notificacao"]["depends_on"]["kafka"] = {
            "condition": "service_started"
        }

        with self.assertRaisesRegex(ComposePreflightError, "wait for Kafka health"):
            validate_compose(config)

        config = valid_compose_config()
        config["services"]["worker-notificacao"]["depends_on"]["mailpit"] = {
            "condition": "service_healthy"
        }

        with self.assertRaisesRegex(ComposePreflightError, "wait for Mailpit startup"):
            validate_compose(config)

    def test_notification_worker_requires_complete_internal_runtime_configuration(self):
        config = valid_compose_config()
        del config["services"]["worker-notificacao"]["environment"]["KAFKA_NOTIFICATION_TOPIC"]

        with self.assertRaisesRegex(
                ComposePreflightError, "KAFKA_NOTIFICATION_TOPIC"):
            validate_compose(config)

        config = valid_compose_config()
        config["services"]["worker-notificacao"]["environment"]["SMTP_PORT"] = "70000"

        with self.assertRaisesRegex(ComposePreflightError, "SMTP_PORT"):
            validate_compose(config)

    def test_rejects_non_object_compose_service_maps(self):
        with self.assertRaisesRegex(ComposePreflightError, "no services map"):
            validate_compose({"services": []})

        config = valid_compose_config()
        config["services"]["kafka"] = "broker"
        with self.assertRaisesRegex(ComposePreflightError, "must be an object"):
            validate_compose(config)


class ComposeCommandTests(unittest.TestCase):
    @patch("infra.compose_preflight.subprocess.run")
    def test_loads_docker_compose_json_with_project_root_as_working_directory(self, run):
        run.return_value = subprocess.CompletedProcess(
            args=["docker", "compose"], returncode=0, stdout='{"services": {}}', stderr="")

        self.assertEqual({"services": {}}, run_compose_config())
        arguments = run.call_args.kwargs
        self.assertEqual(COMPOSE_FILE.parents[1], arguments["cwd"])
        self.assertIn("--format", run.call_args.args[0])
        self.assertIn("--profile", run.call_args.args[0])

    @patch("infra.compose_preflight.subprocess.run")
    def test_surfaces_compose_configuration_failures(self, run):
        run.return_value = subprocess.CompletedProcess(
            args=["docker", "compose"],
            returncode=1,
            stdout="",
            stderr="POSTGRES_PASSWORD must be set",
        )

        with self.assertRaisesRegex(ComposePreflightError, "POSTGRES_PASSWORD"):
            run_compose_config()

    @patch("infra.compose_preflight.subprocess.run")
    def test_rejects_invalid_json_from_compose(self, run):
        run.return_value = subprocess.CompletedProcess(
            args=["docker", "compose"], returncode=0, stdout="{", stderr="")

        with self.assertRaisesRegex(ComposePreflightError, "invalid JSON"):
            run_compose_config()

    @patch("infra.compose_preflight.subprocess.run", side_effect=FileNotFoundError)
    def test_reports_missing_docker_compose(self, run):
        with self.assertRaisesRegex(ComposePreflightError, "not installed"):
            run_compose_config()
        run.assert_called_once()


if __name__ == "__main__":
    unittest.main()
