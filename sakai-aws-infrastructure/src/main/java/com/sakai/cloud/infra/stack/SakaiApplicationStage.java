package com.sakai.cloud.infra.stack;

import com.sakai.cloud.infra.config.StageConfigurator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awscdk.Environment;
import software.amazon.awscdk.StackProps;
import software.amazon.awscdk.Stage;
import software.amazon.awscdk.StageProps;
import software.constructs.Construct;

/**
 * Repräsentiert eine Anwendungsstage in der CDK-Pipeline.
 * Diese Klasse bündelt die verschiedenen Stacks (z. B. den {@link SakaiServiceStack}),
 * die gemeinsam in einer Stage (Dev, Test, Prod) bereitgestellt werden.
 */
public class SakaiApplicationStage extends Stage {
    private static final Logger LOGGER = LoggerFactory.getLogger(SakaiApplicationStage.class);

    public SakaiApplicationStage(Construct scope, String id, StageProps stageProps, StageConfigurator stageConfig) {
        super(scope, id, stageProps);

        final Environment env = stageProps.getEnv();

        if (env == null || env.getAccount() == null || env.getRegion() == null) {
            throw new RuntimeException("Missing Environment in stageProps.");
        }

        LOGGER.info("Env::getAccount() {}", env.getAccount());
        LOGGER.info("Env::getRegion() {}", env.getRegion());

        final StackProps authStackProps = StackProps.builder()
                .description("SAKAI Infrastruktur. Auth-Stack (Cognito UserPool). Khachi Kanri Samurai - Inventory Management System.")
                .env(env)
                .build();

        final SakaiAuthStack authStack = new SakaiAuthStack(this, "SakaiAuthStackId", authStackProps, stageConfig);

        // Infrastruktur (ApiGateway, Lambda, DynamoDb und etc.)
        final StackProps serviceStackProps = StackProps.builder()
                .description("SAKAI Infrastruktur. Stack fur Service-Infrastruktur (ApiGateway, Lambda, DynamoDb unt etc.). Khachi Kanri Samurai - Inventory Management System.")
                .env(env)
                .build();

        final SakaiServiceStack sakaiServiceStack = new SakaiServiceStack(this, "SakaiServiceStackId", serviceStackProps, stageConfig, authStack.getUserPool());
        sakaiServiceStack.addDependency(authStack);
        sakaiServiceStack.initializeStack();
    }
}
