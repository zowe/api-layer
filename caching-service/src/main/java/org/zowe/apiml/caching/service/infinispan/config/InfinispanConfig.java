/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.caching.service.infinispan.config;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.infinispan.commons.dataconversion.MediaType;
import org.infinispan.configuration.cache.CacheMode;
import org.infinispan.configuration.cache.ConfigurationBuilder;
import org.infinispan.configuration.cache.StorageType;
import org.infinispan.configuration.parsing.ConfigurationBuilderHolder;
import org.infinispan.configuration.parsing.ParserRegistry;
import org.infinispan.lock.EmbeddedClusteredLockManagerFactory;
import org.infinispan.lock.exception.ClusteredLockException;
import org.infinispan.manager.CacheContainer;
import org.infinispan.manager.DefaultCacheManager;
import org.infinispan.manager.EmbeddedCacheManager;
import org.infinispan.partitionhandling.AvailabilityException;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ResourceLoader;
import org.zowe.apiml.cache.PATRevocationStore;
import org.zowe.apiml.cache.Storage;
import org.zowe.apiml.caching.service.infinispan.ApimlSslKeyExchange;
import org.zowe.apiml.caching.service.infinispan.exception.InfinispanConfigException;
import org.zowe.apiml.caching.service.infinispan.storage.InfinispanStorage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.zowe.apiml.security.SecurityUtils.formatKeyringUrl;
import static org.zowe.apiml.security.SecurityUtils.isKeyring;

@Slf4j
@Configuration
@ConfigurationProperties(value = "caching.storage.infinispan")
public class InfinispanConfig implements InitializingBean, EnvironmentAware {

    private static final String KEYRING_PASSWORD = "password";

    private static final String ZWE_HAINSTANCE_ID = "ZWE_haInstance_id";
    private static final String HA_INSTANCE_ID_PROPERTY = "haInstance.id";
    private static final String HA_INSTANCES_PROPERTY = "ha-instances";
    private static final String ZWE_WORKSPACE_DIR = "ZWE_zowe_workspaceDirectory";
    private static final String WORKSPACE_DIR_PROPERTY = "zowe.workspaceDirectory";
    public static final String CACHE_ZOWE = "zoweCache";

    /** @deprecated only for the legacy cache for personal access tokens. */
    @Deprecated(since = "3.6.0") // scheduled for removal with the legacy read path
    private static final String LOCK_ZOWE_INVALIDATED = "zoweInvalidatedTokenLock";

    /**
     * legacy cache for personal access tokens
     *
     * @deprecated superseded by {@link #CACHE_ZOWE_INVALIDATED_TOKEN_ITEM}.
     */
    @Deprecated(since = "3.6.0") // scheduled for removal with the legacy read path
    public static final String CACHE_ZOWE_INVALIDATED_TOKEN = "zoweInvalidatedTokenCache";

    public static final String CACHE_ZOWE_INVALIDATED_TOKEN_ITEM = "zoweInvalidatedTokenItemCache";

    private static final long SMALL_CACHE_SIZE = 10;
    private static final long BIG_CACHE_SIZE = 1000;

    private static final Duration REVOCATION_MAX_TTL = Duration.ofDays(PATRevocationStore.RULE_RETENTION_DAYS);

    @Value("${caching.storage.infinispan.standalone:false}")
    private boolean standalone;

    @Value("${caching.storage.infinispan.initialHosts:}")
    private String initialHosts;

    @Value("${server.ssl.keyStoreType}")
    private String keyStoreType;

    @Value("${server.ssl.keyStore}")
    private String keyStore;

    @Value("${server.ssl.keyStorePassword}")
    private String keyStorePass;

    @Value("${server.ssl.trustStoreType}")
    private String trustStoreType;

    @Value("${server.ssl.trustStore}")
    private String trustStore;

    @Value("${server.ssl.trustStorePassword}")
    private String trustStorePass;

    @Value("${jgroups.bind.port:7600}")
    private String port;

    @Value("${jgroups.bind.address:localhost}")
    private String address;

    @Value("${jgroups.keyExchange.socketTimeout:5000}")
    private String keyExchangeSocketTimeout;

    @Value("${jgroups.keyExchange.port:7601}")
    private String keyExchangePort;

    @Value("${jgroups.tcp.diag.enabled:false}")
    private String tcpDiagEnabled;

    @Value("${jgroups.tcpping.num_discovery_runs:20}")
    private int discoveryRuns;

    @Value("${attlsEnabledOnInfinispanTest:${server.attlsServer.enabled:false}}")
    private boolean isServerAttlsEnabled;

    @Value("${caching.storage.infinispan.distributedSyncTimeoutSecs:360}")
    private int distributedSyncTimeout;

    @Value("${caching.storage.infinispan.numSegments:256}")
    private int numSegments;

    @Value("${apiml.service.hostname:localhost}")
    private String hostname;

    @Value("${caching.storage.infinispan.revocationStore.maxCount:100000}")
    private long revocationStoreMaxCount;

    @Value("${caching.storage.infinispan.revocationStore.sizeWarningThreshold:50000}")
    private long revocationStoreSizeWarningThreshold;

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        updateKeyring();
    }

    private String getInitialHosts() {
        return getInitialHosts(environment, System.getenv());
    }

    String getInitialHosts(Environment springEnv, Map<String, String> env) {
        if (StringUtils.isNotEmpty(initialHosts)) {
            return initialHosts;
        }

        Map<String, String> hostByInstance = new LinkedHashMap<>();
        bindMap(springEnv, HA_INSTANCES_PROPERTY).forEach((instance, rawConfig) -> {
            if (rawConfig instanceof Map<?, ?> config && config.get("hostname") != null) {
                String host = String.valueOf(config.get("hostname"));
                if (StringUtils.isNotBlank(host)) {
                    hostByInstance.put(instance, host);
                }
            }
        });

        if (env != null) {
            Pattern haHostname = Pattern.compile("^ZWE_haInstances_(\\w+)_hostname$");
            env.forEach((key, value) -> {
                var matcher = haHostname.matcher(key);
                if (matcher.matches() && StringUtils.isNotBlank(value)) {
                    hostByInstance.put(matcher.group(1), value);
                }
            });
        }

        initialHosts = hostByInstance.values().stream()
            .map(h -> String.format("%s[%s]", h, port))
            .collect(Collectors.joining(","));

        if (StringUtils.isBlank(initialHosts)) {
            initialHosts = String.format("%s[%s]", hostname, port);
        }

        return initialHosts;
    }

    @PostConstruct
    void updateKeyring() {
        if (isKeyring(keyStore)) {
            keyStore = formatKeyringUrl(keyStore);
            if (StringUtils.isBlank(keyStorePass)) keyStorePass = KEYRING_PASSWORD;
        }
        if (isKeyring(trustStore)) {
            trustStore = formatKeyringUrl(trustStore);
            if (StringUtils.isBlank(trustStorePass)) trustStorePass = KEYRING_PASSWORD;
        }
    }

    static String getRootFolder() {
        // using getenv().get is because of system compatibility (see non-case sensitive on Windows)
        String instanceId = System.getenv().get(ZWE_HAINSTANCE_ID);
        if (StringUtils.isBlank(instanceId)) {
            instanceId = "localhost";
        }

        String workspaceFolder = System.getenv().get(ZWE_WORKSPACE_DIR);
        if (StringUtils.isBlank(workspaceFolder)) {
            return Paths.get("caching-service", instanceId).toString();
        } else {
            return Paths.get(workspaceFolder, "caching-service", instanceId).toString();
        }
    }

    String resolveRootFolder() {
        return resolveRootFolder(environment, System.getenv());
    }

    String resolveRootFolder(Environment springEnv, Map<String, String> env) {
        String springInstanceId = springEnv != null ? springEnv.getProperty(HA_INSTANCE_ID_PROPERTY) : null;
        String springWorkspaceDir = springEnv != null ? springEnv.getProperty(WORKSPACE_DIR_PROPERTY) : null;
        if (StringUtils.isBlank(springInstanceId) && StringUtils.isBlank(springWorkspaceDir)
            && env == System.getenv()) {
            return getRootFolder();
        }
        String instanceId = resolveSetting(springEnv, env, HA_INSTANCE_ID_PROPERTY, ZWE_HAINSTANCE_ID);
        if (StringUtils.isBlank(instanceId)) {
            instanceId = "localhost";
        }
        String workspaceFolder = resolveSetting(springEnv, env, WORKSPACE_DIR_PROPERTY, ZWE_WORKSPACE_DIR);
        if (StringUtils.isBlank(workspaceFolder)) {
            return Paths.get("caching-service", instanceId).toString();
        }
        return Paths.get(workspaceFolder, "caching-service", instanceId).toString();
    }

    private String resolveSetting(Environment springEnv, Map<String, String> env,
                                  String propertyKey, String envKey) {
        if (env != null && env.get(envKey) != null) {
            return env.get(envKey);
        }
        return springEnv != null ? springEnv.getProperty(propertyKey) : null;
    }

    private Map<String, Object> bindMap(Environment springEnv, String prefix) {
        if (springEnv == null) {
            return Map.of();
        }
        try {
            return Binder.get(springEnv)
                .bind(prefix, Bindable.mapOf(String.class, Object.class))
                .orElse(Map.of());
        } catch (BindException e) {
            log.debug("Ignoring non-map configuration under {}", prefix, e);
            return Map.of();
        }
    }

    public String getInfinispanConfigFile() {
        if (standalone) {
            return "infinispan-standalone.xml";
        }
        return isServerAttlsEnabled ? "infinispan-attls.xml" : "infinispan.xml";
    }

    private String loadInfinispanConfigFile(ResourceLoader resourceLoader) {
        String fileName = getInfinispanConfigFile();
        try (var inputStream = resourceLoader.getResource("classpath:" + fileName).getInputStream()) {
            String config = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
            config = config.replace("jgroup:SSL_KEY_EXCHANGE", ApimlSslKeyExchange.class.getCanonicalName());
            return config;
        } catch (IOException ioe) {
            throw new InfinispanConfigException("Can't read configuration file", ioe);
        }
    }

    private ConfigurationBuilderHolder getCacheManagerConfig(ResourceLoader resourceLoader) {
        String config = loadInfinispanConfigFile(resourceLoader);
        ConfigurationBuilderHolder holder = new ParserRegistry().parse(config, MediaType.APPLICATION_XML);
        holder.getGlobalConfigurationBuilder().globalState().persistentLocation(resolveRootFolder()).enable();
        holder.newConfigurationBuilder("default")
            .persistence()
            .addSoftIndexFileStore()
            .clustering()
            .cacheMode(getPersistentCacheMode())
            .hash().numSegments(numSegments);
        holder.getGlobalConfigurationBuilder().defaultCacheName("default");
        if (!standalone) {
            holder.getGlobalConfigurationBuilder().transport().stack("prod").distributedSyncTimeout(distributedSyncTimeout, TimeUnit.SECONDS);
        }
        return holder;
    }

    private CacheMode getPersistentCacheMode() {
        return standalone ? CacheMode.LOCAL : CacheMode.REPL_SYNC;
    }

    void validateStandaloneConfiguration(Map<String, String> environment, String component) {
        validateStandaloneConfiguration(this.environment, environment, component);
    }

    void validateStandaloneConfiguration(Environment springEnv, Map<String, String> env, String component) {
        var instances = new TreeSet<String>();
        var enabledOverrides = new HashMap<String, String>();
        String hyphenComponent = component.replace('_', '-');
        collectHaInstancesFromEnvironment(springEnv, component, hyphenComponent, instances, enabledOverrides);

        // Zowe requires sysname on HA instances. Component-level hostname settings must not
        // be mistaken for additional instance IDs in the flattened environment.
        Pattern instanceProperty = Pattern.compile("^ZWE_haInstances_(\\w+)_(sysname|components_" + component + "_enabled)$");
        if (env != null) {
            env.forEach((key, value) -> {
                var matcher = instanceProperty.matcher(key);
                if (matcher.matches()) {
                    String instance = matcher.group(1);
                    instances.add(instance);
                    if (matcher.group(2).startsWith("components_")) {
                        enabledOverrides.put(instance, value);
                    }
                }
            });
        }

        String currentInstance = resolveSetting(springEnv, env, HA_INSTANCE_ID_PROPERTY, ZWE_HAINSTANCE_ID);
        // ZWE_components_* already includes the current instance's overrides. It is a reliable
        // default for other instances only when the current instance has no enabled override.
        boolean canUseDefault = enabledOverrides.isEmpty() || instances.stream()
            .anyMatch(instance -> instance.equalsIgnoreCase(currentInstance) && !enabledOverrides.containsKey(instance));
        String defaultEnabled = canUseDefault
            ? resolveComponentEnabled(springEnv, env, component, hyphenComponent)
            : null;
        var enabledInstances = instances.stream()
            .filter(instance -> Boolean.parseBoolean(enabledOverrides.getOrDefault(instance, defaultEnabled)))
            .toList();
        if (enabledInstances.size() > 1) {
            throw new InfinispanConfigException("caching.storage.infinispan.standalone=true cannot be used with multiple enabled "
                + hyphenComponent + " instances: " + enabledInstances
                + ". Set standalone=false to share cached data and token revocations, or enable only one instance.");
        }
        if (instances.size() > 1 && instances.stream().anyMatch(instance ->
            enabledOverrides.getOrDefault(instance, defaultEnabled) == null)) {
            log.warn("Standalone Infinispan cannot determine whether other {} instances are enabled. "
                + "Verify that only one instance owns the cache; cached data and token revocations are not replicated.",
                hyphenComponent);
        }
    }

    private void collectHaInstancesFromEnvironment(Environment springEnv, String component, String hyphenComponent,
                                                   Set<String> instances, Map<String, String> enabledOverrides) {
        bindMap(springEnv, HA_INSTANCES_PROPERTY).forEach((instance, rawConfig) -> {
            if (!(rawConfig instanceof Map<?, ?> config)) {
                return;
            }
            if (config.containsKey("sysname")) {
                instances.add(instance);
            }
            if (config.get("components") instanceof Map<?, ?> components) {
                Object compObj = components.get(hyphenComponent);
                if (!(compObj instanceof Map<?, ?>) && !hyphenComponent.equals(component)) {
                    compObj = components.get(component);
                }
                if (compObj instanceof Map<?, ?> compConfig && compConfig.get("enabled") != null) {
                    instances.add(instance);
                    enabledOverrides.put(instance, String.valueOf(compConfig.get("enabled")));
                }
            }
        });
    }

    private String resolveComponentEnabled(Environment springEnv, Map<String, String> env,
                                           String component, String hyphenComponent) {
        String envValue = env != null ? env.get("ZWE_components_" + component + "_enabled") : null;
        if (envValue != null) {
            return envValue;
        }
        if (springEnv == null) {
            return null;
        }
        String value = springEnv.getProperty("components." + hyphenComponent + ".enabled");
        if (value == null && !hyphenComponent.equals(component)) {
            value = springEnv.getProperty("components." + component + ".enabled");
        }
        return value;
    }

    private ConfigurationBuilder getPersistentCacheConfig() {
        ConfigurationBuilder builder = new ConfigurationBuilder();
        builder
            .encoding().mediaType(MediaType.APPLICATION_JBOSS_MARSHALLING_TYPE)
            .persistence()
            .addSoftIndexFileStore()
            .clustering()
            .cacheMode(getPersistentCacheMode())
            .hash().numSegments(numSegments);
        return builder;
    }

    private ConfigurationBuilder getRevocationCacheConfig() {
        ConfigurationBuilder builder = new ConfigurationBuilder();
        builder
            .encoding().mediaType(MediaType.APPLICATION_JBOSS_MARSHALLING_TYPE)
            .memory()
            .maxCount(revocationStoreMaxCount)
            .persistence()
            .addSoftIndexFileStore()
            .clustering()
            .cacheMode(getPersistentCacheMode())
            .hash().numSegments(numSegments);
        return builder;
    }

    private ConfigurationBuilder getSimpleCacheConfig(long maxCount, Duration lifeSpan) {
        ConfigurationBuilder builder = new ConfigurationBuilder();
        builder
            .encoding().mediaType(MediaType.APPLICATION_JBOSS_MARSHALLING_TYPE)
            .memory()
            .storage(StorageType.OFF_HEAP)
            .maxCount(maxCount)
            .simpleCache(true)
            .expiration()
            .lifespan(lifeSpan.toSeconds(), TimeUnit.SECONDS);
        return builder;
    }

    private void configureClusterProperties() {
        System.setProperty("jgroups.tcpping.initial_hosts", getInitialHosts());
        System.setProperty("jgroups.tcpping.num_discovery_runs", String.valueOf(discoveryRuns));
        System.setProperty("jgroups.bind.port", port);
        System.setProperty("jgroups.bind.address", address);
        System.setProperty("jgroups.keyExchange.socketTimeout", keyExchangeSocketTimeout);
        System.setProperty("jgroups.keyExchange.port", keyExchangePort);
        System.setProperty("jgroups.tcp.diag.enabled", String.valueOf(Boolean.parseBoolean(tcpDiagEnabled)));

        System.setProperty("infinispan.ssl.keyStoreType", keyStoreType);
        System.setProperty("infinispan.ssl.keyStore", keyStore);
        System.setProperty("infinispan.ssl.keyStorePassword", keyStorePass);

        System.setProperty("infinispan.ssl.trustStoreType", trustStoreType);
        System.setProperty("infinispan.ssl.trustStore", trustStore);
        System.setProperty("infinispan.ssl.trustStorePassword", trustStorePass);
    }

    @Bean(destroyMethod = "stop")
    LazyCacheManager cacheManager(ResourceLoader resourceLoader) {
        if (standalone) {
            validateStandaloneConfiguration(System.getenv(), "apiml");
        } else {
            configureClusterProperties();
        }

        var caches = new HashMap<String, ConfigurationBuilder>();
        caches.put(CACHE_ZOWE, getPersistentCacheConfig());
        caches.put(CACHE_ZOWE_INVALIDATED_TOKEN_ITEM, getRevocationCacheConfig());
        caches.put(CACHE_ZOWE_INVALIDATED_TOKEN, getPersistentCacheConfig());

            caches.put("invalidatedJwtTokens", getPersistentCacheConfig());

            // 1 minute to force zosmf tokens validation against zosmf for invalidated tokens
            caches.put("validatedJwtTokens", getSimpleCacheConfig(BIG_CACHE_SIZE, Duration.ofMinutes(1)));

            //Small local caches
            caches.put("zosmfAuthenticationEndpoint", getSimpleCacheConfig(SMALL_CACHE_SIZE, Duration.ofHours(1)));
            caches.put("zosmfInfo", getSimpleCacheConfig(SMALL_CACHE_SIZE, Duration.ofHours(1)));
            caches.put("zosmfJwtEndpoint", getSimpleCacheConfig(SMALL_CACHE_SIZE, Duration.ofHours(1)));

            //Big local caches
            caches.put("trustedCertificates", getSimpleCacheConfig(BIG_CACHE_SIZE, Duration.ofHours(1)));
            caches.put("parseOIDCToken", getSimpleCacheConfig(BIG_CACHE_SIZE, Duration.ofSeconds(20)));
            caches.put("validationOIDCToken", getSimpleCacheConfig(BIG_CACHE_SIZE, Duration.ofSeconds(20)));

        return new LazyCacheManager(getCacheManagerConfig(resourceLoader), caches);
    }

    /**
     * Nothing <em>takes</em> the lock anymore. It existed to serialize the whole-map
     * read-modify-write of the previous layout; with one entry per item every write is a single atomic
     * {@code put} and every removal a compare-and-remove, so nothing needs cluster-wide mutual exclusion.
     */
    @Deprecated(since = "3.6.0") // scheduled for removal with the legacy read path
    private void defineLegacyLock(CacheContainer cacheManager) {
        EmbeddedCacheManager cm = (cacheManager instanceof LazyCacheManager lazyCacheManager)
            ? lazyCacheManager.getOriginal() : (EmbeddedCacheManager) cacheManager;
        try {
            EmbeddedClusteredLockManagerFactory.from(cm).defineLock(LOCK_ZOWE_INVALIDATED);
            } catch (AvailabilityException | ClusteredLockException e) {
                // Nothing on this node needs it, so this is not fatal here.
            log.debug("Cannot define the legacy clustered lock", e);
        }
    }

    @Bean(destroyMethod = "onShutdown")
    StandaloneStateTracker standaloneStateTracker(LazyCacheManager cacheManager) {
        return new StandaloneStateTracker(Paths.get(resolveRootFolder()), standalone, cacheManager, Clock.systemUTC());
    }

    @Bean
    public Storage storage(DefaultCacheManager cacheManager, ObjectProvider<MeterRegistry> meterRegistry) {
        if (!standalone) {
            defineLegacyLock(cacheManager);
        }
        var storage = new InfinispanStorage(
            cacheManager,
            REVOCATION_MAX_TTL.toSeconds(),
            revocationStoreSizeWarningThreshold
        );
        meterRegistry.ifAvailable(registry -> Gauge
            .builder("apiml.caching.revocationStore.size", storage, InfinispanStorage::getLastObservedRevocationStoreSize)
            .description("Entries in the personal access token revocation store, as of the last sample taken on write")
            .register(registry));
        return storage;
    }

}
