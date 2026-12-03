# Request a specific STS duration

Initialize the IDaaS Core SDK with your configured identity. Request an STS duration in seconds when creating the credentials provider for your cloud role.

```java
import com.cloud_idaas.adapter.alibabacloud.pam.IDaaSPamAklessCredentialFactory;
import com.cloud_idaas.core.factory.IDaaSCredentialProviderFactory;

IDaaSCredentialProviderFactory.init();
String roleArn = "acs:ram::<account-id>:role/<role-name>";

// Choose the factory method for the client you use.
IDaaSPamAklessCredentialFactory.getAlibabaCloudCredentialsProvider(roleArn, 1800);
IDaaSPamAklessCredentialFactory.getOSSV1CredentialProvider(roleArn, 1800);
IDaaSPamAklessCredentialFactory.getOSSV2CredentialProvider(roleArn, 1800);
IDaaSPamAklessCredentialFactory.getSLSCredentialProvider(roleArn, 1800);
```

The SDK accepts 900–43200 seconds. PAM can reject values above the RAM role’s maximum session duration. Before upgrading, check existing explicit durations that were previously accepted locally and did not reach PAM. Omit the second argument or pass `null` to use the PAM default.
