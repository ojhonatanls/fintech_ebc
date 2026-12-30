#!/usr/bin/env bash
# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

set -euo pipefail

if [[ -z "${AWS_REGION:-}" ]]; then
    printf '%s\n' "AWS_REGION is required" >&2
    exit 2
fi

script_dir="$(cd -- "$(dirname -- "$0")" && pwd)"
if ! aws dynamodb describe-table \
    --region "$AWS_REGION" \
    --table-name ebc-sessions >/dev/null 2>&1; then
    aws dynamodb create-table \
        --region "$AWS_REGION" \
        --cli-input-json "file://${script_dir}/session-table.json"
    aws dynamodb wait table-exists --region "$AWS_REGION" --table-name ebc-sessions
fi

ttl_status="$(aws dynamodb describe-time-to-live \
    --region "$AWS_REGION" \
    --table-name ebc-sessions \
    --query 'TimeToLiveDescription.TimeToLiveStatus' \
    --output text)"
if [[ "$ttl_status" != "ENABLED" && "$ttl_status" != "ENABLING" ]]; then
    aws dynamodb update-time-to-live \
        --region "$AWS_REGION" \
        --table-name ebc-sessions \
        --time-to-live-specification "Enabled=true,AttributeName=expiresAtEpochSeconds"
fi
