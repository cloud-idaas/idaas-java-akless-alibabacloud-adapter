# idaas-java-akless-alibabacloud-adapter

[![Java Version](https://img.shields.io/badge/java-8%2B-blue)](https://www.java.com/)
[![License](https://img.shields.io/badge/license-Apache%202.0-green.svg)](LICENSE)
[![Development Status](https://img.shields.io/badge/status-Beta-orange)](https://github.com/cloud-idaas/idaas-java-akless-alibabacloud-adapter)
[![Version](https://img.shields.io/badge/version-0.0.3--beta-blue)](https://github.com/cloud-idaas/idaas-java-akless-alibabacloud-adapter)

简体中文 | [English](README.md)

IDaaS（身份即服务）AKless 适配器的 Java SDK —— 通过 IDaaS PAM（特权访问管理）获取 STS 临时凭证，实现无 AccessKey 访问阿里云服务。

## 功能特性

- **免 AK 认证**：无需长期 AccessKey，使用 OIDC Token 通过 IDaaS PAM 获取 STS 临时凭证，降低凭证泄露风险
- **多 SDK 适配**：为多个阿里云官方 SDK 提供凭证提供器适配，包括 OSS V1、OSS V2 和 SLS
- **自动凭证刷新**：内置凭证缓存和基于过期时间的自动刷新机制，确保凭证无缝轮转
- **简单集成**：工厂类提供一行代码创建凭证提供器，最大程度降低集成成本

## 环境要求

- Java >= 8
- 依赖：
  - idaas-java-core-sdk >= 0.0.10-beta

## 安装

在 `pom.xml` 中添加以下依赖：

```xml
<dependency>
    <groupId>com.cloud-idaas</groupId>
    <artifactId>idaas-java-akless-alibabacloud-adapter</artifactId>
    <version>0.0.4-beta</version>
</dependency>
```

## 前置准备

在 IDaaS EIAM 中创建云账号及云角色，详情请参见：[云身份管理](https://help.aliyun.com/zh/idaas/eiam/user-guide/cloud-identity-management?spm=a2c4g.11186623.help-menu-111120.d_2_4_0.23185878G5pLzG)

本 SDK 依赖 [idaas-java-core-sdk](https://mvnrepository.com/artifact/com.cloud-idaas/idaas-java-core-sdk)，使用本适配器前需要先完成 IDaaS Core SDK 的初始化。

1. 添加 `idaas-java-core-sdk` 依赖并完成配置，详情参见 [idaas-java-core-sdk README](https://github.com/cloud-idaas/idaas-java-core-sdk/blob/main/README_zh.md)。

2. 在配置文件中，将 `scope` 设置为 IDaaS PAM 内置 scope：

   ```json
   {
       "scope": "urn:cloud:idaas:pam|cloud_account_role:obtain_access_credential"
   }
   ```

3. 完成 IDaaS Core SDK 初始化：

   ```java
   import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;

   public class Sample {
    public static void main(String[] args) {
        IDaaSCredentialProviderFactory.init();
    }
   }
   ```

## 快速开始

如需通过 Factory 指定 STS 有效期，请参阅 [STS 有效期示例](examples/sts-duration.md)。

最简单的使用方式是通过 `IDaaSPamAklessCredentialFactory` 工厂类：

```java
import com.aliyun.credentials.provider.AlibabaCloudCredentialsProvider;
import com.aliyun.credentials.models.CredentialModel;
import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;
import com.cloud_idaas.adapter.alibabacloud.pam.IDaaSPamAklessCredentialFactory;

public class Sample {
    public static void main(String[] args) {
        // 1. 初始化 IDaaS Core SDK
        IDaaSCredentialProviderFactory.init();
        // 2. 创建阿里云凭证提供器
        AlibabaCloudCredentialsProvider credentialsProvider =
                IDaaSPamAklessCredentialFactory.getAlibabaCloudCredentialsProvider(
                        "acs:ram::123456789:role/your-role-name"
                );
        // 3. 获取凭证
        CredentialModel credentials = credentialsProvider.getCredentials();
        System.out.println(credentials.getAccessKeyId());
        System.out.println(credentials.getAccessKeySecret());
        System.out.println(credentials.getSecurityToken());
    }
}
```

> **提示**：`roleArn` 参数也可以通过环境变量 `ALIBABA_CLOUD_ROLE_ARN` 进行配置。

## 使用示例

### OSS V1 (aliyun-sdk-oss)

```java
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.OSS;
import com.aliyun.oss.common.auth.CredentialsProvider;
import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;
import com.cloud_idaas.adapter.alibabacloud.pam.IDaaSPamAklessCredentialFactory;

public class OSSV1Sample {
    public static void main(String[] args) {
        // 初始化
        IDaaSCredentialProviderFactory.init();
        // 创建 OSS V1 凭证提供器
        CredentialsProvider ossV1Provider =
                IDaaSPamAklessCredentialFactory.getOSSV1CredentialProvider(
                        "acs:ram::123456789:role/your-role-name"
                );
        // 配合 OSS V1 SDK 使用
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
        // 初始化
        IDaaSCredentialProviderFactory.init();
        // 创建 OSS V2 凭证提供器
        CredentialsProvider ossV2Provider =
                IDaaSPamAklessCredentialFactory.getOSSV2CredentialProvider(
                        "acs:ram::123456789:role/your-role-name"
                );
        // 配合 OSS V2 SDK 使用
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
        // 初始化
        IDaaSCredentialProviderFactory.init();
        // 创建 SLS 凭证提供器
        CredentialsProvider slsProvider =
                IDaaSPamAklessCredentialFactory.getSLSCredentialProvider(
                        "acs:ram::123456789:role/your-role-name"
                );
        // 配合 SLS SDK 使用
        Client client = new Client("cn-hangzhou.log.aliyuncs.com", slsProvider);
    }
}
```

## API 参考

### IDaaSPamAklessCredentialFactory

工厂类，提供静态方法创建凭证提供器。

| 方法 | 返回类型 | 描述 |
|------|----------|------|
| `getAlibabaCloudCredentialsProvider(String roleArn)` | `AlibabaCloudCredentialsProvider` | 创建通用阿里云凭证提供器 |
| `getOSSV1CredentialProvider(String roleArn)` | `com.aliyun.oss.common.auth.CredentialsProvider` | 创建 OSS V1 SDK 凭证提供器 |
| `getOSSV2CredentialProvider(String roleArn)` | `com.aliyun.sdk.service.oss2.credentials.CredentialsProvider` | 创建 OSS V2 SDK 凭证提供器 |
| `getSLSCredentialProvider(String roleArn)` | `com.aliyun.openservices.log.common.auth.CredentialsProvider` | 创建 SLS SDK 凭证提供器 |

### 环境变量

| 变量名 | 描述 |
|--------|------|
| `ALIBABA_CLOUD_ROLE_ARN` | RAM 角色 ARN，未显式提供 `roleArn` 时使用 |
| `CLOUD_IDAAS_CONFIG_PATH` | IDaaS 配置文件路径（也可通过 JVM 参数 `cloud_idaas_config_path` 指定） |

## 支持与反馈

- **邮箱**：cloudidaas@list.alibaba-inc.com
- **问题反馈**：如有问题或建议，请提交 [Issue](https://github.com/cloud-idaas/idaas-java-akless-alibabacloud-adapter/issues)

## 许可证

本项目基于 [Apache License 2.0](LICENSE) 许可证授权。
