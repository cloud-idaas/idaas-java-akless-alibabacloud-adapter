package com.cloud_idaas.adapter.alibabacloud.pam;

import com.cloud_idaas.core.cache.StaleValueBehavior;
import com.cloud_idaas.core.config.HttpConfiguration;
import com.cloud_idaas.core.config.IDaaSClientConfig;
import com.cloud_idaas.core.config.IdentityAuthenticationConfiguration;
import com.cloud_idaas.core.config.UserAgentContext;
import com.cloud_idaas.core.config.UserAgentConfig;
import com.cloud_idaas.core.domain.constants.ClientDeployEnvironmentEnum;
import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;
import com.cloud_idaas.core.exception.ClientException;
import com.cloud_idaas.core.exception.CredentialException;
import com.cloud_idaas.core.exception.HttpException;
import com.cloud_idaas.core.http.HttpResponse;
import com.cloud_idaas.core.util.TokenAuthnMethod;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

public class PamTransportTest {
    private static final String COMPONENT = "idaas-java-akless-alibabacloud-adapter/0.0.4-beta";
    private static final String STS_RESPONSE = "{\"cloudAccountRoleAccessCredential\":{\"alibabaCloudStsToken\":{\"accessKeyId\":\"sample\",\"accessKeySecret\":\"sample\",\"securityToken\":\"sample\",\"expiration\":\"2099-01-01T00:00:00Z\"}}}";
    private static final String JWT = "eyJhbGciOiJub25lIn0.eyJleHAiOjQxMDI0NDQ4MDB9.";

    private static IDaaSPamAlibabaCloudCredentialsProvider.Builder durationBuilder(AtomicReference<String> query) {
        HttpConfiguration http = new HttpConfiguration();
        http.setHttpClient(request -> {
            query.set(java.net.URI.create(request.getUrl()).getRawQuery());
            return new HttpResponse(200, STS_RESPONSE);
        });
        return IDaaSPamAlibabaCloudCredentialsProvider.builder(http).roleArn("role").idaasInstanceId("fixture")
                .developerApiEndpoint("example.invalid").oidcTokenProvider(() -> "fixture");
    }

    @Test
    void factoryRejectsInvalidDurationBeforeLookingUpCore() {
        IDaaSCredentialProviderFactory.reset();
        assertThrows(IllegalArgumentException.class,
                () -> IDaaSPamAklessCredentialFactory.getAlibabaCloudCredentialsProvider("role", 0));
        assertThrows(IllegalArgumentException.class,
                () -> IDaaSPamAklessCredentialFactory.getOSSV1CredentialProvider("role", 899));
        assertThrows(IllegalArgumentException.class,
                () -> IDaaSPamAklessCredentialFactory.getOSSV2CredentialProvider("role", 43201));
        assertThrows(IllegalArgumentException.class,
                () -> IDaaSPamAklessCredentialFactory.getSLSCredentialProvider("role", 0));
    }

    @Test
    void durationIsOnlySentWhenConfigured() {
        AtomicReference<String> query = new AtomicReference<>();
        IDaaSPamAlibabaCloudCredentialsProvider.Builder builder = durationBuilder(query);
        builder.build().refreshCredentials();
        assertEquals("cloudAccountRoleExternalId=role", query.get());
        for (int seconds : new int[]{900, 3600, 43200}) {
            builder.durationSeconds(seconds).build().refreshCredentials();
            assertTrue(java.util.Arrays.asList(query.get().split("&")).contains("durationSeconds=" + seconds));
        }
        builder.durationSeconds(null).build().refreshCredentials();
        assertEquals("cloudAccountRoleExternalId=role", query.get());
    }

    @Test
    void prefetchRunsOffCallerAndStaleRefreshRunsOnCaller() throws Exception {
        verifyRefreshThreads(true);
    }

    @Test
    void explicitBlockingPrefetchRunsOnCaller() throws Exception {
        verifyRefreshThreads(false);
    }

    private void verifyRefreshThreads(boolean useDefaultStrategy) throws Exception {
        Instant start = Instant.parse("2098-12-31T12:00:00Z");
        AtomicReference<Instant> now = new AtomicReference<>(start);
        Clock clock = new Clock() {
            public Instant instant() { return now.get(); }
            public ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
        };
        java.util.concurrent.CountDownLatch prefetched = new java.util.concurrent.CountDownLatch(1);
        AtomicReference<Thread> refreshThread = new AtomicReference<>();
        AtomicInteger attempts = new AtomicInteger();
        HttpConfiguration http = new HttpConfiguration();
        http.setHttpClient(request -> {
            if (attempts.incrementAndGet() == 1) return new HttpResponse(200, STS_RESPONSE);
            refreshThread.set(Thread.currentThread());
            prefetched.countDown();
            return new HttpResponse(503, "");
        });
        IDaaSPamAlibabaCloudCredentialsProvider.Builder builder = IDaaSPamAlibabaCloudCredentialsProvider.builder(http, clock)
                .durationSeconds(900).roleArn("role").idaasInstanceId("instance")
                .developerApiEndpoint("example.invalid").oidcTokenProvider(() -> "fixture");
        if (!useDefaultStrategy) builder.asyncCredentialUpdateEnabled(false);
        IDaaSPamAlibabaCloudCredentialsProvider provider = builder.build();
        Object original = provider.getCredentials();
        now.set(start.plusSeconds(8 * 3600 - 1));
        assertSame(original, provider.getCredentials());
        assertEquals(1, attempts.get());
        // The PAM response had 12 hours left, so prefetch starts exactly 8 hours later.
        now.set(start.plusSeconds(8 * 3600));
        assertSame(original, provider.getCredentials());
        assertTrue(prefetched.await(5, java.util.concurrent.TimeUnit.SECONDS));
        if (useDefaultStrategy) {
            assertNotSame(Thread.currentThread(), refreshThread.get());
        } else {
            assertSame(Thread.currentThread(), refreshThread.get());
        }
        // At 4/5, a failed synchronous refresh may still reuse the unexpired STS.
        now.set(start.plusSeconds(12 * 3600 * 4 / 5));
        assertSame(original, provider.getCredentials());
        assertSame(Thread.currentThread(), refreshThread.get());
        assertEquals(3, attempts.get());
    }

    @Test
    void rejectsDurationsOutsideTheEiamRange() {
        IDaaSPamAlibabaCloudCredentialsProvider.Builder builder = durationBuilder(new AtomicReference<>());
        assertThrows(IllegalArgumentException.class, () -> builder.durationSeconds(899).build());
        assertThrows(IllegalArgumentException.class, () -> builder.durationSeconds(43201).build());
    }

    @Test
    void legacyFieldAndSetterAffectSubsequentStsRequests() {
        AtomicReference<String> query = new AtomicReference<>();
        IDaaSPamAlibabaCloudCredentialsProvider provider = durationBuilder(query).build();
        assertEquals(3600, provider.getDurationSeconds());
        provider.durationSeconds = 1800;
        provider.refreshCredentials();
        assertTrue(java.util.Arrays.asList(query.get().split("&")).contains("durationSeconds=1800"));

        provider.durationSeconds = 899;
        provider.refreshCredentials();
        assertEquals("cloudAccountRoleExternalId=role", query.get());
        assertEquals(899, provider.getDurationSeconds());

        provider.setDurationSeconds(3600);
        assertThrows(IllegalArgumentException.class, () -> provider.setDurationSeconds(43201));
        provider.refreshCredentials();
        assertTrue(java.util.Arrays.asList(query.get().split("&")).contains("durationSeconds=3600"));
        provider.setDurationSeconds(900);
        provider.durationSeconds = 43201;
        provider.refreshCredentials();
        assertTrue(java.util.Arrays.asList(query.get().split("&")).contains("durationSeconds=900"));
    }

    @Test
    void missingOrUnfilteredVersionFallsBackWithoutBlockingAuthentication() {
        String expected = "idaas-java-akless-alibabacloud-adapter/unknown";
        assertEquals(expected, UserAgentConfig.component(IDaaSPamAlibabaCloudCredentialsProvider.class, "absent.properties",
                "idaas-java-akless-alibabacloud-adapter"));
        assertEquals(expected, UserAgentConfig.component(IDaaSPamAlibabaCloudCredentialsProvider.class, "fixtures/version.properties",
                "idaas-java-akless-alibabacloud-adapter"));
    }

    @Test
    void standaloneBuilderSendsOneUserAgentAndBearerHeaderOverHttp() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<Headers> captured = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            captured.set(exchange.getRequestHeaders());
            byte[] body = STS_RESPONSE.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (java.io.OutputStream output = exchange.getResponseBody()) {
                output.write(body);
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            HttpConfiguration http = new HttpConfiguration();
            http.setUserAgentHostnameEnabled(false);
            http.setUserAgentApplicationName("wire");
            AtomicReference<List<String>> upstream = new AtomicReference<>();
            String endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
            IDaaSPamAlibabaCloudCredentialsProvider provider = IDaaSPamAlibabaCloudCredentialsProvider.builder(http)
                    .developerApiEndpoint("  " + endpoint + "/// ")
                    .idaasInstanceId("fixture").roleArn("role")
                    .oidcTokenProvider(() -> {
                        upstream.set(UserAgentContext.currentComponents());
                        return "test-assertion";
                    })
                    .build();
            assertThrows(IllegalArgumentException.class, () -> provider.setDeveloperApiEndpoint("https://"));
            assertThrows(IllegalArgumentException.class, () -> provider.setDeveloperApiPath("//other.invalid"));
            provider.setDeveloperApiEndpoint(" example.invalid/// ");
            assertEquals("https://example.invalid", provider.getDeveloperApiEndpoint());
            provider.setDeveloperApiEndpoint(endpoint + "/");
            provider.setDeveloperApiPath(" custom/path ");
            http.setUserAgentApplicationName("changed");
            assertNotNull(UserAgentContext.withComponents(Collections.singletonList("test-wrapper/1"), provider::getCredentials));
            assertEquals(endpoint, provider.getDeveloperApiEndpoint());
            assertEquals("/custom/path", path.get());
            assertEquals(Collections.singletonList("Bearer test-assertion"), captured.get().get("Authorization"));
            List<String> ua = captured.get().get("User-Agent");
            assertEquals(1, ua.size());
            assertTrue(ua.get(0).contains("idaas-java-core-sdk/0.0.10-beta"));
            assertTrue(ua.get(0).contains("test-wrapper/1"));
            assertTrue(ua.get(0).contains("app/wire"));
            assertFalse(ua.get(0).contains("hostname/"));
            assertEquals(1, java.util.Arrays.stream(ua.get(0).split(" ")).filter(COMPONENT::equals).count());
            assertEquals(java.util.Arrays.asList("test-wrapper/1", COMPONENT), upstream.get());
            assertTrue(UserAgentContext.currentComponents().isEmpty());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void factoryKeepsTransportAndIdentityAcrossResetDuringWarmup(@TempDir Path directory) throws Exception {
        Path assertion = Files.write(directory.resolve("token"), JWT.getBytes(StandardCharsets.UTF_8));
        List<String> userAgents = new ArrayList<>();
        AtomicInteger pamCalls = new AtomicInteger();
        HttpConfiguration http = new HttpConfiguration();
        http.setConnectTimeout(4321);
        http.setReadTimeout(6789);
        http.setUserAgentHostnameEnabled(false);
        http.setUserAgentDeploymentEnvironment("test");
        http.setHttpClient(request -> {
            List<String> values = request.getHeaders().get("User-Agent");
            assertEquals(1, values.size());
            userAgents.add(values.get(0));
            if (request.getUrl().endsWith("/token")) {
                IDaaSClientConfig next = config(assertion, new HttpConfiguration());
                next.setDeveloperApiEndpoint("https://replacement.invalid");
                next.setIdaasInstanceId("replacement");
                IDaaSCredentialProviderFactory.reset();
                IDaaSCredentialProviderFactory.configure(next);
                return new HttpResponse(200, "{\"access_token\":\"fixture\",\"token_type\":\"Bearer\",\"expires_in\":3600}");
            }
            assertTrue(request.getUrl().startsWith("https://pam.example.invalid/v2/instance/"), request.getUrl());
            pamCalls.incrementAndGet();
            return new HttpResponse(200, STS_RESPONSE);
        });
        IDaaSClientConfig cfg = config(assertion, http);
        IDaaSCredentialProviderFactory.reset();
        try {
            IDaaSCredentialProviderFactory.configure(cfg);
            IDaaSPamAlibabaCloudCredentialsProvider provider = (IDaaSPamAlibabaCloudCredentialsProvider) IDaaSPamAklessCredentialFactory.getAlibabaCloudCredentialsProvider("role");
            assertEquals(4321, provider.getConnectTimeout());
            assertEquals(6789, provider.getReadTimeout());
            assertNotNull(provider.getCredentials());
            assertNotNull(provider.getCredentials());
            assertEquals(1, pamCalls.get());
            assertEquals(2, userAgents.size());
            for (String ua : userAgents) {
                assertTrue(ua.contains(COMPONENT), ua);
                assertTrue(ua.contains("deployment/test"), ua);
                assertFalse(ua.contains("hostname/"), ua);
            }
        } finally {
            IDaaSCredentialProviderFactory.reset();
        }
    }

    private static IDaaSClientConfig config(Path assertion, HttpConfiguration http) {
        IDaaSClientConfig cfg = new IDaaSClientConfig();
        cfg.setClientId("client");
        cfg.setIdaasInstanceId("instance");
        cfg.setIssuer("https://example.invalid");
        cfg.setTokenEndpoint("https://example.invalid/token");
        cfg.setDeveloperApiEndpoint("https://pam.example.invalid");
        cfg.setScope("demo|read");
        cfg.setHttpConfiguration(http);
        IdentityAuthenticationConfiguration auth = new IdentityAuthenticationConfiguration();
        auth.setAuthnMethod(TokenAuthnMethod.OIDC);
        auth.setClientDeployEnvironment(ClientDeployEnvironmentEnum.KUBERNETES);
        auth.setApplicationFederatedCredentialName("test");
        auth.setOidcTokenFilePath(assertion.toString());
        cfg.setAuthnConfiguration(auth);
        return cfg;
    }

    @Test
    void factoryAcceptsConfigurationWithoutHttpSection(@TempDir Path directory) throws Exception {
        Path assertion = Files.write(directory.resolve("token"), JWT.getBytes(StandardCharsets.UTF_8));
        IDaaSClientConfig cfg = config(assertion, null);
        cfg.getAuthnConfiguration().setAuthnMethod(TokenAuthnMethod.PLUGIN);
        cfg.getAuthnConfiguration().setPluginName("fixture-plugin");
        try {
            IDaaSCredentialProviderFactory.reset();
            IDaaSCredentialProviderFactory.configure(cfg);
            IDaaSPamAlibabaCloudCredentialsProvider provider = (IDaaSPamAlibabaCloudCredentialsProvider) IDaaSPamAklessCredentialFactory.getAlibabaCloudCredentialsProvider("role");
            assertEquals(new HttpConfiguration().getConnectTimeout(), provider.getConnectTimeout());
            assertEquals(new HttpConfiguration().getReadTimeout(), provider.getReadTimeout());
        } finally {
            IDaaSCredentialProviderFactory.reset();
        }
    }

    public static final class FixturePlugin implements com.cloud_idaas.core.provider.PluginCredentialProvider {
        @Override public String getName() { return "fixture-plugin"; }

        @Override public com.cloud_idaas.core.credential.IDaaSTokenResponse getIDaaSCredential(String scope) {
            com.cloud_idaas.core.credential.IDaaSTokenResponse token = new com.cloud_idaas.core.credential.IDaaSTokenResponse();
            token.setAccessToken("fixture-token");
            token.setExpiresIn(3600);
            return token;
        }
    }

    @Test
    void targetChangesIsolateCachedCredentialsAndInFlightRefreshes() throws Exception {
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        HttpConfiguration http = new HttpConfiguration();
        http.setHttpClient(request -> {
            calls.incrementAndGet();
            java.net.URI uri = java.net.URI.create(request.getUrl());
            if ("first.invalid".equals(uri.getHost())) {
                started.countDown();
                try {
                    assertTrue(release.await(10, java.util.concurrent.TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
            return new HttpResponse(200, STS_RESPONSE.replace("sample", uri.getHost() + uri.getPath()));
        });
        try (IDaaSPamAlibabaCloudCredentialsProvider provider = IDaaSPamAlibabaCloudCredentialsProvider.builder(http)
                .developerApiEndpoint("first.invalid").roleArn("role").idaasInstanceId("instance")
                .oidcTokenProvider(() -> "fixture").build()) {
            provider.setDeveloperApiPath("/old");
            java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newSingleThreadExecutor();
            try {
                java.util.concurrent.Future<String> pending = executor.submit(() -> provider.getCredentials().getAccessKeyId());
                assertTrue(started.await(10, java.util.concurrent.TimeUnit.SECONDS));
                provider.setDeveloperApiEndpoint("second.invalid");
                assertEquals("second.invalid/old", provider.getCredentials().getAccessKeyId());
                provider.setDeveloperApiPath("new");
                assertEquals("second.invalid/new", provider.getCredentials().getAccessKeyId());
                release.countDown();
                assertEquals("first.invalid/old", pending.get(10, java.util.concurrent.TimeUnit.SECONDS));
                provider.setDeveloperApiEndpoint("https://second.invalid/");
                provider.setDeveloperApiPath("/new");
                assertEquals("second.invalid/new", provider.getCredentials().getAccessKeyId());
                assertEquals(3, calls.get());
            } finally {
                release.countDown();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void commonPamExpirationLimitsTheCacheEvenWhenVendorCredentialsRemainValid() {
        Instant now = Instant.parse("2030-01-01T00:00:00Z");
        AtomicReference<Instant> current = new AtomicReference<>(now);
        Clock clock = new Clock() {
            public Instant instant() { return current.get(); }
            public ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
        };
        String envelope = "\"cloudAccountRoleAccessCredential\":{";
        String bounded = STS_RESPONSE.replace(envelope, envelope + "\"accessCredentialExpiresAt\":" + now.plusSeconds(30).getEpochSecond() + ",");
        AtomicInteger attempts = new AtomicInteger();
        HttpConfiguration http = new HttpConfiguration();
        http.setHttpClient(request -> attempts.incrementAndGet() == 1
                ? new HttpResponse(200, bounded) : new HttpResponse(503, ""));
        IDaaSPamAlibabaCloudCredentialsProvider provider = IDaaSPamAlibabaCloudCredentialsProvider.builder(http, clock)
                .developerApiEndpoint("example.invalid").roleArn("role").idaasInstanceId("instance")
                .oidcTokenProvider(() -> "fixture").build();
        assertNotNull(provider.getCredentials());
        current.set(now.plusSeconds(30));
        assertThrows(com.aliyun.credentials.exception.CredentialException.class, provider::getCredentials);
        assertEquals(2, attempts.get());
    }

    @Test
    void subsecondCredentialEntersStrictRefreshWindowBeforeExpiry() {
        Instant start = Instant.parse("2030-01-01T00:00:00.200Z");
        AtomicReference<Instant> now = new AtomicReference<>(start);
        Clock clock = new Clock() {
            public Instant instant() { return now.get(); }
            public ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
        };
        AtomicInteger calls = new AtomicInteger();
        HttpConfiguration http = new HttpConfiguration();
        String response = STS_RESPONSE.replace("2099-01-01T00:00:00Z", "2030-01-01T00:00:01Z");
        http.setHttpClient(req -> calls.incrementAndGet() == 1 ? new HttpResponse(200, response) : new HttpResponse(503, ""));
        try (IDaaSPamAlibabaCloudCredentialsProvider provider = IDaaSPamAlibabaCloudCredentialsProvider.builder(http, clock)
                .developerApiEndpoint("example.invalid").roleArn("role").idaasInstanceId("instance")
                .staleValueBehavior(StaleValueBehavior.STRICT).oidcTokenProvider(() -> "fixture").build()) {
            assertNotNull(provider.getCredentials());
            now.set(start.plusMillis(750));
            assertThrows(com.aliyun.credentials.exception.CredentialException.class, provider::getCredentials);
            assertEquals(2, calls.get());
        }
    }

    @Test
    void malformedCredentialsAndExpiredResponsesAreRejectedBeforePublication() {
        IDaaSPamAlibabaCloudCredentialsProvider provider = IDaaSPamAlibabaCloudCredentialsProvider.builder()
                .developerApiEndpoint("example.invalid").roleArn("role").idaasInstanceId("instance")
                .oidcTokenProvider(() -> "fixture").build();
        String key = "\"securityToken\":\"sample\"";
        for (String body : java.util.Arrays.asList(null, "private-marker", "[]",
                "{\"cloudAccountRoleAccessCredential\":[]}", STS_RESPONSE.replace(key, "\"securityToken\":{}"),
                STS_RESPONSE.replace(key, "\"securityToken\":false"), STS_RESPONSE.replace(key, "\"securityToken\":null"),
                STS_RESPONSE.replace(key, "\"securityToken\":\" \""), STS_RESPONSE.replace(key, "\"other\":\"private-marker\""),
                STS_RESPONSE.replace("2099-01-01T00:00:00Z", "private-marker"))) {
            CredentialException invalid = assertThrows(CredentialException.class,
                    () -> provider.getNewSessionCredentials(request -> new HttpResponse(200, body)));
            assertNull(invalid.getCause());
            assertFalse(invalid.getMessage().contains("private-marker"));
        }
        for (String timestamp : new String[]{"1970-01-01T00:00:00Z", "2000-01-01T00:00:00Z"}) {
            String expired = STS_RESPONSE.replace("2099-01-01T00:00:00Z", timestamp);
            CredentialException error = assertThrows(CredentialException.class,
                    () -> provider.getNewSessionCredentials(request -> new HttpResponse(200, expired)));
            assertEquals("ExpiredPamCredential", error.getErrorCode());
        }
    }

    @Test
    void cloudSdkFactoriesReturnSessionCredentialsThroughTheirPublicInterfaces(@TempDir Path directory) throws Exception {
        Path assertion = Files.write(directory.resolve("token"), JWT.getBytes(StandardCharsets.UTF_8));
        String sts = STS_RESPONSE.replace("\"accessKeyId\":\"sample\"", "\"accessKeyId\":\"fixture-id\"")
                .replace("\"accessKeySecret\":\"sample\"", "\"accessKeySecret\":\"fixture-secret\"")
                .replace("\"securityToken\":\"sample\"", "\"securityToken\":\"fixture-session\"");
        HttpConfiguration http = new HttpConfiguration();
        List<String> pamQueries = new ArrayList<>();
        http.setHttpClient(request -> {
            pamQueries.add(java.net.URI.create(request.getUrl()).getRawQuery());
            return new HttpResponse(200, sts);
        });
        IDaaSClientConfig cfg = config(assertion, http);
        cfg.getAuthnConfiguration().setAuthnMethod(TokenAuthnMethod.PLUGIN);
        cfg.getAuthnConfiguration().setPluginName("fixture-plugin");
        IDaaSCredentialProviderFactory.reset();
        try {
            IDaaSCredentialProviderFactory.configure(cfg);
            com.aliyun.oss.common.auth.Credentials ossV1 =
                    IDaaSPamAklessCredentialFactory.getOSSV1CredentialProvider("role").getCredentials();
            assertTrue(ossV1.useSecurityToken());
            assertEquals("fixture-id", ossV1.getAccessKeyId());
            assertEquals("fixture-secret", ossV1.getSecretAccessKey());
            assertEquals("fixture-session", ossV1.getSecurityToken());

            com.aliyun.sdk.service.oss2.credentials.Credentials ossV2 =
                    IDaaSPamAklessCredentialFactory.getOSSV2CredentialProvider("role").getCredentials();
            assertTrue(ossV2.hasKeys());
            assertEquals("fixture-id", ossV2.accessKeyId());
            assertEquals("fixture-secret", ossV2.accessKeySecret());
            assertEquals("fixture-session", ossV2.securityToken());

            com.aliyun.openservices.log.common.auth.Credentials sls =
                    IDaaSPamAklessCredentialFactory.getSLSCredentialProvider("role").getCredentials();
            assertEquals("fixture-id", sls.getAccessKeyId());
            assertEquals("fixture-secret", sls.getAccessKeySecret());
            assertEquals("fixture-session", sls.getSecurityToken());

            IDaaSPamAklessCredentialFactory.getAlibabaCloudCredentialsProvider("role", null).getCredentials();
            IDaaSPamAklessCredentialFactory.getAlibabaCloudCredentialsProvider("role", 1800).getCredentials();
            IDaaSPamAklessCredentialFactory.getOSSV1CredentialProvider("role", 1800).getCredentials();
            IDaaSPamAklessCredentialFactory.getOSSV2CredentialProvider("role", 1800).getCredentials();
            IDaaSPamAklessCredentialFactory.getSLSCredentialProvider("role", 1800).getCredentials();
            assertThrows(IllegalArgumentException.class,
                    () -> IDaaSPamAklessCredentialFactory.getOSSV1CredentialProvider("role", 899));
            assertEquals(8, pamQueries.size());
            for (String query : pamQueries.subList(0, 4)) {
                assertEquals("cloudAccountRoleExternalId=role", query);
            }
            for (String query : pamQueries.subList(4, 8)) {
                assertTrue(java.util.Arrays.asList(query.split("&")).contains("durationSeconds=1800"));
            }
        } finally {
            IDaaSCredentialProviderFactory.reset();
        }
    }

    @Test
    void standaloneAndFactoryPoliciesOnlyFallBackBeforeExpiry(@TempDir Path directory) throws Exception {
        Path assertion = Files.write(directory.resolve("token"), JWT.getBytes(StandardCharsets.UTF_8));
        for (boolean factory : new boolean[]{false, true}) {
            for (StaleValueBehavior policy : new StaleValueBehavior[]{
                    null, StaleValueBehavior.LENIENT, StaleValueBehavior.STRICT, StaleValueBehavior.ALLOW}) {
                Instant start = Instant.parse("2098-12-31T23:58:20Z");
                AtomicReference<Instant> now = new AtomicReference<>(start);
                Clock clock = new Clock() {
                    public Instant instant() { return now.get(); }
                    public ZoneId getZone() { return ZoneOffset.UTC; }
                    public Clock withZone(ZoneId zone) { return this; }
                };
                HttpConfiguration http = new HttpConfiguration();
                AtomicInteger calls = new AtomicInteger();
                http.setHttpClient(request -> calls.incrementAndGet() == 1
                        ? new HttpResponse(200, STS_RESPONSE) : new HttpResponse(503, ""));
                IDaaSPamAlibabaCloudCredentialsProvider provider;
                if (factory) {
                    IDaaSClientConfig cfg = config(assertion, http);
                    cfg.getAuthnConfiguration().setAuthnMethod(TokenAuthnMethod.PLUGIN);
                    cfg.getAuthnConfiguration().setPluginName("fixture-plugin");
                    if (policy != null) cfg.setStaleValueBehavior(policy);
                    IDaaSCredentialProviderFactory.reset();
                    IDaaSCredentialProviderFactory.configure(cfg);
                    provider = IDaaSPamAklessCredentialFactory.getAlibabaCloudCredentialsProvider("role", null, clock);
                } else {
                    IDaaSPamAlibabaCloudCredentialsProvider.Builder builder =
                            IDaaSPamAlibabaCloudCredentialsProvider.builder(http, clock).roleArn("role")
                                    .idaasInstanceId("instance").developerApiEndpoint("example.invalid")
                                    .oidcTokenProvider(() -> "fixture");
                    if (policy != null) builder.staleValueBehavior(policy);
                    provider = builder.build();
                }
                try {
                    Object original = provider.getCredentials();
                    assertSame(original, provider.getCredentials());
                    now.set(start.plusSeconds(99));
                    if (policy == StaleValueBehavior.STRICT) {
                        assertThrows(com.aliyun.credentials.exception.CredentialException.class, provider::getCredentials);
                    } else {
                        assertSame(original, provider.getCredentials());
                    }
                    now.set(start.plusSeconds(100));
                    assertThrows(com.aliyun.credentials.exception.CredentialException.class, provider::getCredentials);
                    now.set(start.plusSeconds(101));
                    assertThrows(com.aliyun.credentials.exception.CredentialException.class, provider::getCredentials);
                    assertEquals(4, calls.get());
                } finally {
                    provider.close();
                    IDaaSCredentialProviderFactory.reset();
                }
            }
        }
    }

    @Test
    void timeoutUpdatesKeepBorrowedTransportOpen() {
        class BorrowedClient implements com.cloud_idaas.core.http.HttpClient, AutoCloseable {
            int calls;
            boolean closed;
            public HttpResponse send(com.cloud_idaas.core.http.HttpRequest request) {
                assertFalse(closed);
                calls++;
                return new HttpResponse(200, STS_RESPONSE);
            }
            public void close() { closed = true; }
        }
        BorrowedClient injected = new BorrowedClient();
        HttpConfiguration http = new HttpConfiguration();
        http.setHttpClient(injected);
        IDaaSPamAlibabaCloudCredentialsProvider provider = IDaaSPamAlibabaCloudCredentialsProvider.builder(http).roleArn("role").idaasInstanceId("fixture")
                .developerApiEndpoint("example.invalid").oidcTokenProvider(() -> "fixture").build();
        assertThrows(UnsupportedOperationException.class, () -> provider.setConnectTimeout(500));
        assertThrows(UnsupportedOperationException.class, () -> provider.setReadTimeout(64000));
        assertEquals(http.getConnectTimeout(), provider.getConnectTimeout());
        assertEquals(http.getReadTimeout(), provider.getReadTimeout());
        assertNotNull(provider.getCredentials());
        assertEquals(1, injected.calls);
        assertFalse(injected.closed);
    }

    @Test
    void explicitUserAgentOverrideAndIndependentTimeoutsReachTheTransport() {
        HttpConfiguration http = new HttpConfiguration();
        http.setUserAgentOverride("standalone/1");
        AtomicReference<List<String>> received = new AtomicReference<>();
        http.setHttpClient(request -> {
            received.set(request.getHeaders().get("User-Agent"));
            return new HttpResponse(200, STS_RESPONSE);
        });
        IDaaSPamAlibabaCloudCredentialsProvider.Builder builder = IDaaSPamAlibabaCloudCredentialsProvider.builder(http)
                .roleArn("role").idaasInstanceId("fixture").developerApiEndpoint("example.invalid").oidcTokenProvider(() -> "fixture");
        assertThrows(UnsupportedOperationException.class, () -> builder.connectionTimeout(900).build());
        assertThrows(UnsupportedOperationException.class, () -> builder.connectionTimeout(null).readTimeout(65000).build());
        IDaaSPamAlibabaCloudCredentialsProvider provider = builder.readTimeout(null).build();
        assertNotNull(provider.getCredentials());
        assertEquals(Collections.singletonList("standalone/1"), received.get());

        provider = IDaaSPamAlibabaCloudCredentialsProvider.builder().roleArn("role").idaasInstanceId("fixture")
                .developerApiEndpoint("example.invalid").oidcTokenProvider(() -> "fixture").build();
        provider.setConnectTimeout(900);
        provider.setReadTimeout(65000);
        assertEquals(900, provider.getConnectTimeout());
        assertEquals(65000, provider.getReadTimeout());
    }

    @Test
    void explicitClientRejectsNonSuccessAndSanitizesFailures() {
        IDaaSPamAlibabaCloudCredentialsProvider provider = IDaaSPamAlibabaCloudCredentialsProvider.builder()
                .roleArn("role").idaasInstanceId("fixture").developerApiEndpoint("example.invalid")
                .oidcTokenProvider(() -> "fixture").build();
        ClientException denied = assertThrows(ClientException.class, () ->
                provider.getNewSessionCredentials(request -> new HttpResponse(403, STS_RESPONSE)));
        assertEquals(403, denied.getStatusCode());

        HttpException failure = assertThrows(HttpException.class, () ->
                provider.getNewSessionCredentials(request -> { throw new IllegalStateException("private-marker"); }));
        assertFalse(failure.getMessage().contains("private-marker"));
        assertNull(failure.getCause());
        assertThrows(HttpException.class, () -> provider.getNewSessionCredentials(request -> null));
    }

    @Test
    void normalizesBareHostsAndRejectsEmptyEndpoints() {
        IDaaSPamAlibabaCloudCredentialsProvider.Builder builder = IDaaSPamAlibabaCloudCredentialsProvider.builder()
                .roleArn("role").idaasInstanceId("fixture").oidcTokenProvider(() -> "test");
        assertEquals("https://example.invalid", builder.developerApiEndpoint(" example.invalid/// ").build().getDeveloperApiEndpoint());
        assertEquals("https://example.invalid", builder.developerApiEndpoint("https://example.invalid/").build().getDeveloperApiEndpoint());
        assertThrows(IllegalArgumentException.class, () -> builder.developerApiEndpoint("   ").build());
    }

    @Test
    void missingIdentitySourceFailsAndConfiguredOidcFileIsRead(@TempDir Path directory) throws Exception {
        String original = com.aliyun.credentials.utils.AuthUtils.getEnvironmentOIDCTokenFilePath();
        try {
            com.aliyun.credentials.utils.AuthUtils.setEnvironmentOIDCTokenFilePath("");
            IDaaSPamAlibabaCloudCredentialsProvider.Builder builder = IDaaSPamAlibabaCloudCredentialsProvider.builder()
                    .roleArn("role").idaasInstanceId("fixture").developerApiEndpoint("example.invalid");
            assertThrows(IllegalArgumentException.class, builder::build);
            Path file = Files.write(directory.resolve("assertion"), JWT.getBytes(StandardCharsets.UTF_8));
            com.aliyun.credentials.utils.AuthUtils.setEnvironmentOIDCTokenFilePath(file.toString());
            assertEquals(JWT, builder.build().getOidcTokenProvider().getOidcToken());
        } finally {
            com.aliyun.credentials.utils.AuthUtils.setEnvironmentOIDCTokenFilePath(original);
        }
    }
}
