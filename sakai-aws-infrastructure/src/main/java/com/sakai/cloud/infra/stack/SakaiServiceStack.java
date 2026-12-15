package com.sakai.cloud.infra.stack;

import com.sakai.cloud.infra.config.ApiGatewayConfigurator;
import com.sakai.cloud.infra.config.StageConfigurator;
import com.sakai.cloud.infra.factory.ApiGatewayFactory;
import com.sakai.cloud.infra.factory.DynamoDbTableFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awscdk.Duration;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.StackProps;
import software.amazon.awscdk.Tags;
import software.amazon.awscdk.services.apigateway.*;
import software.amazon.awscdk.services.cognito.IUserPool;
import software.amazon.awscdk.services.dynamodb.Table;
import software.amazon.awscdk.services.iam.ManagedPolicy;
import software.amazon.awscdk.services.iam.Role;
import software.amazon.awscdk.services.iam.RoleProps;
import software.amazon.awscdk.services.iam.ServicePrincipal;
import software.amazon.awscdk.services.lambda.*;
import software.amazon.awscdk.services.lambda.Runtime;
import software.amazon.awscdk.services.s3.Bucket;
import software.amazon.awscdk.services.s3.IBucket;
import software.amazon.awscdk.services.ssm.StringParameter;
import software.constructs.Construct;

import java.util.List;
import java.util.Map;

/**
 * Der Stack für die eigentlichen Backend-Services des Sakai Inventory Management Systems.
 * Er erstellt und konfiguriert die primären Ressourcen wie die DynamoDB-Tabelle,
 * das API Gateway und die Lambda-Funktionen für die Geschäftslogik.
 */
public class SakaiServiceStack extends Stack {
    private static final Logger LOGGER = LoggerFactory.getLogger(SakaiServiceStack.class);

    private final String artifactBucketNameParam;
    private Table inventoryTable;
    private StageConfigurator stageConfig;
    // Vorbereitet für AUTH-02: Cognito Authorizer für API Gateway
    private final IUserPool userPool;

    public SakaiServiceStack(Construct app, String id, StackProps props, StageConfigurator stageConfig, IUserPool userPool) {
        super(app, id, props);

        this.stageConfig = stageConfig;
        this.userPool = userPool;
        this.artifactBucketNameParam = StringParameter.valueForStringParameter(this, "/sakai/" + stageConfig.stageName() + "/lambda/artifact-bucket-name");

        Tags.of(this).add("Project", "Sakai");
        Tags.of(this).add("Stage", stageConfig.stageName());
        Tags.of(this).add("ManagedBy", "CDK");
        Tags.of(this).add("Owner", "Digitalisierung");
        Tags.of(this).add("Service", "InventoryManagement");
    }

    /**
     * Initialisiert den Stack, indem er die DynamoDB-Tabelle, die IAM-Rollen,
     * die Lambda-Funktionen und das API Gateway erstellt und miteinander verknüpft.
     */
    public void initializeStack() {
        CognitoUserPoolsAuthorizerProps authorizerProps = CognitoUserPoolsAuthorizerProps.builder()
                .identitySource("method.request.header.Authorization")
                .cognitoUserPools(List.of(this.userPool))
                .build();
        CognitoUserPoolsAuthorizer authorizer = new CognitoUserPoolsAuthorizer(this, "CognitoAuthorizerId", authorizerProps);

        DynamoDbTableFactory dbTableFactory = new DynamoDbTableFactory();
        ApiGatewayFactory apiGatewayFactory = new ApiGatewayFactory();


        // === DynamoDB TABLE ===
        //inventoryTable = createDynamoDbTable(stage);
        inventoryTable = dbTableFactory.createDynamoDbTable(this, "InventoryTableId", stageConfig);
        dbTableFactory.addGlobalSecondaryIndex(inventoryTable, "GSI_entityType", "entityType", "sortKey");
        dbTableFactory.addGlobalSecondaryIndex(inventoryTable, "GSI_ItemsInCatalogs", "catalogId", "sortKey");

        // === S3 Artifact BUCKET ===
        final IBucket artifactBucket = Bucket.fromBucketName(this, "ArtifactBucketId", artifactBucketNameParam);

        // === IAM ROLE | for Lambda Function ===
        final Role lambdaExecRole = createLambdaExecRole("LambdaExecutionRoleId");
        inventoryTable.grantReadData(lambdaExecRole);

        Role inventoryTableWriteRole = createLambdaExecRole("UpdateInventoryTableRoleId");
        inventoryTable.grantReadWriteData(inventoryTableWriteRole);


        // === LAMBDA FUNCTIONS for ListArticles Handler ===

        // Versuche den Key aus SSM zu lesen...
        String assetServiceJarKeyParameter = StringParameter.valueForStringParameter(this, "/sakai/" + stageConfig.stageName() + "/lambda/asset-service/artifact-key");

        // List Articles
        FunctionProps listArticlesFunctionProps = FunctionProps.builder()
                .architecture(Architecture.X86_64)
                .code(Code.fromBucket(artifactBucket, assetServiceJarKeyParameter))
                .description("KACHI KANRI SAMURAI. Lambda-Funktion, die eine Liste aller Artikel aus der DynamoDB zuruckgibt.")
                .environment(Map.of(
                        "TABLE_NAME", inventoryTable.getTableName()
                ))
                .handler("com.sakai.inventory.api.handler.ListArticlesHandler::handleRequest")
                .memorySize(stageConfig.lambdaMemorySize())
                .runtime(Runtime.JAVA_21)
                .role(lambdaExecRole)
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .build();

        final Function listArticlesFunction = new Function(this, "ListArticlesHandlerFunctionId", listArticlesFunctionProps);

        // Get Article
        FunctionProps getArticleFunctionProps = FunctionProps.builder()
                .architecture(Architecture.X86_64)
                .code(Code.fromBucket(artifactBucket, assetServiceJarKeyParameter))
                .description("KACHI KANRI SAMURAI. Lambda Funktion, welche ein Artikel nach seinem ID findet.")
                .environment(Map.of(
                        "TABLE_NAME", inventoryTable.getTableName()
                ))
                .handler("com.sakai.inventory.api.handler.GetArticleHandler::handleRequest")
                .memorySize(stageConfig.lambdaMemorySize())
                .runtime(Runtime.JAVA_21)
                .role(lambdaExecRole)
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .build();

        Function getArticleFunction = new Function(this, "GetArticleHandlerFunctionId", getArticleFunctionProps);

        // List Catalog's Articles
        FunctionProps listCatArtFunctionProps = FunctionProps.builder()
                .description("KACI KANRI SAMURAI. Findet alle Artikels eines Katalogs.")
                .code(Code.fromBucket(artifactBucket, assetServiceJarKeyParameter))
                .handler("com.sakai.inventory.api.handler.ListCatalogArticlesHandler::handleRequest")
                .architecture(Architecture.X86_64)
                .memorySize(stageConfig.lambdaMemorySize())
                .runtime(Runtime.JAVA_21)
                .role(inventoryTableWriteRole)
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .environment(Map.of(
                        "TABLE_NAME", inventoryTable.getTableName()
                ))
                .build();

        Function listCatalogArticlesFunction = new Function(this, "ListCatalogArticlesFunctionId", listCatArtFunctionProps);

        // Batch-Write Articles
        FunctionProps batchWriteArticlesProps = FunctionProps.builder()
                .description("KACHI KANRI SAMURAI. Lambda Funktion, welche mehrere Artikel in Batch-Modus in die Datenbank schreibt.")
                .code(Code.fromBucket(artifactBucket, assetServiceJarKeyParameter))
                .handler("com.sakai.inventory.api.handler.BatchWriteArticlesHandler::handleRequest")
                .architecture(Architecture.X86_64)
                .memorySize(stageConfig.lambdaMemorySize())
                .runtime(Runtime.JAVA_21)
                .role(inventoryTableWriteRole)
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .environment(Map.of(
                        "TABLE_NAME", inventoryTable.getTableName()
                ))
                .build();

        Function batchWriteArticlesFunction = new Function(this, "BatchWriteArticlesFunctionId", batchWriteArticlesProps);

        // Update Article
        FunctionProps updateArticleFuncProp = FunctionProps.builder()
                .description("KACHI KANRI SAMURAI. Lambda Funktion, welche die Eigenschaften (Name, Beschreibung etc.) eines Artikels aktualisiert bzw. ändert.")
                .role(inventoryTableWriteRole)
                .runtime(Runtime.JAVA_21)
                .memorySize(stageConfig.lambdaMemorySize())
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .architecture(Architecture.X86_64)
                .code(Code.fromBucket(artifactBucket, assetServiceJarKeyParameter))
                .handler("com.sakai.inventory.api.handler.UpdateArticleHandler::handleRequest")
                .environment(Map.of(
                        "TABLE_NAME", inventoryTable.getTableName()
                ))
                .build();

        Function updateArticleFunction = new Function(this, "UpdateArticleFunctionId", updateArticleFuncProp);

        // Delete Article
        LOGGER.info("Creating lambda function: DELETE /articles/{id} endpoint...");
        FunctionProps deleteArticleFuncProps = FunctionProps.builder()
                .description("KACHI KANRI SAMURAI. Lambda Funktion. Löschen eines Artikels.")
                .handler("com.sakai.inventory.api.handler.DeleteArticleHandler::handleRequest")
                .code(Code.fromBucket(artifactBucket, assetServiceJarKeyParameter))
                .architecture(Architecture.X86_64)
                .runtime(Runtime.JAVA_21)
                .memorySize(stageConfig.lambdaMemorySize())
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .role(inventoryTableWriteRole)
                .environment(Map.of("TABLE_NAME", inventoryTable.getTableName()))
                .build();

        Function deleteArticleFunction = new Function(this, "DeleteArticleFunctionId", deleteArticleFuncProps);

        // Bulk delete articles lambda function
        LOGGER.info("Creating lambda function: DELETE /articles endpoint...");
        FunctionProps bulkDeleteArticlesFuncProps = FunctionProps.builder()
                .description("KACHI KAMRI SAMURAI. Massenlöschung von Artikeln.")
                .environment(Map.of("TABLE_NAME", inventoryTable.getTableName()))
                .code(Code.fromBucket(artifactBucket, assetServiceJarKeyParameter))
                .architecture(Architecture.X86_64)
                .runtime(Runtime.JAVA_21)
                .memorySize(stageConfig.lambdaMemorySize())
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .role(inventoryTableWriteRole)
                .handler("com.sakai.inventory.api.handler.BulkDeleteArticlesHandler::handleRequest")
                .build();

        Function bulkDeleteArticlesFunction = new Function(this, "BulkDeleteArticlesFunctionId", bulkDeleteArticlesFuncProps);


        // Catalog-Service
        String catalogServiceJarKeyParam = StringParameter.valueForStringParameter(this, "/sakai/" + stageConfig.stageName() + "/lambda/catalog-service/artifact-key");

        FunctionProps listCatalogsFunctionProps = FunctionProps.builder()
                .architecture(Architecture.X86_64)
                .code(Code.fromBucket(artifactBucket, catalogServiceJarKeyParam))
                .description("KACHI KANRI SAMURAI. Lambda Funktion, welche eine Liste von allen Katalogs zuruckgibt.")
                .environment(Map.of(
                        "TABLE_NAME", inventoryTable.getTableName()
                ))
                .handler("com.sakai.inventory.api.handler.ListCatalogsHandler::handleRequest")
                .memorySize(stageConfig.lambdaMemorySize())
                .runtime(Runtime.JAVA_21)
                .role(lambdaExecRole)
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .build();

        Function listCatalogsFunction = new Function(this, "ListCatalogsFunctionId", listCatalogsFunctionProps);

        FunctionProps getCatalogFunctionProps = FunctionProps.builder()
                .architecture(Architecture.X86_64)
                .code(Code.fromBucket(artifactBucket, catalogServiceJarKeyParam))
                .description("KACHI KANRI SAMURAI. Lambda Funktion, welche einen Katalog nach seinem ID findet.")
                .environment(Map.of(
                        "TABLE_NAME", inventoryTable.getTableName()
                ))
                .handler("com.sakai.inventory.api.handler.GetCatalogHandler::handleRequest")
                .memorySize(stageConfig.lambdaMemorySize())
                .runtime(Runtime.JAVA_21)
                .role(lambdaExecRole)
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .build();

        Function getCatalogFunction = new Function(this, "GetCatalogFunctionId", getCatalogFunctionProps);

        FunctionProps updateCatalogFunctionProps = FunctionProps.builder()
                .description("KACHI KANRI SAMURAI. Lambda Funktion, welche die Katalog-Eigenschaften (Name, Beschreibung etc.) eines Katalogs updatet.")
                .environment(Map.of(
                        "TABLE_NAME", inventoryTable.getTableName()
                ))
                .architecture(Architecture.X86_64)
                .handler("com.sakai.inventory.api.handler.UpdateCatalogHandler::handleRequest")
                .memorySize(stageConfig.lambdaMemorySize())
                .runtime(Runtime.JAVA_21)
                .code(Code.fromBucket(artifactBucket, catalogServiceJarKeyParam))
                .role(inventoryTableWriteRole)
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .build();

        Function updateCatalogFunction = new Function(this, "UpdateCatalogFunctionId", updateCatalogFunctionProps);


        FunctionProps createCatalogFunctionProps = FunctionProps.builder()
                .description("KACHI KANRI SAMURAI. Lambda Funktion, um einen neuen Katalog zu erstellen.")
                .timeout(Duration.seconds(stageConfig.lambdaTimeout()))
                .role(inventoryTableWriteRole)
                .runtime(Runtime.JAVA_21)
                .memorySize(stageConfig.lambdaMemorySize())
                .handler("com.sakai.inventory.api.handler.CreateCatalogHandler::handleRequest")
                .architecture(Architecture.X86_64)
                .environment(Map.of(
                        "TABLE_NAME", inventoryTable.getTableName()
                ))
                .code(Code.fromBucket(artifactBucket, catalogServiceJarKeyParam))
                .build();

        Function createCatalogFunction = new Function(this, "CreateCatalogFunctionId", createCatalogFunctionProps);


        // === API GATEWAY ===
        // final RestApi lambdaRestApi = createApiGateway(stage, listArticlesHandler);
        ApiGatewayConfigurator apiGatewayConfigurator = new ApiGatewayConfigurator(
                "InventoryServiceRestApiGateway",
                "API für/von Inventory Management System.",
                stageConfig
        );
        final RestApi inventoryRestApi = apiGatewayFactory.createApiGateway(this, "ApiGatewayId", apiGatewayConfigurator);

        // define `/articles` resource
        final IResource articlesResource = inventoryRestApi.getRoot().addResource("articles");
        articlesResource.addMethod(
                "GET",
                new LambdaIntegration(listArticlesFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                ),
                MethodOptions.builder()
                        .authorizer(authorizer)
                        .authorizationType(AuthorizationType.COGNITO)
                        .build()
        );
        articlesResource.addMethod(
                "POST",
                new LambdaIntegration(batchWriteArticlesFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                ),
                MethodOptions.builder()
                        .authorizer(authorizer)
                        .authorizationType(AuthorizationType.COGNITO)
                        .build()
        );
        articlesResource.addMethod(
                "DELETE",
                new LambdaIntegration(bulkDeleteArticlesFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                ),
                MethodOptions.builder()
                        .authorizer(authorizer)
                        .authorizationType(AuthorizationType.COGNITO)
                        .build()
        );

        // define `/articles/{id}` resource
        IResource articleByIdResource = articlesResource.addResource("{id}");
        articleByIdResource.addMethod(
                "GET",
                new LambdaIntegration(getArticleFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                ),
                MethodOptions.builder()
                        .authorizer(authorizer)
                        .authorizationType(AuthorizationType.COGNITO)
                        .build()
        );

        // define 'PUT /articles/{id}' method
        articleByIdResource.addMethod(
                "PUT",
                new LambdaIntegration(updateArticleFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                ),
                MethodOptions.builder()
                        .authorizer(authorizer)
                        .authorizationType(AuthorizationType.COGNITO)
                        .build()

        );

        // define `DELETE /articles/{id}` method
        articleByIdResource.addMethod(
                "DELETE",
                new LambdaIntegration(deleteArticleFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                ),
                MethodOptions.builder()
                        .authorizer(authorizer)
                        .authorizationType(AuthorizationType.COGNITO)
                        .build()
        );

        // define `/catalogs` resource
        IResource catalogsResource = inventoryRestApi.getRoot().addResource("catalogs");
        catalogsResource.addMethod(
                "GET",
                new LambdaIntegration(listCatalogsFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                ),
                MethodOptions.builder()
                        .authorizer(authorizer)
                        .authorizationType(AuthorizationType.COGNITO)
                        .build()
        );

        // define 'POST /catalogs' method
        catalogsResource.addMethod(
                "POST",
                new LambdaIntegration(createCatalogFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                ),
                MethodOptions.builder()
                        .authorizer(authorizer)
                        .authorizationType(AuthorizationType.COGNITO)
                        .build()
        );

        // define `/catalogs/{id}` resource
        IResource catalogByIdResource = catalogsResource.addResource("{id}");
        catalogByIdResource.addMethod(
                "GET",
                new LambdaIntegration(getCatalogFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                ),
                MethodOptions.builder()
                        .authorizer(authorizer)
                        .authorizationType(AuthorizationType.COGNITO)
                        .build()
        );

        // define 'PUT /catalogs/{id}'
        catalogByIdResource.addMethod(
                "PUT",
                new LambdaIntegration(updateCatalogFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                ),
                MethodOptions.builder()
                        .authorizer(authorizer)
                        .authorizationType(AuthorizationType.COGNITO)
                        .build()
        );

        // define `GET /catalogs/{catalogId}/articles` resource
        IResource catalogArticlesResource = catalogByIdResource.addResource("articles");
        catalogArticlesResource.addMethod(
                "GET",
                new LambdaIntegration(listCatalogArticlesFunction, LambdaIntegrationOptions.builder()
                        .proxy(true)
                        .build()
                )
        );
    }

    private Role createLambdaExecRole(String id) {
        final RoleProps lambdaRoleProps = RoleProps.builder()
                .assumedBy(new ServicePrincipal("lambda.amazonaws.com"))
                .description("KACHI KANRI SAMURAI. IAM-Rolle für Lambda-Funktionen zum Schreiben in CloudWatch Logs.")
                .managedPolicies(List.of(
                        ManagedPolicy.fromAwsManagedPolicyName("service-role/AWSLambdaBasicExecutionRole")
                ))
                .build();

        return new Role(this, id, lambdaRoleProps);
    }
}
