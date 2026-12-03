# idaas-java-akless-alibabacloud-adapter

[![Java Version](https://img.shields.io/badge/java-8%2B-blue)](https://www.java.com/)
[![License](https://img.shields.io/badge/license-Apache%202.0-green.svg)](LICENSE)
[![Development Status](https://img.shields.io/badge/status-Beta-orange)](https://github.com/cloud-idaas/idaas-java-akless-alibabacloud-adapter)
[![Version](https://img.shields.io/badge/version-0.0.3--beta-blue)](https://github.com/cloud-idaas/idaas-java-akless-alibabacloud-adapter)

English | [简体中文](README_zh.md)

Java SDK for the IDaaS (Identity as a Service) AKless Adapter — obtain STS temporary credentials through IDaaS PAM (Privileged Access Management) to access Alibaba Cloud services without AccessKey.

## Features

- **AK-Free Authentication**: No long-term AccessKey required. Uses OIDC Token to obtain STS temporary credentials via IDaaS PAM, reducing the risk of credential leakage
- **Multi-SDK Adaptation**: Provides credential provider adapters for multiple Alibaba Cloud official SDKs, including OSS V1, OSS V2, and SLS
- **Auto Credential Refresh**: Built-in credential caching and expiration-based auto-refresh mechanism to ensure seamless credential rotation
- **Easy Integration**: Factory class provides one-line credential provider creation, minimizing integration cost

## Requirements

- Java >= 8
- Dependencies:
  - idaas-java-core-sdk >= 0.0.10-beta

## Installation

Add the following dependency to your `pom.xml`:

```xml
<dependency>
    <groupId>com.cloud-idaas</groupId>
    <artifactId>idaas-java-akless-alibabacloud-adapter</artifactId>
    <version>0.0.4-beta</version>
</dependency>
```

## Prerequisites

Create cloud accounts and cloud roles in IDaaS EIAM. For details, see: [Cloud Identity Management](https://help.aliyun.com/en/idaas/eiam/user-guide/cloud-identity-management?spm=a2c4g.11186623.help-menu-111120.d_2_4_0.23185878G5pLzG)

This SDK depends on [idaas-java-core-sdk](https://mvnrepository.com/artifact/com.cloud-idaas/idaas-java-core-sdk). You need to complete the IDaaS Core SDK initialization before using this adapter.

1. Add the `idaas-java-core-sdk` dependency and complete the configuration. See [idaas-java-core-sdk README](https://github.com/cloud-idaas/idaas-java-core-sdk/blob/main/README.md) for details.

2. In the configuration file, set the `scope` to the IDaaS PAM built-in scope:

   ```json
   {
       "scope": "urn:cloud:idaas:pam|cloud_account_role:obtain_access_credential"
   }
   ```

3. Complete the IDaaS Core SDK initialization:

   ```java
   import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;

   public class Sample {
    public static void main(String[] args) {
        IDaaSCredentialProviderFactory.init();
    }
   }
   ```

## Quick Start

To request a specific STS lifetime through the factory, see the [STS duration examples](examples/sts-duration.md).

The simplest way to use this SDK is through the `IDaaSPamAklessCredentialFactory` factory class:

```java
import com.aliyun.credentials.provider.AlibabaCloudCredentialsProvider;
import com.aliyun.credentials.models.CredentialModel;
import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;
import com.cloud_idaas.adapter.alibabacloud.pam.IDaaSPamAklessCredentialFactory;

public class Sample {
    public static void main(String[] args) {
        // 1. Initialize IDaaS Core SDK
        IDaaSCredentialProviderFactory.init();
        // 2. Create Alibaba Cloud credentials provider
        AlibabaCloudCredentialsProvider credentialsProvider =
                IDaaSPamAklessCredentialFactory.getAlibabaCloudCredentialsProvider(
                        "acs:ram::123456789:role/your-role-name"
                );
        // 3. Get credentials
        CredentialModel credentials = credentialsProvider.getCredentials();
        System.out.println(credentials.getAccessKeyId());
        System.out.println(credentials.getAccessKeySecret());
        System.out.println(credentials.getSecurityToken());
    }
}
```

> **Tip**: The `roleArn` parameter can also be configured via the environment variable `ALIBABA_CLOUD_ROLE_ARN`.

## Usage Examples

### OSS V1 (aliyun-sdk-oss)

```java
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.OSS;
import com.aliyun.oss.common.auth.CredentialsProvider;
import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;
import com.cloud_idaas.adapter.alibabacloud.pam.IDaaSPamAklessCredentialFactory;

public class OSSV1Sample {
    public static void main(String[] args) {
        // Initialize
        IDaaSCredentialProviderFactory.init();
        // Create OSS V1 credentials provider
        CredentialsProvider ossV1Provider =
                IDaaSPamAklessCredentialFactory.getOSSV1CredentialProvider(
                        "acs:ram::123456789:role/your-role-name"
                );
        // Use with OSS V1 SDK
        OSS ossClient = new OSSClientBuilder().build(
                "https://oss-cn-hangzhou.aliyuncs.com",
                ossV1Provider
        );
    }
}
```

### OSS V2 (alibabacloud-oss-v2)

```java
import com.aliyun.sdk.service.oss2.credentials.CredentialsProvider;
import com.aliyun.sdk.service.oss2.OSSClient;
import com.aliyun.sdk.service.oss2.models.Config;
import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;
import com.cloud_idaas.adapter.alibabacloud.pam.IDaaSPamAklessCredentialFactory;

public class OSSV2Sample {
    public static void main(String[] args) {
        // Initialize
        IDaaSCredentialProviderFactory.init();
        // Create OSS V2 credentials provider
        CredentialsProvider ossV2Provider =
                IDaaSPamAklessCredentialFactory.getOSSV2CredentialProvider(
                        "acs:ram::123456789:role/your-role-name"
                );
        // Use with OSS V2 SDK
        Config config = Config.builder()
                .credentialsProvider(ossV2Provider)
                .region("cn-hangzhou")
                .build();
        OSSClient client = new OSSClient(config);
    }
}
```

### SLS (aliyun-log)

```java
import com.aliyun.openservices.log.Client;
import com.aliyun.openservices.log.common.auth.CredentialsProvider;
import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;
import com.cloud_idaas.adapter.alibabacloud.pam.IDaaSPamAklessCredentialFactory;

public class SLSSample {
    public static void main(String[] args) {
        // Initialize
        IDaaSCredentialProviderFactory.init();
        // Create SLS credentials provider
        CredentialsProvider slsProvider =
                IDaaSPamAklessCredentialFactory.getSLSCredentialProvider(
                        "acs:ram::123456789:role/your-role-name"
                );
        // Use with SLS SDK
        Client client = new Client("cn-hangzhou.log.aliyuncs.com", slsProvider);
    }
}
```

## API Reference

### IDaaSPamAklessCredentialFactory

Factory class providing static methods to create credential providers.

| Method | Return Type | Description |
|--------|-------------|-------------|
| `getAlibabaCloudCredentialsProvider(String roleArn)` | `AlibabaCloudCredentialsProvider` | Create a general Alibaba Cloud credentials provider |
| `getOSSV1CredentialProvider(String roleArn)` | `com.aliyun.oss.common.auth.CredentialsProvider` | Create an OSS V1 SDK credentials provider |
| `getOSSV2CredentialProvider(String roleArn)` | `com.aliyun.sdk.service.oss2.credentials.CredentialsProvider` | Create an OSS V2 SDK credentials provider |
| `getSLSCredentialProvider(String roleArn)` | `com.aliyun.openservices.log.common.auth.CredentialsProvider` | Create an SLS SDK credentials provider |

### Environment Variables

| Variable | Description |
|----------|-------------|
| `ALIBABA_CLOUD_ROLE_ARN` | RAM role ARN, used when `roleArn` is not explicitly provided |
| `CLOUD_IDAAS_CONFIG_PATH` | IDaaS configuration file path (can also be specified via JVM parameter `cloud_idaas_config_path`) |

## Support & Feedback

- **Email**: cloudidaas@list.alibaba-inc.com
- **Issues**: For questions or suggestions, please submit an [Issue](https://github.com/cloud-idaas/idaas-java-akless-alibabacloud-adapter/issues)

## License

This project is licensed under the [Apache License 2.0](LICENSE).
