package com.cloud_idaas.adapter.alibabacloud.pam;

import com.aliyun.credentials.models.CredentialModel;
import com.aliyun.credentials.provider.RefreshResult;
import com.aliyun.credentials.provider.SessionCredentialsProvider;
import com.aliyun.credentials.utils.AuthConstant;
import com.aliyun.credentials.utils.ProviderName;
import com.aliyun.credentials.utils.StringUtils;
import com.cloud_idaas.adapter.domain.constants.CredentialConstants;
import com.cloud_idaas.adapter.domain.constants.RequestConstants;
import com.cloud_idaas.core.cache.CachedResultSupplier;
import com.cloud_idaas.core.cache.StaleValueBehavior;
import com.cloud_idaas.core.cache.strategy.NonBlockingPrefetchStrategy;
import com.cloud_idaas.core.config.HttpConfiguration;
import com.cloud_idaas.core.config.UserAgentConfig;
import com.cloud_idaas.core.config.UserAgentContext;
import com.cloud_idaas.core.domain.constants.HttpConstants;
import com.cloud_idaas.core.exception.CredentialException;
import com.cloud_idaas.core.http.*;
import com.cloud_idaas.core.implementation.authentication.oidc.FileOidcTokenProvider;
import com.cloud_idaas.core.provider.OidcTokenProvider;
import com.cloud_idaas.core.util.RequestUtil;
import com.cloud_idaas.core.util.CredentialJsonFields;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class IDaaSPamAlibabaCloudCredentialsProvider extends SessionCredentialsProvider {
    static final List<String> COMPONENTS = Collections.singletonList(UserAgentConfig.component(
            IDaaSPamAlibabaCloudCredentialsProvider.class, "version.properties", "idaas-java-akless-alibabacloud-adapter"));


    /**
     * Default duration for started sessions. Unit of Second
     */
    public int durationSeconds = 3600;

    /**
     * The arn of the role to be assumed.
     */
    private final String roleArn;

    private volatile String oidcToken;
    private final OidcTokenProvider oidcTokenProvider;

    private volatile HttpConfiguration httpConfiguration;
    private volatile HttpClient httpClient;
    private final Clock clock;
    private final StaleValueBehavior refreshPolicy;
    private volatile PamTarget target;

    private final class PamTarget {
        final String endpoint;
        final String path;
        final CachedResultSupplier<CredentialModel> cache;

        PamTarget(String endpoint, String path) {
            this.endpoint = endpoint;
            this.path = path;
            CachedResultSupplier.Builder<CredentialModel> builder = new CachedResultSupplier.Builder<>(() -> loadCredential(this))
                    .clock(clock).staleValueBehavior(refreshPolicy);
            if (isAsyncCredentialUpdateEnabled()) builder.prefetchStrategy(new NonBlockingPrefetchStrategy());
            cache = builder.build();
        }
    }

    /**
     * The Id of the IDaas instance
     */
    private final String idaasInstanceId;
    protected IDaaSPamAlibabaCloudCredentialsProvider(BuilderImpl builder) {
        super(builder);

        this.durationSeconds = (builder.durationSeconds == null ? 3600 : builder.durationSeconds);
        if (this.durationSeconds < 900) {
            throw new IllegalArgumentException("Session duration should be in the range of 900s - max session duration.");
        }

        this.roleArn = builder.roleArn == null ? com.aliyun.credentials.utils.AuthUtils.getEnvironmentRoleArn() : builder.roleArn;
        if (StringUtils.isEmpty(this.roleArn)) {
            throw new IllegalArgumentException("RoleArn or environment variable ALIBABA_CLOUD_ROLE_ARN cannot be empty.");
        }

        if (builder.oidcTokenProvider == null) {
            String oidcFile = com.aliyun.credentials.utils.AuthUtils.getEnvironmentOIDCTokenFilePath();
            if (StringUtils.isEmpty(oidcFile)) {
                throw new IllegalArgumentException("oidcTokenProvider or environment OIDC token file cannot be empty.");
            }
            this.oidcTokenProvider = new FileOidcTokenProvider(oidcFile);
        } else {
            this.oidcTokenProvider = builder.oidcTokenProvider;
        }

        this.httpConfiguration = HttpConfiguration.copy(builder.httpConfiguration);
        if (builder.connectionTimeout != null || builder.readTimeout != null) {
            requireManagedTimeouts(this.httpConfiguration);
        }
        if (builder.connectionTimeout != null) this.httpConfiguration.setConnectTimeout(builder.connectionTimeout);
        if (builder.readTimeout != null) this.httpConfiguration.setReadTimeout(builder.readTimeout);
        this.httpClient = HttpClientFactory.createClient(this.httpConfiguration);

        this.idaasInstanceId = builder.idaasInstanceId;
        if (StringUtils.isEmpty(this.idaasInstanceId)) {
            throw new IllegalArgumentException("idaas Instance Id cannot be empty.");
        }
        this.clock = builder.clock;
        this.refreshPolicy = builder.policy;
        this.target = new PamTarget(normalizeEndpoint(builder.developerApiEndpoint),
                String.format(RequestConstants.OBTAIN_ACCESS_CREDENTIAL_PATH, this.idaasInstanceId));
    }

    public static Builder builder() {
        return builder(new HttpConfiguration());
    }

    /** Creates an independent PAM transport using a snapshot of the supplied settings. */
    public static Builder builder(HttpConfiguration configuration) {
        return builder(configuration, Clock.systemUTC());
    }

    static Builder builder(HttpConfiguration configuration, Clock clock) {
        return new BuilderImpl(configuration, clock);
    }

    @Override
    public RefreshResult<CredentialModel> refreshCredentials() {
        return createCredential(httpClient);
    }

    public RefreshResult<CredentialModel> createCredential(HttpClient client) {
        return getNewSessionCredentials(client);
    }

    public RefreshResult<CredentialModel> getNewSessionCredentials(HttpClient client) {
        return requestWithTarget(client, target);
    }

    private RefreshResult<CredentialModel> requestWithTarget(HttpClient client, PamTarget requestTarget) {
        return UserAgentContext.withComponents(COMPONENTS, () -> requestSessionCredentials(client, requestTarget));
    }

    private RefreshResult<CredentialModel> requestSessionCredentials(HttpClient client, PamTarget requestTarget) {
        String token = oidcTokenProvider.getOidcToken();
        this.oidcToken = token;
        Map<String, String> queries = new HashMap<>();
        queries.put(RequestConstants.CLOUD_ACCOUNT_ROLE_EXTERNAL_ID, this.roleArn);
        String url = RequestUtil.composeUrl(requestTarget.endpoint, requestTarget.path, queries);
        Map<String, List<String>> headers = new HashMap<>();
        headers.put(HttpConstants.USER_AGENT, Collections.singletonList(
                UserAgentConfig.compose(httpConfiguration, null, UserAgentContext.currentComponents())));
        headers.put(HttpConstants.AUTHORIZATION_HEADER, Collections.singletonList(HttpConstants.BEARER + HttpConstants.SPACE + token));
        HttpRequest httpRequest = new HttpRequest.Builder()
                .httpMethod(HttpMethod.GET)
                .url(url)
                .headers(headers)
                .redactErrorBody(true)
                .build();
        HttpClient checkedClient = HttpClientFactory.forProvider(java.util.Objects.requireNonNull(client, "client"));
        HttpResponse httpResponse = checkedClient.send(httpRequest);
        CredentialJsonFields.PamStsCredential stsResult = CredentialJsonFields.readPamSts(httpResponse.getBody(),
                CredentialConstants.ALIBABA_CLOUD_STS_TOKEN,
                CredentialConstants.PAM_ACCESS_KEY_ID, CredentialConstants.PAM_ACCESS_KEY_SECRET,
                CredentialConstants.PAM_SECURITY_TOKEN);
        long expiration = stsResult.getExpirationMillis();
        requireUnexpired(expiration);
        CredentialModel credential = CredentialModel.builder()
                .accessKeyId(stsResult.get(CredentialConstants.PAM_ACCESS_KEY_ID))
                .accessKeySecret(stsResult.get(CredentialConstants.PAM_ACCESS_KEY_SECRET))
                .securityToken(stsResult.get(CredentialConstants.PAM_SECURITY_TOKEN))
                .type(AuthConstant.OIDC_ROLE_ARN)
                .providerName(this.getProviderName())
                .expiration(expiration)
                .build();
        return RefreshResult.builder(credential)
                .staleTime(getStaleTime(expiration))
                .build();

    }

    private void requireUnexpired(long expiration) {
        if (expiration <= clock.millis()) {
            throw new CredentialException("ExpiredPamCredential", "PAM returned an expired credential.");
        }
    }

    private com.cloud_idaas.core.cache.RefreshResult<CredentialModel> loadCredential(PamTarget requestTarget) {
        CredentialModel credential = requestWithTarget(httpClient, requestTarget).value();
        Instant expiry = Instant.ofEpochMilli(credential.getExpiration());
        Duration remaining = Duration.between(clock.instant(), expiry);
        if (remaining.isNegative() || remaining.isZero()) {
            throw new CredentialException("ExpiredPamCredential", "PAM returned an expired credential.");
        }
        return com.cloud_idaas.core.cache.RefreshResult.builder(credential)
                .expiresAt(expiry)
                .staleTime(expiry.minus(remaining.dividedBy(5)))
                .prefetchTime(expiry.minus(remaining.dividedBy(3)))
                .build();
    }

    @Override
    public CredentialModel getCredentials() {
        try {
            return target.cache.get();
        } catch (com.cloud_idaas.core.exception.CacheException failure) {
            // Preserve the Alibaba Cloud provider's public failure type for existing SDK callers.
            throw new com.aliyun.credentials.exception.CredentialException("Failed to refresh credentials.", failure);
        }
    }

    public int getDurationSeconds() {
        return durationSeconds;
    }

    public void setDurationSeconds(int durationSeconds) {
        this.durationSeconds = durationSeconds;
    }

    public String getIdaasInstanceId() {
        return idaasInstanceId;
    }

    public String getRoleArn() {
        return roleArn;
    }

    public String getOIDCToken() {
        return oidcToken;
    }

    public OidcTokenProvider getOidcTokenProvider() {
        return oidcTokenProvider;
    }

    /** Returns the configured timeout; an injected client manages its own socket settings. */
    public int getConnectTimeout() {
        return httpConfiguration.getConnectTimeout();
    }

    public synchronized void setConnectTimeout(int connectTimeout) {
        HttpConfiguration updated = HttpConfiguration.copy(httpConfiguration);
        updated.setConnectTimeout(connectTimeout);
        applyTimeouts(updated);
    }

    /** Returns the configured timeout; an injected client manages its own socket settings. */
    public int getReadTimeout() {
        return httpConfiguration.getReadTimeout();
    }

    public synchronized void setReadTimeout(int readTimeout) {
        HttpConfiguration updated = HttpConfiguration.copy(httpConfiguration);
        updated.setReadTimeout(readTimeout);
        applyTimeouts(updated);
    }

    private void applyTimeouts(HttpConfiguration updated) {
        requireManagedTimeouts(updated);
        HttpClient current = httpClient;
        this.httpClient = current instanceof DefaultOKHttpClientImp
                ? ((DefaultOKHttpClientImp) current).withTimeouts(updated.getConnectTimeout(), updated.getReadTimeout())
                : HttpClientFactory.createClient(updated);
        this.httpConfiguration = updated;
    }

    private static void requireManagedTimeouts(HttpConfiguration configuration) {
        if (configuration.getHttpClient() != null) {
            throw new UnsupportedOperationException("Configure timeouts directly on the injected HTTP client.");
        }
    }

    public String getDeveloperApiEndpoint() {
        return target.endpoint;
    }

    public synchronized void setDeveloperApiEndpoint(String developerApiEndpoint) {
        String endpoint = normalizeEndpoint(developerApiEndpoint);
        if (!endpoint.equals(target.endpoint)) {
            target = new PamTarget(endpoint, target.path);
        }
    }

    private static String normalizeEndpoint(String value) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("developerApiEndpoint cannot be empty.");
        }
        String endpoint = value.trim();
        if (!endpoint.contains("://")) endpoint = "https://" + endpoint;
        java.net.URI uri = java.net.URI.create(endpoint);
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getRawQuery() != null || uri.getFragment() != null
                || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("developerApiEndpoint must specify an HTTP(S) host and optional base path.");
        }
        return endpoint.replaceAll("/+$", "");
    }

    public String getDeveloperApiPath() {
        return target.path;
    }

    public synchronized void setDeveloperApiPath(String developerApiPath) {
        if (developerApiPath == null || developerApiPath.trim().isEmpty()) {
            throw new IllegalArgumentException("developerApiPath cannot be empty.");
        }
        String path = developerApiPath.trim();
        java.net.URI uri = java.net.URI.create(path);
        if (uri.isAbsolute() || path.startsWith("//") || uri.getRawQuery() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("developerApiPath must be a path on the configured endpoint.");
        }
        String normalized = path.startsWith("/") ? path : "/" + path;
        if (!normalized.equals(target.path)) {
            target = new PamTarget(target.endpoint, normalized);
        }
    }

    @Override
    public String getProviderName() {
        return ProviderName.OIDC_ROLE_ARN;
    }

    @Override
    public void close() {
        super.close();
    }

    public interface Builder
            extends SessionCredentialsProvider.Builder<IDaaSPamAlibabaCloudCredentialsProvider, IDaaSPamAlibabaCloudCredentialsProvider.Builder> {

        Builder durationSeconds(Integer durationSeconds);

        /**
         * Controls fallback to a still-valid STS credential after a blocking refresh failure.
         * The default preserves compatibility for existing third-party builders. Custom builders
         * supporting policy selection must override it; the SDK builder already does so.
         */
        default Builder staleValueBehavior(StaleValueBehavior policy) {
            throw new UnsupportedOperationException("This builder does not support configuring the refresh policy");
        }

        Builder idaasInstanceId(String idaasInstanceId);

        Builder roleArn(String roleArn);

        Builder oidcTokenProvider(OidcTokenProvider oidcTokenProvider);

        Builder connectionTimeout(Integer connectionTimeout);

        Builder readTimeout(Integer readTimeout);

        Builder developerApiEndpoint(String developerApiEndpoint);

        @Override
        IDaaSPamAlibabaCloudCredentialsProvider build();
    }

    private static final class BuilderImpl
            extends SessionCredentialsProvider.BuilderImpl<IDaaSPamAlibabaCloudCredentialsProvider, IDaaSPamAlibabaCloudCredentialsProvider.Builder>
            implements Builder {
        private Integer durationSeconds;
        private String idaasInstanceId;
        private final HttpConfiguration httpConfiguration;
        private final Clock clock;
        private StaleValueBehavior policy = StaleValueBehavior.LENIENT;

        private BuilderImpl(HttpConfiguration configuration, Clock clock) {
            this.httpConfiguration = HttpConfiguration.copy(java.util.Objects.requireNonNull(configuration, "configuration"));
            this.clock = java.util.Objects.requireNonNull(clock, "clock");
        }

        private String roleArn;
        private OidcTokenProvider oidcTokenProvider;
        private Integer connectionTimeout;
        private Integer readTimeout;
        private String developerApiEndpoint;

        @Override
        public Builder staleValueBehavior(StaleValueBehavior policy) {
            this.policy = java.util.Objects.requireNonNull(policy, "policy");
            return this;
        }

        @Override
        public Builder durationSeconds(Integer durationSeconds) {
            this.durationSeconds = durationSeconds;
            return this;
        }

        @Override
        public Builder idaasInstanceId(String idaasInstanceId) {
            this.idaasInstanceId = idaasInstanceId;
            return this;
        }

        @Override
        public Builder roleArn(String roleArn) {
            this.roleArn = roleArn;
            return this;
        }

        @Override
        public Builder oidcTokenProvider(OidcTokenProvider oidcTokenProvider) {
            this.oidcTokenProvider = oidcTokenProvider;
            return this;
        }

        @Override
        public Builder connectionTimeout(Integer connectionTimeout) {
            this.connectionTimeout = connectionTimeout;
            return this;
        }

        @Override
        public Builder readTimeout(Integer readTimeout) {
            this.readTimeout = readTimeout;
            return this;
        }

        @Override
        public Builder developerApiEndpoint(String developerApiEndpoint) {
            this.developerApiEndpoint = developerApiEndpoint;
            return this;
        }

        @Override
        public IDaaSPamAlibabaCloudCredentialsProvider build() {
            return new IDaaSPamAlibabaCloudCredentialsProvider(this);
        }
    }
}
