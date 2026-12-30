# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

from dataclasses import dataclass
from datetime import datetime
from decimal import Decimal, InvalidOperation
from enum import Enum
from math import asin, cos, isfinite, radians, sin, sqrt
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError


class FraudDecision(Enum):
    ALLOW = "ALLOW"
    REVIEW = "REVIEW"
    DECLINE = "DECLINE"


@dataclass(frozen=True)
class CustomerProfile:
    average_transaction_amount: Decimal
    account_age_days: int
    chargeback_rate: Decimal
    home_latitude: float
    home_longitude: float
    timezone: str


@dataclass(frozen=True)
class TransactionContext:
    transaction_id: str
    amount: Decimal
    occurred_at: datetime
    latitude: float
    longitude: float


@dataclass(frozen=True)
class FraudAssessment:
    transaction_id: str
    score: int
    decision: FraudDecision
    factors: tuple[str, ...]
    distance_from_home_km: int


class FraudScoringEngine:
    def evaluate(
        self, transaction: TransactionContext, profile: CustomerProfile
    ) -> FraudAssessment:
        if not isinstance(transaction, TransactionContext):
            raise TypeError("transaction must be a TransactionContext")
        if not isinstance(profile, CustomerProfile):
            raise TypeError("profile must be a CustomerProfile")
        transaction_id = self._required_text(transaction.transaction_id, "transaction_id")
        amount = self._positive_decimal(transaction.amount, "transaction amount")
        average = self._positive_decimal(
            profile.average_transaction_amount, "average transaction amount"
        )
        chargeback_rate = self._decimal(profile.chargeback_rate, "chargeback rate")
        if not Decimal("0") <= chargeback_rate <= Decimal("1"):
            raise ValueError("chargeback_rate must be between zero and one")
        if profile.account_age_days < 0:
            raise ValueError("account_age_days cannot be negative")
        timestamp = transaction.occurred_at
        if not isinstance(timestamp, datetime) or timestamp.tzinfo is None:
            raise ValueError("occurred_at must be timezone-aware")

        latitude, longitude = self._coordinates(
            transaction.latitude, transaction.longitude, "transaction"
        )
        home_latitude, home_longitude = self._coordinates(
            profile.home_latitude, profile.home_longitude, "profile"
        )
        try:
            local_time = timestamp.astimezone(ZoneInfo(profile.timezone))
        except (ZoneInfoNotFoundError, TypeError, ValueError):
            raise ValueError("profile timezone must be a valid IANA timezone") from None

        points = 0
        factors = []
        amount_ratio = amount / average
        if amount_ratio >= Decimal("5"):
            points += 250
            factors.append("AMOUNT_FAR_ABOVE_PROFILE")
        elif amount_ratio >= Decimal("2"):
            points += 150
            factors.append("AMOUNT_ABOVE_PROFILE")
        elif amount_ratio >= Decimal("1.5"):
            points += 80
            factors.append("AMOUNT_ELEVATED")

        if profile.account_age_days <= 14:
            points += 180
            factors.append("NEW_ACCOUNT")
        elif profile.account_age_days <= 90:
            points += 90
            factors.append("RECENT_ACCOUNT")

        if chargeback_rate >= Decimal("0.05"):
            points += 200
            factors.append("HIGH_CHARGEBACK_RATE")
        elif chargeback_rate >= Decimal("0.02"):
            points += 100
            factors.append("ELEVATED_CHARGEBACK_RATE")
        elif chargeback_rate >= Decimal("0.005"):
            points += 40
            factors.append("CHARGEBACK_HISTORY")

        local_hour = local_time.hour
        if local_hour < 5 or local_hour >= 23:
            points += 120
            factors.append("UNUSUAL_LOCAL_HOUR")
        elif local_hour >= 22:
            points += 80
            factors.append("LATE_LOCAL_HOUR")

        distance = self._distance_km(
            home_latitude, home_longitude, latitude, longitude
        )
        if distance >= 1500:
            points += 180
            factors.append("DISTANT_LOCATION")
        elif distance >= 500:
            points += 100
            factors.append("UNUSUAL_LOCATION")
        elif distance >= 100:
            points += 40
            factors.append("LOCATION_CHANGED")

        score = min(points, 1000)
        decision = (
            FraudDecision.DECLINE
            if score >= 600
            else FraudDecision.REVIEW
            if score >= 300
            else FraudDecision.ALLOW
        )
        return FraudAssessment(
            transaction_id, score, decision, tuple(factors), distance
        )

    def _required_text(self, value: str, field: str) -> str:
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"{field} must be a non-empty string")
        return value.strip()

    def _decimal(self, value: Decimal, field: str) -> Decimal:
        try:
            result = Decimal(str(value))
        except (InvalidOperation, ValueError, TypeError):
            raise ValueError(f"{field} must be a finite decimal") from None
        if not result.is_finite():
            raise ValueError(f"{field} must be a finite decimal")
        return result

    def _positive_decimal(self, value: Decimal, field: str) -> Decimal:
        result = self._decimal(value, field)
        if result <= 0:
            raise ValueError(f"{field} must be positive")
        if result.as_tuple().exponent < -2:
            raise ValueError(f"{field} must have at most two decimal places")
        return result

    def _coordinates(self, latitude: float, longitude: float, source: str) -> tuple[float, float]:
        try:
            lat, lon = float(latitude), float(longitude)
        except (TypeError, ValueError):
            raise ValueError(f"{source} coordinates must be numeric") from None
        if not (isfinite(lat) and isfinite(lon) and -90 <= lat <= 90 and -180 <= lon <= 180):
            raise ValueError(f"{source} coordinates are out of range")
        return lat, lon

    def _distance_km(
        self, latitude_a: float, longitude_a: float, latitude_b: float, longitude_b: float
    ) -> int:
        lat_a, lat_b = radians(latitude_a), radians(latitude_b)
        delta_lat = lat_b - lat_a
        delta_lon = radians(longitude_b - longitude_a)
        haversine = (
            sin(delta_lat / 2) ** 2
            + cos(lat_a) * cos(lat_b) * sin(delta_lon / 2) ** 2
        )
        return round(6371.0088 * 2 * asin(sqrt(min(1.0, haversine))))
