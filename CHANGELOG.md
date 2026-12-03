0.0.4-beta
- Default to non-blocking STS prefetch after two thirds of the remaining lifetime. The existing synchronous refresh and hard expiration checks continue to apply. A custom HTTP client must support calls from both the caller and shared prefetch threads. Direct builders can use asyncCredentialUpdateEnabled(false) to run prefetch on the calling thread.
- Send the optional STS durationSeconds query parameter when configured (900 to 43200 seconds). Existing explicit duration settings now take effect. Before upgrading, check previously configured values against the RAM role’s maximum session duration. PAM can reject requests above the role’s limit, including values accepted by the SDK.
- Allow an explicit STS duration through the generic, OSS V1, OSS V2, and SLS factories. See [STS duration examples](examples/sts-duration.md).
- Out-of-range direct writes to the legacy durationSeconds field preserve the last valid builder or setter value. With no explicit value, the server default applies. The builder and setter now reject durations outside 900–43200 seconds, including values above 43200 that older clients could set but did not send.

0.0.3-beta
- Configure socket timeouts directly on caller-supplied HTTP clients. Timeout overrides on the adapter apply to adapter-managed connections only.
- Create each convenience provider once per role and identity, then reuse it for requests so its STS cache and connections can be reused.
- Default to LENIENT for STS refresh failures while the cached credential is still valid. The convenience factory follows Core's refresh policy. Independent builders can select STRICT explicitly.
- Use Core 0.0.9-beta transport settings and include the adapter artifact and version in requests to PAM and IDaaS.
- Support independent builder transport, configured factory timeouts, and normalized Developer API endpoints.

0.0.2-beta
- Refactor Developer URL construction logic
0.0.1-beta
- Provides adapters for Alibaba Cloud General, OSS, and SLS CredentialsProviders.
