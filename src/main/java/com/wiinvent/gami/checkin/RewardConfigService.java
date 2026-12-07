package com.wiinvent.gami.checkin;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wiinvent.gami.cache.MultiLevelCache;
import com.wiinvent.gami.common.BusinessException;
import com.wiinvent.gami.common.ErrorCode;
import com.wiinvent.gami.config.CheckinProperties;
import com.wiinvent.gami.resilience.DbRetry;
import java.time.Clock;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Reward table edited from the CMS and read on every status and check-in call, so it is served from cache. */
@Slf4j
@Service
public class RewardConfigService {

    public static final String CACHE = "checkin-rewards";
    private static final String KEY = "all";

    private final CheckinRewardConfigRepository repository;
    private final MultiLevelCache cache;
    private final CheckinProperties props;
    private final Clock clock;
    private final JavaType listType;
    private final DbRetry dbRetry;

    public RewardConfigService(CheckinRewardConfigRepository repository, MultiLevelCache cache,
                               CheckinProperties props, Clock clock, ObjectMapper mapper, DbRetry dbRetry) {
        this.dbRetry = dbRetry;
        this.repository = repository;
        this.cache = cache;
        this.props = props;
        this.clock = clock;
        this.listType = mapper.getTypeFactory().constructCollectionType(List.class, RewardSlot.class);
    }

    public List<RewardSlot> slots() {
        List<RewardSlot> slots = cache.get(CACHE, KEY, listType, () -> dbRetry.execute(
                repository::findAllByOrderByDayIndexAsc).stream()
                .filter(c -> c.getDayIndex() <= props.maxDaysPerMonth())
                .map(c -> new RewardSlot(c.getDayIndex(), c.getPoints()))
                .toList());
        return slots == null ? List.of() : slots;
    }

    public int pointsFor(int dayIndex) {
        return slots().stream()
                .filter(s -> s.dayIndex() == dayIndex)
                .findFirst()
                .map(RewardSlot::points)
                .orElseThrow(() -> new IllegalStateException("No reward configured for day " + dayIndex));
    }

    @Transactional
    public List<RewardSlot> update(List<RewardSlot> slots, String updatedBy) {
        int max = props.maxDaysPerMonth();
        boolean complete = slots.size() == max
                && slots.stream().map(RewardSlot::dayIndex).distinct().count() == max
                && slots.stream().allMatch(s -> s.dayIndex() >= 1 && s.dayIndex() <= max && s.points() > 0);
        if (!complete) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "Cần cấu hình đủ " + max + " ngày, mỗi ngày một lần, điểm > 0");
        }
        for (RewardSlot slot : slots) {
            CheckinRewardConfig config = repository.findById((short) slot.dayIndex()).orElseGet(() -> {
                CheckinRewardConfig fresh = new CheckinRewardConfig();
                fresh.setDayIndex((short) slot.dayIndex());
                return fresh;
            });
            config.setPoints(slot.points());
            config.setUpdatedAt(clock.instant());
            config.setUpdatedBy(updatedBy);
            repository.save(config);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cache.evict(CACHE, KEY);
            }
        });
        log.info("Check-in rewards updated by {}", updatedBy);
        return slots.stream().sorted(java.util.Comparator.comparingInt(RewardSlot::dayIndex)).toList();
    }
}
