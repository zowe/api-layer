/*
 * This program and the accompanying materials are made available under the terms of the
 * Eclipse Public License v2.0 which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Copyright Contributors to the Zowe Project.
 */

package org.zowe.apiml.discovery.eureka;

import com.netflix.appinfo.ApplicationInfoManager;
import com.netflix.discovery.EurekaClientConfig;
import com.netflix.discovery.converters.wrappers.CodecWrapper;
import com.netflix.discovery.provider.DiscoveryJerseyProvider;
import com.netflix.discovery.shared.transport.jersey3.EurekaIdentityHeaderFilter;
import com.netflix.discovery.shared.transport.jersey3.EurekaJersey3Client;
import com.netflix.discovery.shared.transport.jersey3.EurekaJersey3ClientImpl;
import com.netflix.eureka.EurekaServerConfig;
import com.netflix.eureka.EurekaServerIdentity;
import com.netflix.eureka.cluster.HttpReplicationClient;
import com.netflix.eureka.cluster.PeerEurekaNode;
import com.netflix.eureka.cluster.PeerEurekaNodes;
import com.netflix.eureka.registry.PeerAwareInstanceRegistry;
import com.netflix.eureka.resources.ServerCodecs;
import com.netflix.eureka.transport.Jersey3DynamicGZIPContentEncodingFilter;
import com.netflix.eureka.transport.Jersey3ReplicationClient;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.core.HttpHeaders;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.DefaultSchemePortResolver;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.routing.DefaultRoutePlanner;
import org.apache.hc.client5.http.socket.ConnectionSocketFactory;
import org.apache.hc.client5.http.socket.PlainConnectionSocketFactory;
import org.apache.hc.client5.http.ssl.DefaultHostnameVerifier;
import org.apache.hc.client5.http.ssl.NoopHostnameVerifier;
import org.apache.hc.client5.http.ssl.SSLConnectionSocketFactory;
import org.apache.hc.core5.http.config.RegistryBuilder;
import org.glassfish.jersey.apache5.connector.Apache5ClientProperties;
import org.glassfish.jersey.apache5.connector.Apache5HttpClientBuilderConfigurator;
import org.glassfish.jersey.client.ClientConfig;
import org.glassfish.jersey.client.ClientProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.cloud.netflix.eureka.server.EurekaServerConfigBean;
import org.springframework.context.ApplicationListener;
import org.springframework.web.util.UriComponentsBuilder;
import org.zowe.apiml.product.eureka.client.ApimlPeerEurekaNode;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import java.io.UnsupportedEncodingException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import static com.netflix.discovery.util.DiscoveryBuildInfo.buildVersion;

@Slf4j
public class RefreshablePeerEurekaNodes extends PeerEurekaNodes
    implements ApplicationListener<EnvironmentChangeEvent> {

    private static final String USER_AGENT = "Java-EurekaClient-Replication";

    @Value("${apiml.discovery.userid:}")
    private String eurekaUserId;

    @Value("${apiml.discovery.password:}")
    private String eurekaPassword;

    @Value("${apiml.security.ssl.nonStrictVerifySslCertificatesOfServices:false}")
    private boolean nonStrictVerifySslCertificatesOfServices;

    @Value("${server.address:0.0.0.0}")
    private String address;

    private Collection<ClientRequestFilter> replicationClientAdditionalFilters;
    private SSLContext secureSslContext;
    private int maxPeerRetries;
    private final boolean isClientAttlsEnabled;

    public RefreshablePeerEurekaNodes(final PeerAwareInstanceRegistry registry,
                                      final EurekaServerConfig serverConfig,
                                      final EurekaClientConfig clientConfig, final ServerCodecs serverCodecs,
                                      final ApplicationInfoManager applicationInfoManager,
                                      final Collection<ClientRequestFilter> replicationClientAdditionalFilters,
                                      final @Qualifier("secureSslContext") SSLContext secureSslContext,
                                      final int maxPeerRetries,
                                      final boolean isClientAttlsEnabled) {
        super(registry, serverConfig, clientConfig, serverCodecs,
            applicationInfoManager);
        this.replicationClientAdditionalFilters = replicationClientAdditionalFilters;
        this.secureSslContext = secureSslContext;
        this.maxPeerRetries = maxPeerRetries;
        this.isClientAttlsEnabled = isClientAttlsEnabled;
    }

    @Override
    public PeerEurekaNode createPeerEurekaNode(String peerEurekaNodeUrl) {
        HttpReplicationClient replicationClient = createReplicationClient(serverConfig, serverCodecs, peerEurekaNodeUrl, replicationClientAdditionalFilters);


        String targetHost = hostFromUrl(peerEurekaNodeUrl);
        if (targetHost == null) {
            targetHost = "host";
        }
        return new ApimlPeerEurekaNode(registry, targetHost, peerEurekaNodeUrl, replicationClient, serverConfig, maxPeerRetries);
    }

    private int getPort(int defaultPort) {
        var propertyResolver = ((EurekaServerConfigBean) this.serverConfig).getPropertyResolver();
        return Stream.of(
                "apiml.internal-discovery.port",
                "apiml.service.port"
            )
            .map(propertyResolver::getProperty)
            .filter(Objects::nonNull)
            .map(Integer::parseInt)
            .findFirst()
            .orElse(defaultPort);
    }

    @Override
    public boolean isThisMyUrl(String url) {
        int urlPort = URI.create(url).getPort();
        int instancePort = getPort(urlPort);
        return (urlPort == instancePort) && super.isThisMyUrl(url);
    }

    private Jersey3ReplicationClient createReplicationClient(EurekaServerConfig config,
                                                             ServerCodecs serverCodecs, String serviceUrl, Collection<ClientRequestFilter> additionalFilters) {
        String name = Jersey3ReplicationClient.class.getSimpleName() + ": " + serviceUrl + "apps/: ";

        EurekaJersey3Client jerseyClient;
        try {
            String hostname;
            try {
                hostname = new URL(serviceUrl).getHost();
            } catch (MalformedURLException e) {
                hostname = serviceUrl;
            }

            String jerseyClientName = "Discovery-PeerNodeClient-" + hostname;
            var fullJsonCodec = serverCodecs.getFullJsonCodec();
            EurekaJersey3ClientImpl.EurekaJersey3ClientBuilder clientBuilder = new CustomEurekaJersey3ClientBuilder(fullJsonCodec, config)
                .withClientName(jerseyClientName).withUserAgent(USER_AGENT)
                .withEncoderWrapper(fullJsonCodec)
                .withDecoderWrapper(fullJsonCodec)
                .withConnectionTimeout(config.getPeerNodeConnectTimeoutMs())
                .withReadTimeout(config.getPeerNodeReadTimeoutMs())
                .withMaxConnectionsPerHost(config.getPeerNodeTotalConnectionsPerHost())
                .withMaxTotalConnections(config.getPeerNodeTotalConnections())
                .withConnectionIdleTimeout(config.getPeerNodeConnectionIdleTimeoutSeconds());

            if (serviceUrl.startsWith("https://") && "true"
                .equals(System.getProperty("com.netflix.eureka.shouldSSLConnectionsUseSystemSocketFactory"))) {
                clientBuilder.withSystemSSLConfiguration();
            }
            jerseyClient = clientBuilder.build();
        } catch (Throwable e) {
            throw new RuntimeException("Cannot Create new Replica Node :" + name, e);
        }

        String ip = null;
        try {
            ip = InetAddress.getLocalHost().getHostAddress();
        } catch (UnknownHostException e) {
            log.warn("Cannot find localhost ip", e);
        }
        Client jerseyApacheClient = jerseyClient.getClient();
        jerseyApacheClient.register(new Jersey3DynamicGZIPContentEncodingFilter(config));

        for (ClientRequestFilter filter : additionalFilters) {
            jerseyApacheClient.register(filter);
        }

        EurekaServerIdentity identity = new EurekaServerIdentity(ip);
        jerseyApacheClient.register(new EurekaIdentityHeaderFilter(identity));

        return new Jersey3ReplicationClient(jerseyClient, serviceUrl);
    }

    @Override
    public void onApplicationEvent(final EnvironmentChangeEvent event) {
        if (shouldUpdate(event.getKeys())) {
            updatePeerEurekaNodes(resolvePeerUrls());
        }
    }

    /*
     * Check whether specific properties have changed.
     */
    protected boolean shouldUpdate(final Set<String> changedKeys) {
        assert changedKeys != null;

        // if eureka.client.use-dns-for-fetching-service-urls is true, then
        // service-url will not be fetched from environment.
        if (this.clientConfig.shouldUseDnsForFetchingServiceUrls()) {
            return false;
        }

        if (changedKeys.contains("eureka.client.region")) {
            return true;
        }

        for (final String key : changedKeys) {
            // property keys are not expected to be null.
            if (key.startsWith("eureka.client.service-url.")
                || key.startsWith("eureka.client.availability-zones.")) {
                return true;
            }
        }
        return false;
    }

    String setCredentials(String uri) {
        try {
            if (StringUtils.isBlank(eurekaUserId) || StringUtils.isBlank(eurekaPassword)) {
                return uri;
            }

            return UriComponentsBuilder.fromUri(new URI(uri))
                .userInfo(
                    String.format("%s:%s",
                        URLEncoder.encode(eurekaUserId, StandardCharsets.UTF_8.name()),
                        URLEncoder.encode(eurekaPassword, StandardCharsets.UTF_8.name())
                    )
                ).build().toUriString();
        } catch (UnsupportedEncodingException | URISyntaxException e) {
            log.warn("Cannot set credentials to the URL: {}", uri, e);
            return uri;
        }
    }

    @Override
    protected List<String> resolvePeerUrls() {
        return super.resolvePeerUrls()
            .stream().map(this::setCredentials)
            .toList();
    }

    class CustomEurekaJersey3ClientBuilder extends EurekaJersey3ClientImpl.EurekaJersey3ClientBuilder {
        private final CodecWrapper fullJsonCodec;
        private final EurekaServerConfig config;

        public CustomEurekaJersey3ClientBuilder(CodecWrapper fullJsonCodec, EurekaServerConfig config) {
            this.fullJsonCodec = fullJsonCodec;
            this.config = config;
        }

        @Override
        public EurekaJersey3Client build() {
            try {
                return new Apache5EurekaJersey3Client(
                    config.getPeerNodeConnectTimeoutMs(),
                    config.getPeerNodeReadTimeoutMs(),
                    config.getPeerNodeConnectionIdleTimeoutSeconds(),
                    new CustomClientConfig(fullJsonCodec, config));
            } catch (Throwable e) {
                throw new RuntimeException("Cannot create Jersey client ", e);
            }
        }

        class CustomClientConfig extends ClientConfig {

            HostnameVerifier getHostnameVerifier() {
                if (nonStrictVerifySslCertificatesOfServices) {
                    return NoopHostnameVerifier.INSTANCE;
                }
                return new DefaultHostnameVerifier();
            }

            public CustomClientConfig(CodecWrapper fullJsonCodec, EurekaServerConfig config) {
                DiscoveryJerseyProvider discoveryJerseyProvider = new DiscoveryJerseyProvider(fullJsonCodec, fullJsonCodec);
                register(discoveryJerseyProvider);

                // Common properties to all clients
                ConnectionSocketFactory socketFactory = new SSLConnectionSocketFactory(secureSslContext, getHostnameVerifier());
                var registry = RegistryBuilder.<ConnectionSocketFactory>create();
                registry.register("https", socketFactory);
                if (isClientAttlsEnabled) {
                    registry.register("http", new PlainConnectionSocketFactory());
                }

                var cm = new PoolingHttpClientConnectionManager(registry.build());
                cm.setDefaultMaxPerRoute(config.getPeerNodeTotalConnectionsPerHost());
                cm.setMaxTotal(config.getPeerNodeTotalConnections());
                property(Apache5ClientProperties.CONNECTION_MANAGER, cm);

                String fullUserAgentName = USER_AGENT + "/v" + buildVersion();
                // HttpClient 5 has no CoreProtocolPNames; the User-Agent is sent as a regular request header
                register((ClientRequestFilter) requestContext ->
                    requestContext.getHeaders().putSingle(HttpHeaders.USER_AGENT, fullUserAgentName));

                // bind outgoing connections to the configured local address (not possible via RequestConfig in HttpClient 5)
                try {
                    InetAddress localAddress = InetAddress.getByName(address);
                    register((Apache5HttpClientBuilderConfigurator) builder -> builder.setRoutePlanner(
                        new LocalAddressRoutePlanner(localAddress)));
                } catch (UnknownHostException e) {
                    log.warn("Failed to resolve host {}. Using default 0.0.0.0", address, e);
                }

                // To pin a client to specific server in case redirect happens, we handle redirects directly
                // (see DiscoveryClient.makeRemoteCall methods).
                property(Apache5ClientProperties.REQUEST_CONFIG,RequestConfig.custom()
                    .setRedirectsEnabled(false)
                    .build());
                property(ClientProperties.FOLLOW_REDIRECTS, Boolean.FALSE);
            }

        }

    }

    /**
     * Route planner adding the local address to each planned route, so the pooled connections are bound to it.
     */
    static class LocalAddressRoutePlanner extends DefaultRoutePlanner {
        private final InetAddress localAddress;

        LocalAddressRoutePlanner(InetAddress localAddress) {
            super(DefaultSchemePortResolver.INSTANCE);
            this.localAddress = localAddress;
        }

        @Override
        protected InetAddress determineLocalAddress(org.apache.hc.core5.http.HttpHost firstHop,
                                                    org.apache.hc.core5.http.protocol.HttpContext context) {
            return localAddress;
        }
    }

}
