package com.sakai.cloud.infra.construct;

import com.sakai.cloud.infra.config.StageConfigurator;
import software.amazon.awscdk.Duration;
import software.amazon.awscdk.services.cognito.*;
import software.constructs.Construct;

/**
 * CDK Construct für AWS Cognito Authentifizierung.
 * Kapselt UserPool, UserPool Groups und UserPool App Client.
 */
public class CognitoConstruct extends Construct {

    private final UserPool userPool;
    private final UserPoolClient userPoolClient;

    public CognitoConstruct(Construct scope, String id, StageConfigurator stageConfig) {
        super(scope, id);

        userPool = UserPool.Builder.create(this, "UserPoolId")
                .userPoolName("SakaiUserPool-" + stageConfig.stageName())
                .selfSignUpEnabled(stageConfig.cognitoSelfSignUpEnabled())
                .signInAliases(SignInAliases.builder()
                        .email(true)
                        .username(false)
                        .build())
                .autoVerify(AutoVerifiedAttrs.builder()
                        .email(true)
                        .build())
                .standardAttributes(StandardAttributes.builder()
                        .email(StandardAttribute.builder().required(true).mutable(true).build())
                        .givenName(StandardAttribute.builder().required(false).mutable(true).build())
                        .familyName(StandardAttribute.builder().required(false).mutable(true).build())
                        .nickname(StandardAttribute.builder().required(false).mutable(true).build())
                        .build())
                .customAttributes(java.util.Map.of(
                        "role", new StringAttribute(StringAttributeProps.builder().mutable(true).build())
                ))
                .passwordPolicy(PasswordPolicy.builder()
                        .minLength(stageConfig.cognitoPasswordMinLength())
                        .requireUppercase(true)
                        .requireLowercase(true)
                        .requireDigits(true)
                        .requireSymbols(true)
                        .build())
                .accountRecovery(AccountRecovery.EMAIL_ONLY)
                .mfa(stageConfig.cognitoMfaEnforced() ? Mfa.REQUIRED : Mfa.OFF)
                .removalPolicy(stageConfig.cognitoRemovalPolicy())
                .build();

        UserPoolGroup.Builder.create(this, "GroupAdminId")
                .userPool(userPool)
                .groupName("ADMIN")
                .build();

        UserPoolGroup.Builder.create(this, "GroupManagerId")
                .userPool(userPool)
                .groupName("MANAGER")
                .build();

        UserPoolGroup.Builder.create(this, "GroupUserId")
                .userPool(userPool)
                .groupName("USER")
                .build();

        userPoolClient = userPool.addClient("UserPoolClientId",
                UserPoolClientOptions.builder()
                        .userPoolClientName("SakaiAngularClient-" + stageConfig.stageName())
                        .generateSecret(false)
                        .authFlows(AuthFlow.builder()
                                .userPassword(true)
                                .userSrp(true)
                                .build())
                        .accessTokenValidity(Duration.hours(1))
                        .idTokenValidity(Duration.hours(1))
                        .refreshTokenValidity(Duration.days(30))
                        .build()
        );
    }

    public UserPool getUserPool() {
        return userPool;
    }

    public UserPoolClient getUserPoolClient() {
        return userPoolClient;
    }
}
