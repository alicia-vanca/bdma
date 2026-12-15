package com.app.common.modules.operatorsync.identity;

import com.app.common.modules.operatorsync.api.OperatorHead;
import com.app.common.modules.operatorsync.api.OperatorIdentityQuery;
import com.app.common.modules.operatorsync.api.OperatorOwnerRef;
import com.app.common.modules.operatorsync.api.OperatorPushSnapshot;
import com.app.common.modules.operatorsync.api.OperatorTokens;
import com.app.common.repositories.OperatorIdentityRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * I4. {@link #resolveByFileUserId(String)} is real (DCAM-284); the other methods answer as the former stub
 * did until DCAM-285 implements them after G2: no Operator has revisions yet, so nothing is pushed,
 * queued or locked.
 */
@Service
public class OperatorIdentityQueryService implements OperatorIdentityQuery {

    private final OperatorIdentityRepository repository;

    public OperatorIdentityQueryService(OperatorIdentityRepository repository) {
        this.repository = repository;
    }

    // TODO DCAM-285: read the current revisions.
    @Override
    public Optional<OperatorHead> head(String operatorId) {
        return Optional.empty();
    }

    // TODO DCAM-285: build the Push snapshot.
    @Override
    public Optional<OperatorPushSnapshot> snapshotForPush(String operatorId) {
        return Optional.empty();
    }

    // TODO DCAM-285 / DCAM-289: read the conflict record.
    @Override
    public boolean isConflictLocked(String operatorId) {
        return false;
    }

    /**
     * Known collisions are not checked yet: only DCAM-285 writes {@code file_user_id}, and it adds the
     * collision mark with it, so until then no token can collide.
     */
    // TODO DCAM-285: return empty for a token marked as collided, even while only one row carries it (OWN-04).
    @Override
    public Optional<OperatorOwnerRef> resolveByFileUserId(String fileUserId) {
        Optional<String> token = OperatorTokens.normalize(fileUserId)
                .filter(t -> !OperatorTokens.isReservedToken(t));
        if (token.isEmpty()) {
            return Optional.empty();
        }
        List<OperatorOwnerRef> owners = repository.findByFileUserId(token.get());
        return owners.size() == 1 ? Optional.of(owners.get(0)) : Optional.empty();
    }
}
