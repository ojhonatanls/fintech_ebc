# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from __future__ import annotations

from dataclasses import dataclass, field, replace
from hashlib import sha256
import json
import math
import re
from typing import Iterable, Mapping

from sdui_payload_builder import (
    ComponentSpec,
    FeatureFlag,
    SduiPayloadBuilder,
)


_KEY_PATTERN = re.compile(r"[A-Za-z][A-Za-z0-9_.:-]{0,63}\Z")
_ATTRIBUTE_PATTERN = re.compile(r"[A-Za-z][A-Za-z0-9_.-]{0,63}\Z")
_LOCALE_PATTERN = re.compile(r"[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})*\Z")
_COUNTRY_PATTERN = re.compile(r"[A-Z]{2}\Z")
_MISSING = object()


@dataclass(frozen=True)
class AudienceContext:
    customer_id: str
    platform: str
    locale: str
    country: str
    segment: str
    authenticated: bool
    attributes: Mapping[str, object] = field(default_factory=dict)
    consent_categories: tuple[str, ...] = ()


@dataclass(frozen=True)
class AudienceCondition:
    kind: str
    field: str | None = None
    operator: str | None = None
    value: object = None
    children: tuple[AudienceCondition, ...] = ()

    @classmethod
    def predicate(
        cls,
        field: str,
        operator: str,
        value: object = None,
    ) -> AudienceCondition:
        return cls("predicate", field, operator, value)

    @classmethod
    def all_of(cls, *conditions: AudienceCondition) -> AudienceCondition:
        return cls("all", children=tuple(conditions))

    @classmethod
    def any_of(cls, *conditions: AudienceCondition) -> AudienceCondition:
        return cls("any", children=tuple(conditions))

    @classmethod
    def negate(cls, condition: AudienceCondition) -> AudienceCondition:
        return cls("not", children=(condition,))


@dataclass(frozen=True)
class AudienceRule:
    rule_id: str
    condition: AudienceCondition


@dataclass(frozen=True)
class FeatureFlagPolicy:
    flag_key: str
    rollout_basis_points: int = 10_000
    rule_id: str | None = None
    included_customer_ids: tuple[str, ...] = ()
    excluded_customer_ids: tuple[str, ...] = ()


@dataclass(frozen=True)
class ComponentAudiencePolicy:
    component_id: str
    rollout_basis_points: int = 10_000
    rule_id: str | None = None
    included_customer_ids: tuple[str, ...] = ()
    excluded_customer_ids: tuple[str, ...] = ()
    required_consents: tuple[str, ...] = ()


@dataclass(frozen=True)
class ExperimentVariant:
    variant_id: str
    weight_basis_points: int


@dataclass(frozen=True)
class Experiment:
    experiment_id: str
    variants: tuple[ExperimentVariant, ...]
    enabled: bool = True
    rollout_basis_points: int = 10_000
    rule_id: str | None = None
    minimum_version: str = "0.0.0"
    maximum_version: str | None = None
    required_consent: str | None = None


class SduiAudienceEngine:
    MAXIMUM_COMPONENTS = 500
    MAXIMUM_FLAGS = 200
    MAXIMUM_RULES = 256
    MAXIMUM_EXPERIMENTS = 100
    MAXIMUM_CONDITION_DEPTH = 8
    MAXIMUM_CONDITION_NODES = 256
    MAXIMUM_ATTRIBUTES = 64
    MAXIMUM_ATTRIBUTE_ITEMS = 100
    MAXIMUM_TEXT_LENGTH = 1024
    BASIS_POINT_TOTAL = 10_000

    def __init__(
        self,
        payload_builder: SduiPayloadBuilder | None = None,
        cohort_salt: str = "ebc-mobile-sdui",
    ):
        if not isinstance(cohort_salt, str) or not cohort_salt.strip():
            raise ValueError("cohort_salt must be a non-empty string")
        if len(cohort_salt) > 256:
            raise ValueError("cohort_salt exceeds the maximum length")
        self._payload_builder = payload_builder or SduiPayloadBuilder()
        if not isinstance(self._payload_builder, SduiPayloadBuilder):
            raise TypeError("payload_builder must be a SduiPayloadBuilder")
        self._cohort_salt = cohort_salt

    def build(
        self,
        app_version: str,
        components: Iterable[ComponentSpec],
        feature_flags: Iterable[FeatureFlag],
        context: AudienceContext,
        *,
        rules: Iterable[AudienceRule] = (),
        flag_policies: Iterable[FeatureFlagPolicy] = (),
        component_policies: Iterable[ComponentAudiencePolicy] = (),
        experiments: Iterable[Experiment] = (),
        screen_id: str = "home",
    ) -> dict[str, object]:
        component_list = self._bounded_items(
            components,
            self.MAXIMUM_COMPONENTS,
            "components",
        )
        flag_list = self._bounded_items(
            feature_flags,
            self.MAXIMUM_FLAGS,
            "feature_flags",
        )
        rule_list = self._bounded_items(
            rules,
            self.MAXIMUM_RULES,
            "rules",
        )
        experiment_list = self._bounded_items(
            experiments,
            self.MAXIMUM_EXPERIMENTS,
            "experiments",
        )
        flag_policy_list = self._bounded_items(
            flag_policies,
            self.MAXIMUM_FLAGS,
            "flag_policies",
        )
        component_policy_list = self._bounded_items(
            component_policies,
            self.MAXIMUM_COMPONENTS,
            "component_policies",
        )
        normalized_context = self._normalize_context(context)
        version = self._payload_builder._parse_version(app_version)
        original_payload = self._payload_builder.build(
            app_version,
            component_list,
            flag_list,
            screen_id,
        )
        rule_map = self._rule_map(rule_list)
        flags = self._flag_map(flag_list)
        components_by_id = self._component_map(component_list)
        flag_policy_map = self._flag_policy_map(flag_policy_list, flags)
        component_policy_map = self._component_policy_map(
            component_policy_list,
            components_by_id,
        )
        normalized_experiments = self._validate_experiments(experiment_list)
        self._validate_rule_references(
            rule_map,
            flag_policy_map.values(),
            component_policy_map.values(),
            normalized_experiments,
        )

        eligible_components = []
        component_ids = {
            rendered["id"]
            for rendered in original_payload["components"]
        }
        for component in component_list:
            if component.component_id not in component_ids:
                continue
            policy = component_policy_map.get(component.component_id)
            if policy is not None and not self._policy_matches(
                normalized_context,
                policy.rollout_basis_points,
                f"component:{policy.component_id}",
                policy.rule_id,
                policy.included_customer_ids,
                policy.excluded_customer_ids,
                policy.required_consents,
                rule_map,
            ):
                continue
            eligible_components.append(component)

        contextual_flags = []
        for flag in flag_list:
            policy = flag_policy_map.get(flag.key.strip())
            enabled = flag.enabled
            if policy is not None:
                enabled = enabled and self._policy_matches(
                    normalized_context,
                    policy.rollout_basis_points,
                    f"flag:{policy.flag_key}",
                    policy.rule_id,
                    policy.included_customer_ids,
                    policy.excluded_customer_ids,
                    (),
                    rule_map,
                )
            contextual_flags.append(replace(flag, enabled=enabled))

        payload = self._payload_builder.build(
            app_version,
            eligible_components,
            contextual_flags,
            screen_id,
        )
        experiment_assignments = self._assign_experiments(
            normalized_context,
            normalized_experiments,
            rule_map,
            version,
        )
        decision_digest = self._decision_digest(
            payload["screen"],
            payload["appVersion"],
            payload["components"],
            experiment_assignments,
        )
        return {
            **payload,
            "experiments": experiment_assignments,
            "decisionDigest": decision_digest,
        }

    def _bounded_items(
        self,
        values: Iterable[object],
        maximum: int,
        field_name: str,
    ) -> tuple[object, ...]:
        if values is None:
            raise ValueError(f"{field_name} are required")
        try:
            items = tuple(values)
        except TypeError:
            raise TypeError(f"{field_name} must be iterable") from None
        if len(items) > maximum:
            raise ValueError(f"{field_name} exceed the maximum supported count")
        return items

    def _normalize_context(self, context: AudienceContext) -> AudienceContext:
        if not isinstance(context, AudienceContext):
            raise TypeError("context must be an AudienceContext")
        customer_id = self._bounded_text(context.customer_id, "customer_id", 128)
        platform = self._bounded_text(context.platform, "platform", 16).lower()
        if platform not in {"android", "ios", "web"}:
            raise ValueError("platform must be android, ios, or web")
        locale = self._bounded_text(context.locale, "locale", 32)
        if _LOCALE_PATTERN.fullmatch(locale) is None:
            raise ValueError("locale must be a canonical language tag")
        country = self._bounded_text(context.country, "country", 2).upper()
        if _COUNTRY_PATTERN.fullmatch(country) is None:
            raise ValueError("country must contain two letters")
        segment = self._bounded_text(context.segment, "segment", 64)
        if _KEY_PATTERN.fullmatch(segment) is None:
            raise ValueError("segment must be a canonical identifier")
        if not isinstance(context.authenticated, bool):
            raise ValueError("authenticated must be boolean")
        attributes = self._normalize_attributes(context.attributes)
        consents = self._normalize_consents(context.consent_categories)
        return AudienceContext(
            customer_id,
            platform,
            locale,
            country,
            segment,
            context.authenticated,
            attributes,
            consents,
        )

    def _normalize_attributes(
        self,
        attributes: Mapping[str, object],
    ) -> dict[str, object]:
        if not isinstance(attributes, Mapping):
            raise ValueError("attributes must be a mapping")
        if len(attributes) > self.MAXIMUM_ATTRIBUTES:
            raise ValueError("attributes exceed the maximum supported count")
        normalized = {}
        for key, value in attributes.items():
            if (
                not isinstance(key, str)
                or _ATTRIBUTE_PATTERN.fullmatch(key) is None
            ):
                raise ValueError("attribute keys must be canonical identifiers")
            normalized[key] = self._normalize_attribute_value(value, key)
        return normalized

    def _normalize_attribute_value(self, value: object, key: str) -> object:
        if value is None or isinstance(value, (str, bool, int, float)):
            self._validate_scalar(value, f"attribute {key}")
            return value
        if isinstance(value, (list, tuple)):
            if len(value) > self.MAXIMUM_ATTRIBUTE_ITEMS:
                raise ValueError(f"attribute {key} has too many values")
            normalized = []
            for item in value:
                if item is None or isinstance(item, (str, bool, int, float)):
                    self._validate_scalar(item, f"attribute {key}")
                    normalized.append(item)
                else:
                    raise ValueError(f"attribute {key} contains a non-scalar value")
            return tuple(normalized)
        raise ValueError(f"attribute {key} must contain scalar values")

    def _validate_scalar(self, value: object, field_name: str) -> None:
        if isinstance(value, str) and len(value) > self.MAXIMUM_TEXT_LENGTH:
            raise ValueError(f"{field_name} exceeds the maximum text length")
        if isinstance(value, float) and not math.isfinite(value):
            raise ValueError(f"{field_name} must be finite")
        if isinstance(value, int) and not isinstance(value, bool):
            if value < -(2 ** 63) or value > 2 ** 63 - 1:
                raise ValueError(f"{field_name} is outside the supported integer range")

    def _normalize_consents(self, values: tuple[str, ...]) -> tuple[str, ...]:
        if not isinstance(values, (tuple, list)):
            raise ValueError("consent_categories must be a list or tuple")
        if len(values) > 64:
            raise ValueError("consent_categories exceed the maximum supported count")
        normalized = []
        seen = set()
        for value in values:
            category = self._bounded_text(value, "consent category", 64)
            if _KEY_PATTERN.fullmatch(category) is None:
                raise ValueError("consent categories must be canonical identifiers")
            if category in seen:
                raise ValueError("consent categories must be unique")
            normalized.append(category)
            seen.add(category)
        return tuple(sorted(normalized))

    def _bounded_text(self, value: object, field_name: str, maximum: int) -> str:
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"{field_name} must be a non-empty string")
        normalized = value.strip()
        if len(normalized) > maximum:
            raise ValueError(f"{field_name} exceeds the maximum length")
        return normalized

    def _rule_map(
        self,
        rules: tuple[object, ...],
    ) -> dict[str, AudienceRule]:
        result = {}
        for rule in rules:
            if not isinstance(rule, AudienceRule):
                raise TypeError("rules must contain AudienceRule values")
            rule_id = self._canonical_key(rule.rule_id, "rule_id")
            if rule_id in result:
                raise ValueError(f"duplicate audience rule: {rule_id}")
            self._validate_condition(rule.condition)
            result[rule_id] = AudienceRule(rule_id, rule.condition)
        return result

    def _validate_condition(self, condition: AudienceCondition) -> None:
        visited = [0]
        self._validate_condition_node(condition, 1, visited)

    def _validate_condition_node(
        self,
        condition: AudienceCondition,
        depth: int,
        visited: list[int],
    ) -> None:
        visited[0] += 1
        if depth > self.MAXIMUM_CONDITION_DEPTH:
            raise ValueError("audience condition exceeds the maximum depth")
        if visited[0] > self.MAXIMUM_CONDITION_NODES:
            raise ValueError("audience condition exceeds the maximum node count")
        if not isinstance(condition, AudienceCondition):
            raise TypeError("audience conditions must be AudienceCondition values")
        if condition.kind in {"all", "any"}:
            if not condition.children:
                raise ValueError(f"{condition.kind} conditions require child conditions")
            if condition.field is not None or condition.operator is not None:
                raise ValueError("condition groups cannot define predicate fields")
            for child in condition.children:
                self._validate_condition_node(child, depth + 1, visited)
            return
        if condition.kind == "not":
            if len(condition.children) != 1:
                raise ValueError("not conditions require exactly one child")
            if condition.field is not None or condition.operator is not None:
                raise ValueError("not conditions cannot define predicate fields")
            self._validate_condition_node(condition.children[0], depth + 1, visited)
            return
        if condition.kind != "predicate":
            raise ValueError("audience condition kind is unsupported")
        if condition.children:
            raise ValueError("predicates cannot contain child conditions")
        if not isinstance(condition.field, str) or not condition.field:
            raise ValueError("predicate field must be non-empty text")
        self._validate_field(condition.field)
        self._validate_operator(condition.operator, condition.value)

    def _validate_field(self, field_name: str) -> None:
        if field_name in {
            "customerId",
            "platform",
            "locale",
            "country",
            "segment",
            "authenticated",
        }:
            return
        if field_name.startswith("attributes."):
            attribute = field_name[len("attributes."):]
            if _ATTRIBUTE_PATTERN.fullmatch(attribute) is not None:
                return
        if field_name.startswith("consent."):
            category = field_name[len("consent."):]
            if _KEY_PATTERN.fullmatch(category) is not None:
                return
        raise ValueError(f"audience field is unsupported: {field_name}")

    def _validate_operator(self, operator: str | None, value: object) -> None:
        if operator == "exists":
            if not isinstance(value, bool):
                raise ValueError("exists operator requires a boolean value")
            return
        if operator in {"eq", "ne", "contains", "starts_with", "ends_with"}:
            self._validate_scalar(value, "audience predicate")
            if value is None:
                raise ValueError("audience predicate value must not be null")
            if operator in {"starts_with", "ends_with"} and not isinstance(value, str):
                raise ValueError(f"{operator} requires a text value")
            return
        if operator in {"in", "not_in"}:
            if not isinstance(value, (list, tuple)) or not value:
                raise ValueError(f"{operator} requires a non-empty value list")
            if len(value) > self.MAXIMUM_ATTRIBUTE_ITEMS:
                raise ValueError("audience predicate value list is too large")
            for item in value:
                self._validate_scalar(item, "audience predicate")
                if item is None:
                    raise ValueError("audience predicate values must not be null")
            return
        if operator in {"gt", "gte", "lt", "lte"}:
            if isinstance(value, bool) or not isinstance(value, (int, float)):
                raise ValueError(f"{operator} requires a numeric value")
            self._validate_scalar(value, "audience predicate")
            return
        raise ValueError("audience predicate operator is unsupported")

    def _flag_map(
        self,
        flags: tuple[object, ...],
    ) -> dict[str, FeatureFlag]:
        result = {}
        for flag in flags:
            if not isinstance(flag, FeatureFlag):
                raise TypeError("feature_flags must contain FeatureFlag values")
            key = self._canonical_key(flag.key, "feature flag key")
            if flag.key != key:
                raise ValueError("feature flag keys must be canonical")
            if not isinstance(flag.enabled, bool):
                raise ValueError("feature flag enabled must be boolean")
            if key in result:
                raise ValueError(f"duplicate feature flag: {key}")
            result[key] = flag
        return result

    def _component_map(
        self,
        components: tuple[object, ...],
    ) -> dict[str, ComponentSpec]:
        result = {}
        for component in components:
            if not isinstance(component, ComponentSpec):
                raise TypeError("components must contain ComponentSpec values")
            component_id = self._canonical_key(
                component.component_id,
                "component_id",
            )
            if component.component_id != component_id:
                raise ValueError("component identifiers must be canonical")
            if component_id in result:
                raise ValueError(f"duplicate component id: {component_id}")
            result[component_id] = component
        return result

    def _flag_policy_map(
        self,
        policies: tuple[object, ...],
        flags: Mapping[str, FeatureFlag],
    ) -> dict[str, FeatureFlagPolicy]:
        result = {}
        for policy in policies:
            if not isinstance(policy, FeatureFlagPolicy):
                raise TypeError("flag_policies must contain FeatureFlagPolicy values")
            key = self._canonical_key(policy.flag_key, "flag_key")
            if key not in flags:
                raise ValueError(f"policy references an unknown feature flag: {key}")
            if key in result:
                raise ValueError(f"duplicate feature flag policy: {key}")
            self._validate_policy_values(
                policy.rollout_basis_points,
                policy.included_customer_ids,
                policy.excluded_customer_ids,
            )
            result[key] = replace(
                policy,
                flag_key=key,
                rule_id=None
                if policy.rule_id is None
                else self._canonical_key(policy.rule_id, "rule_id"),
                included_customer_ids=self._customer_ids(
                    policy.included_customer_ids,
                    "included_customer_ids",
                ),
                excluded_customer_ids=self._customer_ids(
                    policy.excluded_customer_ids,
                    "excluded_customer_ids",
                ),
            )
        return result

    def _component_policy_map(
        self,
        policies: tuple[object, ...],
        components: Mapping[str, ComponentSpec],
    ) -> dict[str, ComponentAudiencePolicy]:
        result = {}
        for policy in policies:
            if not isinstance(policy, ComponentAudiencePolicy):
                raise TypeError(
                    "component_policies must contain ComponentAudiencePolicy values"
                )
            key = self._canonical_key(policy.component_id, "component_id")
            if key not in components:
                raise ValueError(f"policy references an unknown component: {key}")
            if key in result:
                raise ValueError(f"duplicate component audience policy: {key}")
            self._validate_policy_values(
                policy.rollout_basis_points,
                policy.included_customer_ids,
                policy.excluded_customer_ids,
            )
            required_consents = self._normalize_consents(
                policy.required_consents
            )
            result[key] = replace(
                policy,
                component_id=key,
                rule_id=None
                if policy.rule_id is None
                else self._canonical_key(policy.rule_id, "rule_id"),
                included_customer_ids=self._customer_ids(
                    policy.included_customer_ids,
                    "included_customer_ids",
                ),
                excluded_customer_ids=self._customer_ids(
                    policy.excluded_customer_ids,
                    "excluded_customer_ids",
                ),
                required_consents=required_consents,
            )
        return result

    def _validate_policy_values(
        self,
        rollout_basis_points: int,
        included_customer_ids: tuple[str, ...],
        excluded_customer_ids: tuple[str, ...],
    ) -> None:
        self._validate_basis_points(rollout_basis_points, "rollout_basis_points")
        included = self._customer_ids(
            included_customer_ids,
            "included_customer_ids",
        )
        excluded = self._customer_ids(
            excluded_customer_ids,
            "excluded_customer_ids",
        )
        if set(included) & set(excluded):
            raise ValueError("customer identifiers cannot be both included and excluded")

    def _customer_ids(
        self,
        values: tuple[str, ...],
        field_name: str,
    ) -> tuple[str, ...]:
        if not isinstance(values, (tuple, list)):
            raise ValueError(f"{field_name} must be a list or tuple")
        if len(values) > 10_000:
            raise ValueError(f"{field_name} exceeds the maximum supported count")
        result = []
        seen = set()
        for value in values:
            customer_id = self._bounded_text(value, field_name, 128)
            if customer_id != value:
                raise ValueError(f"{field_name} values must be canonical")
            if customer_id in seen:
                raise ValueError(f"{field_name} values must be unique")
            seen.add(customer_id)
            result.append(customer_id)
        return tuple(result)

    def _validate_basis_points(self, value: int, field_name: str) -> None:
        if (
            isinstance(value, bool)
            or not isinstance(value, int)
            or value < 0
            or value > self.BASIS_POINT_TOTAL
        ):
            raise ValueError(
                f"{field_name} must be an integer from zero to {self.BASIS_POINT_TOTAL}"
            )

    def _validate_rule_references(
        self,
        rules: Mapping[str, AudienceRule],
        flag_policies: Iterable[FeatureFlagPolicy],
        component_policies: Iterable[ComponentAudiencePolicy],
        experiments: Iterable[Experiment],
    ) -> None:
        references = []
        references.extend(policy.rule_id for policy in flag_policies)
        references.extend(policy.rule_id for policy in component_policies)
        references.extend(experiment.rule_id for experiment in experiments)
        for rule_id in references:
            if rule_id is None:
                continue
            canonical = self._canonical_key(rule_id, "rule_id")
            if canonical not in rules:
                raise ValueError(f"policy references an unknown audience rule: {canonical}")

    def _validate_experiments(
        self,
        experiments: tuple[object, ...],
    ) -> tuple[Experiment, ...]:
        result = []
        seen = set()
        for experiment in experiments:
            if not isinstance(experiment, Experiment):
                raise TypeError("experiments must contain Experiment values")
            key = self._canonical_key(experiment.experiment_id, "experiment_id")
            if key in seen:
                raise ValueError(f"duplicate experiment: {key}")
            seen.add(key)
            if not isinstance(experiment.enabled, bool):
                raise ValueError("experiment enabled must be boolean")
            self._validate_basis_points(
                experiment.rollout_basis_points,
                "experiment rollout_basis_points",
            )
            variants = self._validate_variants(experiment.variants)
            minimum = self._payload_builder._parse_version(
                experiment.minimum_version
            )
            if experiment.maximum_version is not None:
                maximum = self._payload_builder._parse_version(
                    experiment.maximum_version
                )
                if maximum < minimum:
                    raise ValueError(f"experiment {key} has an invalid version range")
            required_consent = experiment.required_consent
            if required_consent is not None:
                required_consent = self._canonical_key(
                    required_consent,
                    "required_consent",
                )
            result.append(replace(
                experiment,
                experiment_id=key,
                variants=variants,
                rule_id=None
                if experiment.rule_id is None
                else self._canonical_key(experiment.rule_id, "rule_id"),
                required_consent=required_consent,
            ))
        return tuple(result)

    def _validate_variants(
        self,
        variants: tuple[ExperimentVariant, ...],
    ) -> tuple[ExperimentVariant, ...]:
        if not isinstance(variants, (tuple, list)) or not variants:
            raise ValueError("experiments require at least one variant")
        if len(variants) > 20:
            raise ValueError("experiments support at most twenty variants")
        result = []
        seen = set()
        total = 0
        for variant in variants:
            if not isinstance(variant, ExperimentVariant):
                raise TypeError("experiment variants must be ExperimentVariant values")
            key = self._canonical_key(variant.variant_id, "variant_id")
            if key in seen:
                raise ValueError(f"duplicate experiment variant: {key}")
            seen.add(key)
            self._validate_basis_points(
                variant.weight_basis_points,
                "variant weight_basis_points",
            )
            if variant.weight_basis_points == 0:
                raise ValueError("experiment variant weights must be positive")
            total += variant.weight_basis_points
            result.append(replace(variant, variant_id=key))
        if total != self.BASIS_POINT_TOTAL:
            raise ValueError("experiment variant weights must total 10000 basis points")
        return tuple(result)

    def _policy_matches(
        self,
        context: AudienceContext,
        rollout_basis_points: int,
        cohort_key: str,
        rule_id: str | None,
        included_customer_ids: tuple[str, ...],
        excluded_customer_ids: tuple[str, ...],
        required_consents: tuple[str, ...],
        rules: Mapping[str, AudienceRule],
    ) -> bool:
        if context.customer_id in excluded_customer_ids:
            return False
        included = context.customer_id in included_customer_ids
        if included_customer_ids and not included:
            return False
        if any(consent not in context.consent_categories for consent in required_consents):
            return False
        if rule_id is not None and not self._evaluate(
            rules[rule_id].condition,
            context,
        ):
            return False
        if included:
            return True
        return self._bucket("rollout", cohort_key, context.customer_id) < (
            rollout_basis_points
        )

    def _evaluate(
        self,
        condition: AudienceCondition,
        context: AudienceContext,
    ) -> bool:
        if condition.kind == "all":
            return all(self._evaluate(child, context) for child in condition.children)
        if condition.kind == "any":
            return any(self._evaluate(child, context) for child in condition.children)
        if condition.kind == "not":
            return not self._evaluate(condition.children[0], context)
        actual = self._resolve_field(condition.field, context)
        return self._evaluate_predicate(
            actual,
            condition.operator,
            condition.value,
        )

    def _resolve_field(
        self,
        field_name: str,
        context: AudienceContext,
    ) -> object:
        fields = {
            "customerId": context.customer_id,
            "platform": context.platform,
            "locale": context.locale,
            "country": context.country,
            "segment": context.segment,
            "authenticated": context.authenticated,
        }
        if field_name in fields:
            return fields[field_name]
        if field_name.startswith("attributes."):
            return context.attributes.get(
                field_name[len("attributes."):],
                _MISSING,
            )
        category = field_name[len("consent."):]
        return category in context.consent_categories

    def _evaluate_predicate(
        self,
        actual: object,
        operator: str,
        expected: object,
    ) -> bool:
        if operator == "exists":
            return (actual is not _MISSING) is expected
        if actual is _MISSING:
            return operator == "ne" or operator == "not_in"
        if operator == "eq":
            return self._same_value(actual, expected)
        if operator == "ne":
            return not self._same_value(actual, expected)
        if operator == "in":
            return any(self._same_value(actual, item) for item in expected)
        if operator == "not_in":
            return not any(self._same_value(actual, item) for item in expected)
        if operator == "contains":
            if isinstance(actual, str):
                return isinstance(expected, str) and expected in actual
            if isinstance(actual, (tuple, list)):
                return any(self._same_value(actual_item, expected) for actual_item in actual)
            return False
        if operator == "starts_with":
            return isinstance(actual, str) and actual.startswith(expected)
        if operator == "ends_with":
            return isinstance(actual, str) and actual.endswith(expected)
        if isinstance(actual, bool) or not isinstance(actual, (int, float)):
            return False
        if operator in {"gt", "gte", "lt", "lte"} and not math.isfinite(float(actual)):
            return False
        if operator == "gt":
            return actual > expected
        if operator == "gte":
            return actual >= expected
        if operator == "lt":
            return actual < expected
        if operator == "lte":
            return actual <= expected
        return False

    def _same_value(self, left: object, right: object) -> bool:
        if isinstance(left, bool) or isinstance(right, bool):
            return isinstance(left, bool) and isinstance(right, bool) and left is right
        if isinstance(left, (int, float)) and isinstance(right, (int, float)):
            return math.isfinite(float(left)) and math.isfinite(float(right)) and left == right
        return type(left) is type(right) and left == right

    def _assign_experiments(
        self,
        context: AudienceContext,
        experiments: tuple[Experiment, ...],
        rules: Mapping[str, AudienceRule],
        version: tuple,
    ) -> dict[str, str]:
        assignments = {}
        for experiment in experiments:
            if not experiment.enabled:
                continue
            minimum = self._payload_builder._parse_version(
                experiment.minimum_version
            )
            if version < minimum:
                continue
            if experiment.maximum_version is not None:
                maximum = self._payload_builder._parse_version(
                    experiment.maximum_version
                )
                if version > maximum:
                    continue
            if experiment.required_consent is not None and (
                experiment.required_consent not in context.consent_categories
            ):
                continue
            if experiment.rule_id is not None and not self._evaluate(
                rules[experiment.rule_id].condition,
                context,
            ):
                continue
            bucket = self._bucket(
                "experiment",
                experiment.experiment_id,
                context.customer_id,
            )
            if bucket >= experiment.rollout_basis_points:
                continue
            assignments[experiment.experiment_id] = self._variant_for_bucket(
                experiment.variants,
                bucket,
                experiment.rollout_basis_points,
            )
        return dict(sorted(assignments.items()))

    def _variant_for_bucket(
        self,
        variants: tuple[ExperimentVariant, ...],
        rollout_bucket: int,
        rollout_basis_points: int,
    ) -> str:
        if rollout_basis_points <= 0:
            raise ValueError("rollout_basis_points must be positive for assignment")
        variant_bucket = rollout_bucket * self.BASIS_POINT_TOTAL // rollout_basis_points
        cumulative = 0
        for variant in variants:
            cumulative += variant.weight_basis_points
            if variant_bucket < cumulative:
                return variant.variant_id
        return variants[-1].variant_id

    def _bucket(self, domain: str, key: str, customer_id: str) -> int:
        material = "\0".join((
            self._cohort_salt,
            domain,
            key,
            customer_id,
        )).encode("utf-8")
        return int.from_bytes(sha256(material).digest()[:8], "big") % (
            self.BASIS_POINT_TOTAL
        )

    def _decision_digest(
        self,
        screen_id: str,
        app_version: str,
        components: list[dict[str, object]],
        experiments: Mapping[str, str],
    ) -> str:
        canonical = json.dumps(
            {
                "appVersion": app_version,
                "components": components,
                "experiments": dict(experiments),
                "screen": screen_id,
                "schemaVersion": 1,
            },
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        )
        return sha256(canonical.encode("utf-8")).hexdigest()

    def _canonical_key(self, value: object, field_name: str) -> str:
        key = self._bounded_text(value, field_name, 64)
        if _KEY_PATTERN.fullmatch(key) is None:
            raise ValueError(f"{field_name} must be a canonical identifier")
        return key
