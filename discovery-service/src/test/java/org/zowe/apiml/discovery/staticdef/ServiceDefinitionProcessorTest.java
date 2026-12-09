/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.staticdef;

import org.zowe.apiml.registry.model.ServiceInstance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentMatchers;
import org.zowe.apiml.message.core.Message;
import org.zowe.apiml.message.core.MessageService;
import org.zowe.apiml.message.log.ApimlLogger;
import org.zowe.apiml.message.yaml.YamlMessageService;
import org.zowe.apiml.product.discovery.ServiceOverride;
import org.zowe.apiml.product.discovery.ServiceOverrideData;
import org.zowe.apiml.product.discovery.StaticRegistrationResult;

import java.io.File;
import java.io.FilenameFilter;
import java.net.URISyntaxException;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.zowe.apiml.constants.EurekaMetadataDefinition.*;
import static org.zowe.apiml.discovery.staticdef.ServiceDefinitionProcessor.ASTERISKS;

class ServiceDefinitionProcessorTest {
    private static final String UNABLE_TO_PROCESS_STATIC_API_DEFINITION_DATA = "Unable to process static API definition data: '";
    public static final String APOST = "'";
    public static final String APOST_SPACE_APOST = "' - '";
    private ServiceDefinitionProcessor serviceDefinitionProcessor;

    @BeforeEach
    void prepareServiceDefinitionProcessor() {
        MessageService messages = new YamlMessageService();
        messages.loadMessages("/discovery-log-messages.yml");
        ApimlLogger logger = new ApimlLogger(ServiceDefinitionProcessor.class, messages);
        serviceDefinitionProcessor = new ServiceDefinitionProcessor(logger);
    }

    private StaticRegistrationResult processServicesData(String data) {
        StaticRegistrationResult context = new StaticRegistrationResult();
        String dummyFileName = "test.yml";
        Definition definition = serviceDefinitionProcessor.loadDefinition(context, data);
        serviceDefinitionProcessor.process(context, dummyFileName, definition);
        return context;
    }

    private StaticRegistrationResult processServicesData(Map<String, String> ymlSources) {
        StaticRegistrationResult context = new StaticRegistrationResult();
        for (final Map.Entry<String, String> entry : ymlSources.entrySet()) {
            Definition definition = serviceDefinitionProcessor.loadDefinition(context, entry.getValue());
            serviceDefinitionProcessor.process(context, entry.getKey(), definition);
        }
        return context;
    }

    @Nested
    class ProcessServicesData {
        @Test
        void processServicesDataWithTwoRoutes() {
            String routedServiceYaml = "services:\n" +
                "    - serviceId: casamplerestapiservice\n" +
                "      instanceBaseUrls:\n" +
                "        - https://localhost:10019/casamplerestapiservice/\n" +
                "      homePageRelativeUrl: api/v1/pets\n" +
                "      statusPageRelativeUrl: actuator/info\n" +
                "      healthCheckRelativeUrl: actuator/health\n" +
                "      routes:\n" +
                "        - gatewayUrl: api/v1\n" +
                "          serviceRelativeUrl: api/v1\n" +
                "        - gatewayUrl: api/v2\n" +
                "          serviceRelativeUrl: api/v2\n";
            StaticRegistrationResult result = processServicesData(routedServiceYaml);
            List<ServiceInstance> instances = result.getInstances();
            assertEquals(1, instances.size());
            assertEquals(10019, instances.get(0).securePort().port());
            assertEquals("CASAMPLERESTAPISERVICE", instances.get(0).appName());
            assertEquals("https://localhost:10019/casamplerestapiservice/api/v1/pets", instances.get(0).homePageUrl());
            assertEquals("https://localhost:10019/casamplerestapiservice/actuator/health",
                instances.get(0).secureHealthCheckUrl());
            assertEquals("https://localhost:10019/casamplerestapiservice/actuator/info",
                instances.get(0).statusPageUrl());
            assertEquals("api/v1", instances.get(0).metadata().get(ROUTES + ".api-v1." + ROUTES_GATEWAY_URL));
            assertEquals("api/v2", instances.get(0).metadata().get(ROUTES + ".api-v2." + ROUTES_GATEWAY_URL));
            assertEquals("/casamplerestapiservice/api/v1",
                instances.get(0).metadata().get(ROUTES + ".api-v1." + ROUTES_SERVICE_URL));
            assertEquals("STATIC-localhost:casamplerestapiservice:10019", instances.get(0).instanceId());
            assertEquals(0, result.getErrors().size());
        }

        @Test
        void givenAnInstanceHostThatCannotBeResolved_whenTheDefinitionIsLoaded_thenTheInstanceIsStillCreated() {
            // ".invalid" is reserved by RFC 2606 and never resolves. A hostname that is momentarily unresolvable
            // is what the integration tests actually hit - "Temporary failure in name resolution" for hosts whose
            // containers were still starting - and it used to drop every instance in the file, permanently,
            // because the parse runs once at startup and nothing retries it.
            String unresolvableHostYaml = "services:\n" +
                "    - serviceId: casamplerestapiservice\n" +
                "      instanceBaseUrls:\n" +
                "        - https://unresolvable-host.invalid:10019/casamplerestapiservice/\n" +
                "      homePageRelativeUrl: api/v1/pets\n" +
                "      routes:\n" +
                "        - gatewayUrl: api/v1\n" +
                "          serviceRelativeUrl: api/v1\n";

            StaticRegistrationResult result = processServicesData(unresolvableHostYaml);

            assertEquals(0, result.getErrors().size());
            List<ServiceInstance> instances = result.getInstances();
            assertEquals(1, instances.size(),
                "a hostname that cannot be resolved must not remove the instance that declares it");
            assertEquals("STATIC-unresolvable-host.invalid:casamplerestapiservice:10019",
                instances.get(0).instanceId());
            assertEquals("unresolvable-host.invalid", instances.get(0).hostName());
            assertEquals("unresolvable-host.invalid", instances.get(0).ipAddr(),
                "the hostname stands in for the address, and the registry routes by hostname and port");
        }

        @Test
        void processServicesDataWithEmptyHomepage() {
            String routedServiceYamlEmptyRelativeUrls = "services:\n" +
                "    - serviceId: casamplerestapiservice\n" +
                "      instanceBaseUrls:\n" +
                "        - https://localhost:10019/casamplerestapiservice/\n" +
                "      homePageRelativeUrl: ''\n" +
                "      statusPageRelativeUrl: actuator/info\n" +
                "      healthCheckRelativeUrl: actuator/health\n" +
                "      routes:\n" +
                "        - gatewayUrl: api/v1\n" +
                "          serviceRelativeUrl:\n";
            StaticRegistrationResult result = processServicesData(routedServiceYamlEmptyRelativeUrls);
            List<ServiceInstance> instances = result.getInstances();
            assertEquals(1, instances.size());
            assertEquals(10019, instances.get(0).securePort().port());
            assertEquals("CASAMPLERESTAPISERVICE", instances.get(0).appName());
            assertEquals("https://localhost:10019/casamplerestapiservice/", instances.get(0).homePageUrl());
            assertEquals("https://localhost:10019/casamplerestapiservice/actuator/health",
                instances.get(0).secureHealthCheckUrl());
            assertEquals("https://localhost:10019/casamplerestapiservice/actuator/info",
                instances.get(0).statusPageUrl());
            assertEquals("api/v1", instances.get(0).metadata().get(ROUTES + ".api-v1." + ROUTES_GATEWAY_URL));
            assertEquals("/casamplerestapiservice/",
                instances.get(0).metadata().get(ROUTES + ".api-v1." + ROUTES_SERVICE_URL));
            assertEquals("STATIC-localhost:casamplerestapiservice:10019", instances.get(0).instanceId());
            assertEquals(0, result.getErrors().size());
        }

        @Test
        void serviceWithCatalogMetadata() {
            String yaml =
                "services:\n" +
                    "    - serviceId: casamplerestapiservice\n" +
                    "      title: Title\n" +
                    "      description: Description\n" +
                    "      catalogUiTileId: tileid\n" +
                    "      instanceBaseUrls:\n" +
                    "        - https://localhost:10019/casamplerestapiservice/\n" +
                    "catalogUiTiles:\n" +
                    "    tileid:\n" +
                    "        title: Tile Title\n" +
                    "        description: Tile Description\n";

            StaticRegistrationResult result = processServicesData(yaml);
            List<ServiceInstance> instances = result.getInstances();
            assertEquals(1, instances.size());
            assertEquals(7, result.getInstances().get(0).metadata().size());
        }

        @Test
        void serviceWithCustomMetadata() {
            String yaml =
                "services:\n" +
                    "    - serviceId: casamplerestapiservice\n" +
                    "      title: Title\n" +
                    "      description: Description\n" +
                    "      catalogUiTileId: tileid\n" +
                    "      instanceBaseUrls:\n" +
                    "        - https://localhost:10019/casamplerestapiservice/\n" +
                    "      customMetadata:\n" +
                    "          key: value\n" +
                    "          customService.key1: value1\n" +
                    "          customService.key2: value2\n" +
                    "          customService:\n" +
                    "              key3: value3\n" +
                    "              key4: value4\n" +
                    "              evenmorelevels:\n" +
                    "                  key5:\n" +
                    "                      key6:\n" +
                    "                          key7: value7\n" +
                    "catalogUiTiles:\n" +
                    "    tileid:\n" +
                    "        title: Tile Title\n" +
                    "        description: Tile Description\n";

            StaticRegistrationResult result = processServicesData(yaml);
            List<ServiceInstance> instances = result.getInstances();
            assertEquals(1, instances.size());
            assertThat(result.getInstances().get(0).metadata(), hasEntry("key", "value"));
            assertThat(result.getInstances().get(0).metadata(), hasEntry("customService.key1", "value1"));
            assertThat(result.getInstances().get(0).metadata(), hasEntry("customService.key2", "value2"));
            assertThat(result.getInstances().get(0).metadata(), hasEntry("customService.key3", "value3"));
            assertThat(result.getInstances().get(0).metadata(), hasEntry("customService.key4", "value4"));
            assertThat(result.getInstances().get(0).metadata(), hasEntry("customService.evenmorelevels.key5.key6.key7", "value7"));
        }
    }


    @Test
    void givenUnknownFieldInTheStaticDefinition_whenTheDefinitionIsLoaded_thenErrorIsReturned() {
        StaticRegistrationResult result = processServicesData("something: value");

        assertThatNoInstanceIsCreatedAndCorrectMessageIsProduced(
            result,
            "Unrecognized field &quot;something&quot; (class org.zowe.apiml.discovery.staticdef.Definition), not marked as ignorable"
        );
    }

    @Test
    void fileInsteadOfDirectoryForDefinitions() throws URISyntaxException {
        StaticRegistrationResult result = serviceDefinitionProcessor.findStaticServicesData(
            Paths.get(ClassLoader.getSystemResource("api-defs/staticclient.yml").toURI()).toAbsolutePath().toString());

        assertThat(result.getInstances().size(), is(0));
    }

    @ParameterizedTest
    @CsvSource(value = {
        "localhost:10019/casamplerestapiservice/;is malformed. The instance of casamplerestapiservice will not be created: unknown protocol: localhost",
        "ftp://localhost:10019/casamplerestapiservice/;is malformed. The instance of casamplerestapiservice will not be created: Invalid protocol",
        "https:///casamplerestapiservice/;does not contain a hostname. The instance of casamplerestapiservice will not be created",
        "https://host/casamplerestapiservice/;does not contain a port number. The instance of casamplerestapiservice will not be created"
    }, delimiter = ';')
    void givenIncorrectUrl_whenTheDefinitionIsLoaded_thenErrorIsReturned(String url, String errorMessage) {
        String routedServiceYaml = "services:\n" +
            "    - serviceId: casamplerestapiservice\n" +
            "      instanceBaseUrls:\n" +
            "        - " + url + "\n";
        StaticRegistrationResult result = processServicesData(routedServiceYaml);
        assertThatNoInstanceIsCreatedAndCorrectMessageIsProduced(result, "The URL " + url + " " + errorMessage);
    }

    @Test
    void givenListAmongCustomMetadata_whenDefinitionIsLoaded_thenErrorIsReturned() {

        var specificMessage = "List parsing is not supported";
        assertFullMessageIsCorrect(UNABLE_TO_PROCESS_STATIC_API_DEFINITION_DATA + ASTERISKS + APOST_SPACE_APOST + specificMessage + APOST, specificMessage);
    }

    @Test
    void givenUndefinedInstanceBaseUrls_whenDefinitionIsLoaded_thenErrorIsReturned() {
        String yaml =
            "services:\n" +
                "    - serviceId: casamplerestapiservice\n" +
                "      title: Title\n" +
                "      description: Description\n" +
                "      catalogUiTileId: tileid\n" +
                "      instanceBaseUrls:\n" +
                "catalogUiTiles:\n" +
                "    tileid:\n" +
                "        title: Tile Title\n" +
                "        description: Tile Description\n";
        StaticRegistrationResult result = processServicesData(yaml);

        assertThatNoInstanceIsCreatedAndCorrectMessageIsProduced(
            result,
            "The instanceBaseUrls parameter of casamplerestapiservice is not defined. The instance will not be created."
        );
    }

    @Test
    void givenNoInstanceInBaseUrls_whenDefinitionIsLoaded_thenErrorIsReturned() {
        String yaml =
            "services:\n" +
                "    - serviceId: casamplerestapiservice\n" +
                "      title: Title\n" +
                "      description: Description\n" +
                "      catalogUiTileId: tileid\n" +
                "      instanceBaseUrls:\n" +
                "      - \n" +
                "catalogUiTiles:\n" +
                "    tileid:\n" +
                "        title: Tile Title\n" +
                "        description: Tile Description\n";
        StaticRegistrationResult result = processServicesData(yaml);

        assertThatNoInstanceIsCreatedAndCorrectMessageIsProduced(
            result,
            "One of the instanceBaseUrl of casamplerestapiservice is not defined. The instance will not be created."
        );
    }

    private static Stream<Arguments> serviceIds() {
        return Stream.of(
            Arguments.of(""),
            Arguments.of("seRvic_E@")
        );
    }


    @ParameterizedTest
    @MethodSource("serviceIds")
    void givenInstanceWithWrongServiceId_whenDefinitionIsLoaded_thenErrorIsReturned(String serviceId) {
        String yaml =
            "services:\n" +
                "    - serviceId: " + serviceId + " \n" +
                "      title: Title\n" +
                "      description: Description\n" +
                "      catalogUiTileId: tileid\n" +
                "      instanceBaseUrls:\n" +
                "catalogUiTiles:\n" +
                "    tileid:\n" +
                "        title: Tile Title\n" +
                "        description: Tile Description\n";

        StaticRegistrationResult result = processServicesData(yaml);

        assertThatNoInstanceIsCreatedAndCorrectMessageIsProduced(
            result,
            "ServiceId is either not defined in the file '" + ASTERISKS + "' or not conformant. The instance will not be created."
        );
    }

    /**
     * Internal helper
     * Verify that no instance was created and that there was exactly one error produced with given message
     * The message is a combination of the standard part for all errors related to the data and specific message for
     *   each case.
     */
    private void assertThatNoInstanceIsCreatedAndCorrectMessageIsProduced(StaticRegistrationResult result, String specificMessage) {
        List<ServiceInstance> instances = result.getInstances();
        List<Message> errors = result.getErrors();

        assertThat(instances, hasSize(0));
        assertThat(errors, hasSize(1));

        final Message errorMsg = errors.get(0);
        assertFullMessageIsCorrect(errorMsg.getConvertedText(), specificMessage);
    }

    private void assertFullMessageIsCorrect(String actualFullMessage, String specificMessage) {
        String expectedError = String.format("Unable to process static API definition data: '%s' - '%s'", ASTERISKS, specificMessage);
        assertThat(actualFullMessage, is(expectedError));
    }

    @Test
    void givenInstanceDefinitionWithoutInstanceBaseUrls_whenStaticDefinitionIsProcessed_thenErrorIsReturned() {
        String yaml =
            "services:\n" +
                "    - serviceId: casamplerestapiservice\n" +
                "      title: Title\n" +
                "      description: Description\n" +
                "      catalogUiTileId: tileid\n" +
                "      instanceBaseUrls:\n" +
                "       - https://localhost:10012/casamplerestapiservice2\n" +
                "    - serviceId: casamplerestapiservice2\n" +
                "      title: Title\n" +
                "      description: Description\n" +
                "      catalogUiTileId: tileid\n" +
                "      instanceBaseUrls:\n" +
                "    - serviceId: casamplerestapiservice3\n" +
                "      title: Title\n" +
                "      description: Description\n" +
                "      catalogUiTileId: tileid\n" +
                "      instanceBaseUrls:\n" +
                "       - https://localhost:10012/casamplerestapiservice3\n" +
                "catalogUiTiles:\n" +
                "    tileid:\n" +
                "        title: Tile Title\n" +
                "        description: Tile Description\n";

        StaticRegistrationResult result = processServicesData(yaml);
        List<ServiceInstance> instances = result.getInstances();
        List<Message> errors = result.getErrors();

        assertThat(instances.size(), is(2));
        assertThat(errors, hasSize(1));

        final Message errorMsg = errors.get(0);
        assertFullMessageIsCorrect(errorMsg.getConvertedText(), "The instanceBaseUrls parameter of casamplerestapiservice2 is not defined. The instance will not be created.");
    }

    @Test
    void createInstancesWithMultipleYmls() {
        String yaml =
            "services:\n" +
                "    - serviceId: casamplerestapiservice\n" +
                "      title: Title\n" +
                "      description: Description\n" +
                "      catalogUiTileId: tileid\n" +
                "      instanceBaseUrls:\n" +
                "       - https://localhost:10012/casamplerestapiservice\n" +
                "catalogUiTiles:\n" +
                "    tileid:\n" +
                "        title: Tile Title\n" +
                "        description: Tile Description\n";
        String yaml2 =
            "services:\n" +
                "    - serviceId: casamplerestapiservice2\n" +
                "      title: Title\n" +
                "      description: Description\n" +
                "      catalogUiTileId: tileid\n" +
                "      instanceBaseUrls:\n" +
                "        \n" +
                "catalogUiTiles:\n" +
                "    tileid:\n" +
                "        title: Tile Title\n" +
                "        description: Tile Description\n";
        String yaml3 =
            "services:\n" +
                "    - serviceId: casamplerestapiservice3\n" +
                "      title: Title\n" +
                "      description: Description\n" +
                "      catalogUiTileId: tileid\n" +
                "      instanceBaseUrls:\n" +
                "       - https://localhost:10012/casamplerestapiservice3\n" +
                "catalogUiTiles:\n" +
                "    tileid:\n" +
                "        title: Tile Title\n" +
                "        description: Tile Description\n";

        Map<String, String> ymlSources = new HashMap<>();
        ymlSources.put("yaml", yaml);
        ymlSources.put("yaml1", yaml2);
        ymlSources.put("yaml2", yaml3);
        StaticRegistrationResult result = processServicesData(ymlSources);
        List<ServiceInstance> instances = result.getInstances();
        assertThat(instances.size(), is(2));

        final Message errorMsg = result.getErrors().get(0);
        assertThat(errorMsg.getConvertedText(), is(UNABLE_TO_PROCESS_STATIC_API_DEFINITION_DATA + ASTERISKS + "' - 'The instanceBaseUrls parameter of casamplerestapiservice2 is not defined. The instance will not be created.'"));
    }

    @Test
    void enableUnsecurePortIfHttp() {
        String routedServiceYaml = "services:\n" +
            "    - serviceId: casamplerestapiservice\n" +
            "      instanceBaseUrls:\n" +
            "        - http://localhost:10019/casamplerestapiservice/\n" +
            "      homePageRelativeUrl: api/v1/pets\n" +
            "      statusPageRelativeUrl: actuator/info\n" +
            "      healthCheckRelativeUrl: actuator/health\n" +
            "      routes:\n" +
            "        - gatewayUrl: api/v1\n" +
            "          serviceRelativeUrl: api/v1\n" +
            "        - gatewayUrl: api/v2\n" +
            "          serviceRelativeUrl: api/v2\n";

        StaticRegistrationResult result = processServicesData(routedServiceYaml);
        List<ServiceInstance> instances = result.getInstances();
        assertThat(instances.size(), is(1));
        assertFalse(instances.get(0).securePort().enabled());
        assertTrue(instances.get(0).port().enabled());
        assertEquals(10019, instances.get(0).port().port());
        assertEquals(0, instances.get(0).securePort().port());

    }

    @Test
    void shouldGenerateMetadataIfApiInfoIsNotNUll() {
        String routedServiceYaml = "services:\n" +
            "    - serviceId: casamplerestapiservice\n" +
            "      catalogUiTileId: static\n" +
            "      title: Petstore Sample API Service\n" +
            "      description: This is a sample server Petstore REST API service\n" +
            "      instanceBaseUrls:\n" +
            "        - http://localhost:10019\n" +
            "      routes:\n" +
            "        - gatewayUrl: api/v2\n" +
            "          serviceRelativeUrl: /v2\n" +
            "      apiInfo:\n" +
            "        - apiId: swagger.io.petstore\n" +
            "          gatewayUrl: api/v2\n" +
            "          swaggerUrl: http://localhost:8080/v2/swagger.json\n" +
            "          version: 2.0.0\n" +
            "\n" +
            "catalogUiTiles:\n" +
            "    static:\n" +
            "        title: Static API Services\n" +
            "        description: Services which demonstrate how to make an API service discoverable in the APIML ecosystem using YAML definitions\n";

        StaticRegistrationResult result = processServicesData(routedServiceYaml);
        List<ServiceInstance> instances = result.getInstances();
        assertEquals(1, instances.size());
        assertEquals(0, instances.get(0).securePort().port());
        assertEquals("CASAMPLERESTAPISERVICE", instances.get(0).appName());
        assertEquals("api/v2", instances.get(0).metadata().get(ROUTES + ".api-v2." + ROUTES_GATEWAY_URL));
        assertEquals("/v2", instances.get(0).metadata().get(ROUTES + ".api-v2." + ROUTES_SERVICE_URL));
        assertEquals("static", instances.get(0).metadata().get(CATALOG_ID));
        assertEquals("Petstore Sample API Service", instances.get(0).metadata().get(SERVICE_TITLE));
        assertEquals("2.0.0", instances.get(0).metadata().get(API_INFO + ".api-v2." + API_INFO_VERSION));
        assertEquals("1.0.0", instances.get(0).metadata().get(CATALOG_VERSION));
        assertEquals("Static API Services", instances.get(0).metadata().get(CATALOG_TITLE));
        assertEquals("http://localhost:8080/v2/swagger.json", instances.get(0).metadata().get(API_INFO + ".api-v2." + API_INFO_SWAGGER_URL));
        assertEquals("This is a sample server Petstore REST API service", instances.get(0).metadata().get(SERVICE_DESCRIPTION));
        assertEquals("STATIC-localhost:casamplerestapiservice:10019", instances.get(0).instanceId());
        assertEquals(0, result.getErrors().size());
    }

    @Test
    void shouldGiveErrorIfTileIdIsInvalid() {

        var specificMessage = "\"The API Catalog UI tile ID adajand is invalid. The service casamplerestapiservice will not have API Catalog UI tile\"";
        assertFullMessageIsCorrect(UNABLE_TO_PROCESS_STATIC_API_DEFINITION_DATA + ASTERISKS + APOST_SPACE_APOST + specificMessage + APOST, specificMessage);
    }

    @Test
    void findServicesWithTwoDirectories() {
        String pathOne = ClassLoader.getSystemResource("api-defs/").getPath();
        String pathTwo = ClassLoader.getSystemResource("ext-config/").getPath();
        StaticRegistrationResult result = serviceDefinitionProcessor.findStaticServicesData(pathOne + ";" + pathTwo);

        assertThat(result.getInstances().size(), is(5));
    }

    @Test
    void findServicesWithOneDirectory() {
        String pathOne = ClassLoader.getSystemResource("api-defs/").getPath();
        StaticRegistrationResult result = serviceDefinitionProcessor.findStaticServicesData(pathOne);

        assertThat(result.getInstances().size(), is(4));
    }

    @Test
    void findServicesWithSecondEmptyDirectory() {
        String pathOne = ClassLoader.getSystemResource("api-defs/").getPath();
        StaticRegistrationResult result = serviceDefinitionProcessor.findStaticServicesData(pathOne + ";");

        assertThat(result.getInstances().size(), is(4));
    }

    @Test
    void processServicesDataWithAuthenticationMetadata() {
        String routedServiceYaml = "services:\n" +
            "    - serviceId: casamplerestapiservice\n" +
            "      instanceBaseUrls:\n" +
            "        - https://localhost:10019/casamplerestapiservice/\n" +
            "      authentication:\n" +
            "        scheme: httpBasicPassTicket\n" +
            "        applid: TSTAPPL\n";
        StaticRegistrationResult result = processServicesData(routedServiceYaml);
        assertEquals(new ArrayList<>(), result.getErrors());
        List<ServiceInstance> instances = result.getInstances();
        assertEquals(1, instances.size());
        assertEquals("httpBasicPassTicket", instances.get(0).metadata().get(AUTHENTICATION_SCHEME));
        assertEquals("TSTAPPL", instances.get(0).metadata().get(AUTHENTICATION_APPLID));
    }

    @Test
    void processServicesDataWithInvalidAuthenticationScheme() {
        String routedServiceYaml = "services:\n" +
            "    - serviceId: casamplerestapiservice\n" +
            "      instanceBaseUrls:\n" +
            "        - https://localhost:10019/casamplerestapiservice/\n" +
            "      authentication:\n" +
            "        scheme: bad\n";
        StaticRegistrationResult result = processServicesData(routedServiceYaml);
        assertEquals(1, result.getErrors().size());
        List<ServiceInstance> instances = result.getInstances();
        assertEquals(0, instances.size());
    }

    @Test
    void additionalServiceMetadata() {
        String routedServiceYaml =
            "additionalServiceMetadata:\n" +
            "    - serviceId: testService\n" +
            "      mode: FORCE_UPDATE\n" +
            "      title: testServiceTitle\n" +
            "      description: testServiceDescription\n" +
            "      authentication:\n" +
            "           scheme: httpBasicPassTicket\n" +
            "           applid: TSTAPPL\n" +
            "      healthCheckRelativeUrl: actuator/health\n" +
            "      routes:\n" +
            "           - gatewayUrl: api/v1\n" +
            "           - gatewayUrl: api/v2\n" +
            "      apiInfo:\n" +
            "           - apiId: apiId1\n" +
            "             gatewayUrl: api/v1\n" +
            "             swaggerUrl: https://localhost:10012/discoverableclient/api-doc\n" +
            "           - apiId: apiId2\n" +
            "             gatewayUrl: api/v2\n" +
            "             swaggerUrl: https://localhost:10012/discoverableclient2/api-doc\n";
        StaticRegistrationResult result = processServicesData(routedServiceYaml);
        Map<String, ServiceOverrideData> asm = result.getAdditionalServiceMetadata();
        assertEquals(1, asm.size());
        assertTrue(asm.containsKey("testService"));

        ServiceOverrideData sod = asm.get("testService");
        assertEquals(ServiceOverride.Mode.FORCE_UPDATE, sod.getMode());

        Map<String, String> md = sod.getMetadata();

        assertEquals(15, md.size());

        assertEquals(CURRENT_VERSION, md.get(VERSION));
        assertEquals("testServiceTitle", md.get(SERVICE_TITLE));
        assertEquals("testServiceDescription", md.get(SERVICE_DESCRIPTION));

        // routes
        assertEquals("api/v1", md.get("apiml.routes.api-v1.gatewayUrl"));
        assertEquals("api/v2", md.get("apiml.routes.api-v2.gatewayUrl"));

        // api info
        assertEquals("apiId1",md.get("apiml.apiInfo.api-v1.apiId"));
        assertEquals("api/v1", md.get("apiml.apiInfo.api-v1.gatewayUrl"));
        assertEquals("https://localhost:10012/discoverableclient/api-doc", md.get("apiml.apiInfo.api-v1.swaggerUrl"));
        assertEquals("apiId2",md.get("apiml.apiInfo.api-v2.apiId"));
        assertEquals("api/v2", md.get("apiml.apiInfo.api-v2.gatewayUrl"));
        assertEquals("https://localhost:10012/discoverableclient2/api-doc", md.get("apiml.apiInfo.api-v2.swaggerUrl"));

        assertEquals("httpBasicPassTicket", md.get(AUTHENTICATION_SCHEME));
        assertEquals("TSTAPPL", md.get(AUTHENTICATION_APPLID));
    }

    @Test
    void additionalServiceMetadataMulti() {
        String routedServiceYaml =
            "additionalServiceMetadata:\n" +
            "    - serviceId: service1\n" +
            "      mode: FORCE_UPDATE\n" +
            "      title: title1\n" +
            "    - serviceId: service1\n" +
            "      title: title2\n" +
            "    - serviceId: service3\n" +
            "      mode: FORCE_UPDATE\n" +
            "      title: title3\n";

        StaticRegistrationResult result = processServicesData( routedServiceYaml);
        Map<String, ServiceOverrideData> asm = result.getAdditionalServiceMetadata();

        assertEquals(2, asm.size());

        assertTrue(asm.containsKey("service1"));
        assertEquals(ServiceOverride.Mode.UPDATE, asm.get("service1").getMode());

        assertTrue(asm.containsKey("service3"));
        assertEquals(ServiceOverride.Mode.FORCE_UPDATE, asm.get("service3").getMode());

        assertEquals("title2", asm.get("service1").getMetadata().get(SERVICE_TITLE));
        var specificMessage = "Additional service metadata of service1 in processing file " + ASTERISKS + " were replaced for duplicities";
        assertFullMessageIsCorrect(UNABLE_TO_PROCESS_STATIC_API_DEFINITION_DATA + ASTERISKS + APOST_SPACE_APOST + specificMessage + APOST, specificMessage);
    }

    @Test
    void givenDirectoryThatCannotBeListed_whenFindStaticServicesData_thenErrorIsLogged() {
        ServiceDefinitionProcessor spiedProcessor = spy(serviceDefinitionProcessor);
        File unreadableDir = mock(File.class);
        when(unreadableDir.listFiles(ArgumentMatchers.<FilenameFilter>any())).thenReturn(null);
        doReturn(List.of(unreadableDir))
            .when(spiedProcessor)
            .getFiles(ArgumentMatchers.any(StaticRegistrationResult.class), ArgumentMatchers.anyString());

        StaticRegistrationResult result = spiedProcessor.findStaticServicesData("/mock/dir");

        assertThat(result.getInstances(), is(empty()));
        assertThat(result.getErrors(), hasSize(1));
        assertThat(result.getErrors().get(0).getConvertedText(), containsString(ASTERISKS));
    }

    @Test
    void givenUnexpectedException_whenFindStaticServicesData_thenErrorIsLogged() {
        ServiceDefinitionProcessor spiedProcessor = spy(serviceDefinitionProcessor);
        File failingDir = mock(File.class);
        when(failingDir.listFiles(ArgumentMatchers.<FilenameFilter>any()))
            .thenThrow(new RuntimeException("Simulated unexpected failure"));
        doReturn(List.of(failingDir))
            .when(spiedProcessor)
            .getFiles(ArgumentMatchers.any(StaticRegistrationResult.class), ArgumentMatchers.anyString());

        StaticRegistrationResult result = spiedProcessor.findStaticServicesData("/some/dir");

        assertThat(result.getInstances(), is(empty()));
        assertThat(result.getErrors(), hasSize(1));
        String errorText = result.getErrors().get(0).getConvertedText();
        assertThat(errorText, containsString(ASTERISKS));
        assertThat(errorText, containsString("Simulated unexpected failure"));
    }

    @Test
    void givenInvalidCustomMetadataInAdditionalServiceMetadata_whenProcessed_thenErrorIsLoggedWithAsterisks() {
        ServiceOverride serviceOverride = new ServiceOverride();
        serviceOverride.setServiceId("testService");
        serviceOverride.setCustomMetadata(Map.of("invalidList", List.of("item1", "item2")));

        Definition definition = new Definition();
        definition.setAdditionalServiceMetadata(List.of(serviceOverride));

        StaticRegistrationResult result = new StaticRegistrationResult();
        serviceDefinitionProcessor.process(result, "test.yml", definition);

        assertThat(result.getErrors(), hasSize(1));
        assertFullMessageIsCorrect(
            result.getErrors().get(0).getConvertedText(),
            "List parsing is not supported"
        );
    }
}

