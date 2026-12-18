package com.documind.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.*;

class ProductionConfigTest {
    private final ApplicationContextRunner runner=new ApplicationContextRunner().withUserConfiguration(ProductionConfig.class).withPropertyValues("documind.public-origin=https://docs.example.test")
            .withInitializer(context->context.getEnvironment().setActiveProfiles("production"));
    @Test void productionRejectsInsecureCookies(){runner.withPropertyValues("documind.auth.cookie-secure=false","documind.evaluation.enabled=false").run(context->assertThat(context).hasFailed());}
    @Test void productionRejectsContextExport(){runner.withPropertyValues("documind.auth.cookie-secure=true","documind.evaluation.enabled=true").run(context->assertThat(context).hasFailed());}
    @Test void productionRejectsMissingHttpsOrigin(){runner.withPropertyValues("documind.public-origin=http://localhost","documind.auth.cookie-secure=true","documind.evaluation.enabled=false").run(context->assertThat(context).hasFailed());}
    @Test void secureProfileAllowsKeylessMockStartupBoundary(){runner.withPropertyValues("documind.auth.cookie-secure=true","documind.evaluation.enabled=false").run(context->assertThat(context).hasNotFailed());}
}
