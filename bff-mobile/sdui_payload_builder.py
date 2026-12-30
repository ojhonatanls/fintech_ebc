# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from dataclasses import dataclass
import re
from typing import Mapping


_VERSION_PATTERN = re.compile(
    r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
    r"(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$"
)


@dataclass(frozen=True)
class FeatureFlag:
    key: str
    enabled: bool
    minimum_version: str = "0.0.0"
    maximum_version: str | None = None


@dataclass(frozen=True)
class ComponentSpec:
    component_id: str
    component_type: str
    properties: Mapping[str, object]
    feature_flag: str | None = None
    minimum_version: str = "0.0.0"


class SduiPayloadBuilder:
    def build(
        self,
        app_version: str,
        components: list[ComponentSpec],
        feature_flags: list[FeatureFlag],
        screen_id: str = "home",
    ) -> dict[str, object]:
        version = self._parse_version(app_version)
        if not isinstance(screen_id, str) or not screen_id.strip():
            raise ValueError("screen_id must be a non-empty string")
        flags = self._flag_map(feature_flags)
        rendered = []
        seen_ids = set()

        for component in components:
            self._validate_component(component)
            if component.component_id in seen_ids:
                raise ValueError(f"duplicate component id: {component.component_id}")
            seen_ids.add(component.component_id)
            if version < self._parse_version(component.minimum_version):
                continue
            if component.feature_flag is not None:
                flag = flags.get(component.feature_flag)
                if flag is None or not self._flag_enabled(flag, version):
                    continue
            rendered.append({
                "id": component.component_id,
                "type": component.component_type,
                "properties": self._json_value(dict(component.properties)),
            })

        return {
            "schemaVersion": 1,
            "screen": screen_id.strip(),
            "appVersion": app_version,
            "components": rendered,
        }

    def _flag_map(self, flags: list[FeatureFlag]) -> dict[str, FeatureFlag]:
        result = {}
        for flag in flags:
            if not isinstance(flag, FeatureFlag):
                raise TypeError("feature_flags must contain FeatureFlag values")
            if not isinstance(flag.key, str) or not flag.key.strip():
                raise ValueError("feature flag key must be a non-empty string")
            key = flag.key.strip()
            if key in result:
                raise ValueError(f"duplicate feature flag: {key}")
            self._parse_version(flag.minimum_version)
            if flag.maximum_version is not None:
                if self._parse_version(flag.maximum_version) < self._parse_version(flag.minimum_version):
                    raise ValueError(f"feature flag {key} has an invalid version range")
            result[key] = flag
        return result

    def _flag_enabled(self, flag: FeatureFlag, version: tuple) -> bool:
        if not flag.enabled or version < self._parse_version(flag.minimum_version):
            return False
        return flag.maximum_version is None or version <= self._parse_version(flag.maximum_version)

    def _validate_component(self, component: ComponentSpec) -> None:
        if not isinstance(component, ComponentSpec):
            raise TypeError("components must contain ComponentSpec values")
        if not isinstance(component.component_id, str) or not component.component_id.strip():
            raise ValueError("component id must be a non-empty string")
        if not isinstance(component.component_type, str) or not component.component_type.strip():
            raise ValueError("component type must be a non-empty string")
        if not isinstance(component.properties, Mapping):
            raise ValueError("component properties must be a mapping")
        self._parse_version(component.minimum_version)
        if component.feature_flag is not None and (
            not isinstance(component.feature_flag, str) or not component.feature_flag.strip()
        ):
            raise ValueError("component feature_flag must be a non-empty string")

    def _json_value(self, value: object) -> object:
        if value is None or isinstance(value, (str, bool, int, float)):
            if isinstance(value, float) and not (float("-inf") < value < float("inf")):
                raise ValueError("component properties cannot contain non-finite numbers")
            return value
        if isinstance(value, list):
            return [self._json_value(item) for item in value]
        if isinstance(value, tuple):
            return [self._json_value(item) for item in value]
        if isinstance(value, Mapping):
            if any(not isinstance(key, str) for key in value):
                raise ValueError("component property keys must be strings")
            return {key: self._json_value(item) for key, item in value.items()}
        raise ValueError(f"unsupported SDUI property type: {type(value).__name__}")

    def _parse_version(self, value: str) -> tuple:
        if not isinstance(value, str):
            raise ValueError("app versions must be strings")
        match = _VERSION_PATTERN.fullmatch(value.strip())
        if match is None:
            raise ValueError(f"invalid semantic version: {value}")
        major, minor, patch, prerelease = match.groups()
        release = (int(major), int(minor), int(patch))
        if prerelease is None:
            return release + (1, ())
        identifiers = []
        for part in prerelease.split("."):
            if not part:
                raise ValueError(f"invalid semantic version: {value}")
            if part.isdigit():
                if len(part) > 1 and part.startswith("0"):
                    raise ValueError(f"invalid semantic version: {value}")
                identifiers.append((0, int(part)))
            else:
                identifiers.append((1, part))
        return release + (0, tuple(identifiers))
