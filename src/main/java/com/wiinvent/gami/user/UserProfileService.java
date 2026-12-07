package com.wiinvent.gami.user;

import com.wiinvent.gami.cache.MultiLevelCache;
import com.wiinvent.gami.common.BusinessException;
import com.wiinvent.gami.common.ErrorCode;
import com.wiinvent.gami.resilience.DbRetry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@RequiredArgsConstructor
public class UserProfileService {

    public static final String CACHE = "user-profile";

    private final UserRepository userRepository;
    private final MultiLevelCache cache;
    private final DbRetry dbRetry;

    public UserProfileResponse getProfile(long userId) {
        UserProfileResponse profile = cache.get(CACHE, String.valueOf(userId), UserProfileResponse.class,
                () -> dbRetry.execute(() -> userRepository.findById(userId).map(UserProfileResponse::from).orElse(null)));
        if (profile == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        return profile;
    }

    /** Evicts after the surrounding transaction commits, so no reader can re-cache pre-commit data. */
    public void evictAfterCommit(long userId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cache.evict(CACHE, String.valueOf(userId));
                }
            });
        } else {
            cache.evict(CACHE, String.valueOf(userId));
        }
    }
}
