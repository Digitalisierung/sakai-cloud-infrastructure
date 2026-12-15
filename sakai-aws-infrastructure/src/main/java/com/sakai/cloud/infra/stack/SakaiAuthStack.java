package com.sakai.cloud.infra.stack;

import com.sakai.cloud.infra.config.StageConfigurator;
import com.sakai.cloud.infra.construct.CognitoConstruct;
import software.amazon.awscdk.CfnOutput;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.StackProps;
import software.amazon.awscdk.Tags;
import software.amazon.awscdk.services.cognito.UserPool;
import software.constructs.Construct;

/**
 * Stack für die Authentifizierungsinfrastruktur des SAKAI IMS.
 * Instanziiert das {@link CognitoConstruct} und exportiert die relevanten
 * CloudFormation Outputs (UserPoolId, UserPoolClientId, UserPoolArn).
 */
public class SakaiAuthStack extends Stack {

    private final CognitoConstruct cognitoConstruct;

    public SakaiAuthStack(Construct scope, String id, StackProps props, StageConfigurator stageConfig) {
        super(scope, id, props);

        Tags.of(this).add("Project", "Sakai");
        Tags.of(this).add("Stage", stageConfig.stageName());
        Tags.of(this).add("ManagedBy", "CDK");
        Tags.of(this).add("Owner", "Digitalisierung");
        Tags.of(this).add("Service", "Auth");

        cognitoConstruct = new CognitoConstruct(this, "CognitoConstructId", stageConfig);

        CfnOutput.Builder.create(this, "UserPoolId")
                .value(cognitoConstruct.getUserPool().getUserPoolId())
                .build();

        CfnOutput.Builder.create(this, "UserPoolClientId")
                .value(cognitoConstruct.getUserPoolClient().getUserPoolClientId())
                .build();

        CfnOutput.Builder.create(this, "UserPoolArn")
                .value(cognitoConstruct.getUserPool().getUserPoolArn())
                .build();

        CfnOutput.Builder.create(this, "Region")
                .value(this.getRegion())
                .build();
    }

    public UserPool getUserPool() {
        return cognitoConstruct.getUserPool();
    }
}
