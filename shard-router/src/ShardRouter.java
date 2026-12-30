// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.shard;

import java.util.HashMap;
import java.util.Map;

public class ShardRouter {
    private static final int TOTAL_SHARDS = 20;
    private static final Map<Long, Integer> clientShardMap = new HashMap<>();

    public static String getDatabaseUrl(Long clientId) {
        int shardId = calculateShard(clientId);
        return "jdbc:postgresql://shard-" + shardId + ".ebc.internal:5432/ebc_shard_" + shardId;
    }

    private static int calculateShard(Long clientId) {
        if (clientShardMap.containsKey(clientId)) {
            return clientShardMap.get(clientId);
        }
        int shard = (int) (clientId % TOTAL_SHARDS);
        clientShardMap.put(clientId, shard);
        return shard;
    }
}
