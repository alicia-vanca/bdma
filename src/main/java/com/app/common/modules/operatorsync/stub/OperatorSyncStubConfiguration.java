package com.app.common.modules.operatorsync.stub;

import com.app.common.modules.operatorsync.api.OperatorConflictAdminActions;
import com.app.common.modules.operatorsync.api.OperatorConflictIntake;
import com.app.common.modules.operatorsync.api.OperatorConflictQuery;
import com.app.common.modules.operatorsync.api.OperatorPullInbound;
import com.app.common.modules.operatorsync.api.OperatorSyncQueue;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the temporary Operator sync stubs only while no real implementation exists.
 * A real {@code @Service} from DCAM-266, DCAM-285, DCAM-289 or DCAM-291 is registered by component scanning before
 * these {@code @Bean} methods are evaluated, so it replaces the matching stub instead of creating a
 * second bean (which, with lazy initialization, would only fail at runtime). This holds only while the real
 * implementation is a component-scanned {@code @Service}; declaring it with {@code @Bean} instead makes the
 * outcome depend on configuration order. Remove this class and
 * the stubs once DCAM-266, DCAM-285, DCAM-289 and DCAM-291 have landed. I4 has no stub: DCAM-284 implements it
 * as {@code OperatorIdentityQueryService}.
 */
@Configuration(proxyBeanMethods = false)
public class OperatorSyncStubConfiguration {

    @Bean
    @ConditionalOnMissingBean(OperatorPullInbound.class)
    public OperatorPullInbound stubOperatorPullInbound() {
        return new StubOperatorPullInbound();
    }

    @Bean
    @ConditionalOnMissingBean(OperatorConflictIntake.class)
    public OperatorConflictIntake stubOperatorConflictIntake() {
        return new StubOperatorConflictIntake();
    }

    @Bean
    @ConditionalOnMissingBean(OperatorSyncQueue.class)
    public OperatorSyncQueue stubOperatorSyncQueue() {
        return new StubOperatorSyncQueue();
    }

    @Bean
    @ConditionalOnMissingBean(OperatorConflictQuery.class)
    public OperatorConflictQuery stubOperatorConflictQuery() {
        return new StubOperatorConflictQuery();
    }

    @Bean
    @ConditionalOnMissingBean(OperatorConflictAdminActions.class)
    public OperatorConflictAdminActions stubOperatorConflictAdminActions() {
        return new StubOperatorConflictAdminActions();
    }
}
