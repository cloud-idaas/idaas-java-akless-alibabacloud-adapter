package com.cloud_idaas.adapter.alibabacloud.pam;

import com.aliyun.credentials.provider.AlibabaCloudCredentialsProvider;
import com.cloud_idaas.core.config.UserAgentContext;
import com.cloud_idaas.core.provider.IDaaSCredentialProvider;
import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;
import java.time.Clock;

/**
 * Create a provider once per role and Core identity, then reuse it across service requests.
 * Each returned provider manages its own STS cache.
 * Factory-created providers use background prefetch. A custom HTTP client must support calls
 * from the caller and prefetch threads. Applications that require prefetch on the calling
 * thread can configure the provider explicitly with its Builder and set
 * {@code asyncCredentialUpdateEnabled(false)}.
 */
public class IDaaSPamAklessCredentialFactory {

    public static com.aliyun.oss.common.auth.CredentialsProvider getOSSV1CredentialProvider(String roleArn) {
        return getOSSV1CredentialProvider(roleArn, null);
    }

    /**
     * Creates an OSS V1 provider with the requested STS duration in seconds.
     *
     * @throws IllegalArgumentException if a non-null duration is outside 900 to 43200 seconds
     */
    public static com.aliyun.oss.common.auth.CredentialsProvider getOSSV1CredentialProvider(
            String roleArn, Integer durationSeconds) {
        return new IDaaSPamOSSV1CredentialsProvider(getAlibabaCloudCredentialsProvider(roleArn, durationSeconds));
    }

    public static com.aliyun.sdk.service.oss2.credentials.CredentialsProvider getOSSV2CredentialProvider(String roleArn) {
        return getOSSV2CredentialProvider(roleArn, null);
    }

    /**
     * Creates an OSS V2 provider with the requested STS duration in seconds.
     *
     * @throws IllegalArgumentException if a non-null duration is outside 900 to 43200 seconds
     */
    public static com.aliyun.sdk.service.oss2.credentials.CredentialsProvider getOSSV2CredentialProvider(
            String roleArn, Integer durationSeconds) {
        return new IDaaSPamOSSV2CredentialsProvider(getAlibabaCloudCredentialsProvider(roleArn, durationSeconds));
    }

    public static com.aliyun.openservices.log.common.auth.CredentialsProvider getSLSCredentialProvider(String roleArn) {
        return getSLSCredentialProvider(roleArn, null);
    }

    /**
     * Creates an SLS provider with the requested STS duration in seconds.
     *
     * @throws IllegalArgumentException if a non-null duration is outside 900 to 43200 seconds
     */
    public static com.aliyun.openservices.log.common.auth.CredentialsProvider getSLSCredentialProvider(
            String roleArn, Integer durationSeconds) {
        return new IDaaSPamSLSCredentialsProvider(getAlibabaCloudCredentialsProvider(roleArn, durationSeconds));
    }

    public static AlibabaCloudCredentialsProvider getAlibabaCloudCredentialsProvider(String roleArn) {
        return getAlibabaCloudCredentialsProvider(roleArn, null);
    }

    /**
     * Creates a provider with an optional STS duration.
     *
     * @param roleArn cloud role ARN
     * @param durationSeconds requested duration from 900 to 43200 seconds, or null for the PAM default
     * @return credentials provider for the specified role
     * @throws IllegalArgumentException if a non-null duration is outside 900 to 43200 seconds
     */
    public static AlibabaCloudCredentialsProvider getAlibabaCloudCredentialsProvider(
            String roleArn, Integer durationSeconds) {
        return getAlibabaCloudCredentialsProvider(roleArn, durationSeconds, Clock.systemUTC());
    }

    static IDaaSPamAlibabaCloudCredentialsProvider getAlibabaCloudCredentialsProvider(
            String roleArn, Integer durationSeconds, Clock clock) {
        if (durationSeconds != null) {
            IDaaSPamAlibabaCloudCredentialsProvider.checkedDuration(durationSeconds);
        }
        IDaaSCredentialProviderFactory.RequestContext context = UserAgentContext.withComponents(IDaaSPamAlibabaCloudCredentialsProvider.COMPONENTS,
                () -> IDaaSCredentialProviderFactory.captureRequestContextWithProvider(null));
        IDaaSCredentialProvider provider = UserAgentContext.withComponents(IDaaSPamAlibabaCloudCredentialsProvider.COMPONENTS,
                context::getCredentialProvider);
        return IDaaSPamAlibabaCloudCredentialsProvider.builder(context.getHttpConfiguration(), clock)
                .staleValueBehavior(context.getStaleValueBehavior())
                .oidcTokenProvider(provider)
                .developerApiEndpoint(context.getDeveloperApiEndpoint())
                .idaasInstanceId(context.getIdaasInstanceId())
                .roleArn(roleArn)
                .durationSeconds(durationSeconds)
                .build();
    }
}
