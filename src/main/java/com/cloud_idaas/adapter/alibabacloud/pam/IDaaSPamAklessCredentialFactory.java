package com.cloud_idaas.adapter.alibabacloud.pam;

import com.aliyun.credentials.provider.AlibabaCloudCredentialsProvider;
import com.cloud_idaas.core.config.UserAgentContext;
import com.cloud_idaas.core.provider.IDaaSCredentialProvider;
import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;
import java.time.Clock;

/**
 * Create a provider once per role and Core identity, then reuse it across service requests.
 * Each returned provider manages its own STS cache.
 */
public class IDaaSPamAklessCredentialFactory {

    public static com.aliyun.oss.common.auth.CredentialsProvider getOSSV1CredentialProvider(String roleArn) {
        return new IDaaSPamOSSV1CredentialsProvider(getAlibabaCloudCredentialsProvider(roleArn));
    }

    public static com.aliyun.sdk.service.oss2.credentials.CredentialsProvider getOSSV2CredentialProvider(String roleArn) {
        return new IDaaSPamOSSV2CredentialsProvider(getAlibabaCloudCredentialsProvider(roleArn));
    }

    public static com.aliyun.openservices.log.common.auth.CredentialsProvider getSLSCredentialProvider(String roleArn) {
        return new IDaaSPamSLSCredentialsProvider(getAlibabaCloudCredentialsProvider(roleArn));
    }

    public static AlibabaCloudCredentialsProvider getAlibabaCloudCredentialsProvider(String roleArn) {
        return getAlibabaCloudCredentialsProvider(roleArn, Clock.systemUTC());
    }

    static IDaaSPamAlibabaCloudCredentialsProvider getAlibabaCloudCredentialsProvider(String roleArn, Clock clock) {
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
                .build();
    }
}
