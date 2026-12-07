package com.wiinvent.gami.outbox;

import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RScoredSortedSet;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Service;

/** Monthly ranking by Lotus+ earned from check-ins, kept as a Redis sorted set fed by outbox events. */
@Service
@RequiredArgsConstructor
public class LeaderboardService {

    private final RedissonClient redisson;

    public void addPoints(YearMonth month, long userId, long points) {
        RScoredSortedSet<String> board = board(month);
        board.addScore(String.valueOf(userId), points);
        board.expire(Duration.ofDays(400));
    }

    public List<Entry> top(YearMonth month, int limit) {
        var entries = board(month).entryRangeReversed(0, limit - 1);
        int[] rank = {0};
        return entries.stream()
                .map(e -> new Entry(++rank[0], Long.parseLong(e.getValue()), e.getScore().longValue()))
                .toList();
    }

    private RScoredSortedSet<String> board(YearMonth month) {
        return redisson.getScoredSortedSet("leaderboard:" + month, StringCodec.INSTANCE);
    }

    public record Entry(int rank, long userId, long points) {
    }
}
